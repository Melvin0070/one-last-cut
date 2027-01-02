package com.onelastcut.app

import com.onelastcut.core.model.Backend
import com.onelastcut.core.model.DeviceFacts
import com.onelastcut.core.model.InferenceStage
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.ModelId
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.Um
import com.onelastcut.ml.ModelInstall
import com.onelastcut.ml.openModelFolder
import com.onelastcut.vision.reading.ClassicMatResult
import com.onelastcut.vision.reading.ClothCrossCheck
import com.onelastcut.vision.reading.CrossCheckFault
import com.onelastcut.vision.reading.CrossCheckResult
import com.onelastcut.vision.reading.DifferenceKind
import com.onelastcut.vision.reading.MobileSamCall
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import kotlin.math.roundToLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable

@Serializable
internal enum class CheckOutcome { AGREES, DISAGREES, COULD_NOT_CHECK }

@Serializable
internal enum class CheckFault {
    NOT_IN_BUILD,
    NOT_INSTALLED,

    /** The folder's files do not match their manifest, or the manifest is not the layout the app binds. */
    REFUSED_FILES,

    /** A file failed its checksum or its self-test on this phone. */
    SELF_TEST,
    LOW_MEMORY,
    RUN_FAILED,
    NO_CLEAR_OUTLINE,

    /** The model gave no answer in time, or a run that did not end is still going. */
    TIMED_OUT,

    /** The app was stopped while the model ran. */
    INTERRUPTED,
}

/** The sizes on screen, in millimetres, when the tailor answered. */
@Serializable
internal data class ShownSize(val length: Int, val width: Int)

/**
 * One place where the outlines part. [left] and [top] run from the upper-left corner of the cloth, along the grain and
 * across it, and are negative outside it. [corners] are on the photo and empty when it cannot be placed there.
 * [right] is set once the tailor has looked there and says that the colour outline is right, for the sizes then shown.
 */
@Serializable
internal data class CheckedPlace(
    val kind: DifferenceKind,
    val left: Um,
    val top: Um,
    val length: Um,
    val width: Um,
    val depth: Um,
    val corners: List<ImageFraction> = emptyList(),
    val right: ShownSize? = null,
)

/**
 * The model's second look at the cloth that colour outlined. It is never a size or an outline, and an agreement changes
 * nothing. A disagreement holds the cloth until the tailor answers it.
 */
@Serializable
internal data class ClothCheck(
    val outcome: CheckOutcome,
    val millis: Long,
    val backend: Backend? = null,
    val model: Sha256? = null,
    val tolerance: Um? = null,
    /** How far the model's edge lies outside and inside the colour reading's, at most. */
    val beyond: Um? = null,
    val short: Um? = null,
    val places: List<CheckedPlace> = emptyList(),
    val fault: CheckFault? = null,
    /** The part of [fault] that names a file or a step. */
    val cause: String? = null,
    /** Why a later look at the same photo gave nothing. This older disagreement then still stands. */
    val later: CheckFault? = null,
    val backends: BackendRun? = null,
    /** The backends of the [later] look. */
    val laterBackends: BackendRun? = null,
) {
    fun turned(degrees: Int) = copy(
        places = places.map { place -> place.copy(corners = place.corners.map { it.turned(degrees) }) },
    )
}

/** What stands after another look at the same photo. Only a look that gave an answer replaces a disagreement. */
internal fun ClothCheck?.then(next: ClothCheck?): ClothCheck? = when {
    this?.outcome != CheckOutcome.DISAGREES -> next
    next == null -> this
    next.outcome == CheckOutcome.COULD_NOT_CHECK -> copy(later = next.fault, laterBackends = next.backends)
    else -> next
}

/** A crop at 0.5 mm per pixel seen from above, with what the colour reading made of it. */
internal class CheckedView(
    val width: Int,
    val height: Int,
    val rgb: IntArray,
    val shape: ClassicMatResult.Outline,
    val onPhoto: (List<ScanPoint>) -> List<ImageFraction>?,
)

internal fun interface ClothModel {
    suspend fun check(view: CheckedView, record: (MobileSamCall) -> Unit): ClothCheck

    suspend fun selfTest(): ModelTest = ModelTest(CheckFault.NOT_IN_BUILD)

    /** False when [check] can only say that there is nothing to run. */
    val installed: Boolean get() = true
}

private fun notChecked(fault: CheckFault, millis: Long, cause: String? = null) =
    ClothCheck(CheckOutcome.COULD_NOT_CHECK, millis, fault = fault, cause = cause)

/** Stored before the model runs, and all that is left if the app is stopped by it. */
internal val InterruptedCheck = notChecked(CheckFault.INTERRUPTED, 0)

internal object NoClothModel : ClothModel {
    override val installed get() = false

    override suspend fun check(view: CheckedView, record: (MobileSamCall) -> Unit) =
        notChecked(CheckFault.NOT_IN_BUILD, 0)
}

/**
 * Runs the check so that nothing it does can cost the tailor the colour reading. One for the whole app: a native call
 * cannot be stopped, so a run that hangs keeps its thread and memory, and no other may start beside it.
 *
 * [running] exists while the model runs. If it is there at the start, the app was stopped during a run, perhaps by it.
 */
internal class ClothChecker(
    private val model: ClothModel = NoClothModel,
    private val running: File? = null,
    private val limit: Duration = CHECK_LIMIT,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private var last: Job? = null
    val installed get() = model.installed

    /** After a run that stopped the app the model runs only when the tailor asks [again]. */
    suspend fun check(view: CheckedView, again: Boolean = false, record: (MobileSamCall) -> Unit = {}): ClothCheck {
        val stopped = { InterruptedCheck.takeIf { !again && installed && running?.exists() == true } }
        return alone(::notChecked, stopped) { model.check(view, record) }
    }

    /** The self-test alone, under the same guard, because it loads the same models. */
    suspend fun selfTest(): ModelTest {
        // It may have run on another backend than the run that stopped the app, so it does not clear that run's mark.
        val marked = running?.exists() == true
        return alone({ fault, _, cause -> ModelTest(fault, cause) }, keepMark = marked) { model.selfTest() }
    }

    private suspend fun <T> alone(
        failed: (CheckFault, Long, String?) -> T,
        refused: () -> T? = { null },
        keepMark: Boolean = false,
        act: suspend () -> T,
    ): T {
        // The phone check and the cloth step can ask at the same moment. The later one waits, unless the earlier one
        // was already given up.
        last?.takeIf { it.isActive }?.let { earlier -> withTimeoutOrNull(limit) { earlier.join() } }
        val run = synchronized(this) {
            if (last?.isCompleted == false) return failed(CheckFault.TIMED_OUT, 0, "an earlier run has not ended")
            refused()?.let { return it }
            scope.async { guarded(failed, keepMark, act) }.also { last = it }
        }
        return try {
            withContext(Dispatchers.Default) { withTimeoutOrNull(limit) { run.await() } }
                ?: failed(CheckFault.TIMED_OUT, limit.inWholeMilliseconds, null)
        } finally {
            run.cancel()
        }
    }

    private suspend fun <T> guarded(
        result: (CheckFault, Long, String?) -> T,
        keepMark: Boolean,
        act: suspend () -> T,
    ): T {
        val start = TimeSource.Monotonic.markNow()
        fun failed(fault: CheckFault, cause: String? = null) =
            result(fault, start.elapsedNow().inWholeMilliseconds, cause)
        return try {
            if (model.installed) running?.createNewFile()
            act()
        } catch (e: CancellationException) {
            throw e
        } catch (_: OutOfMemoryError) {
            failed(CheckFault.LOW_MEMORY)
        } catch (e: LinkageError) {
            failed(CheckFault.RUN_FAILED, e.javaClass.simpleName)
        } catch (e: RuntimeException) {
            failed(CheckFault.RUN_FAILED, e.javaClass.simpleName)
        } catch (e: IOException) {
            failed(CheckFault.RUN_FAILED, e.javaClass.simpleName)
        } finally {
            if (!keepMark) running?.delete()
        }
    }
}

/** Not measured on a phone. A laptop needs under a second, and a phone also hashes and self-tests both files. */
private val CHECK_LIMIT = 30.seconds

/**
 * The pair a person put in [folder]. It is opened for each photo and closed after, because the two models and their
 * working memory are too much to keep beside the camera. [withPair] is the only place that opens and closes a pair.
 */
internal class InstalledClothModel(
    private val folder: File,
    private val soc: String,
    private val fingerprint: String,
    private val scope: CoroutineScope,
    private val cpuOnly: () -> Boolean = { false },
    private val device: () -> DeviceFacts,
) : ClothModel {
    private val dispatcher by lazy {
        Executors.newSingleThreadExecutor {
            Thread(it, "cloth-model").apply { isDaemon = true }
        }.asCoroutineDispatcher()
    }

    override val installed get() = folder.isDirectory

    override suspend fun check(view: CheckedView, record: (MobileSamCall) -> Unit): ClothCheck {
        val start = TimeSource.Monotonic.markNow()
        val check = withPair(view.rgb.size, { fault, cause -> notChecked(fault, 0, cause) }) { ready, cpuOnly ->
            check(view, ready, cpuOnly, record)
        }
        return check.copy(millis = start.elapsedNow().inWholeMilliseconds)
    }

    override suspend fun selfTest() = withPair(0, { fault, cause -> ModelTest(fault, cause) }) { ready, cpuOnly ->
        val report = ready.runtime.selfTest()
        val fault = CheckFault.SELF_TEST.takeIf { report.chosen.isEmpty() || report.chosen.values.any { it == null } }
        // With a ladder the reason is on its steps. Without one the files failed before any backend was tried.
        val cause = listOf(ModelId.MOBILESAM_ENC, ModelId.MOBILESAM_DEC).filter { ready.ladder(it) == null }
            .joinToString("; ") { model ->
                val said = report.trials.filter { it.model == model }.mapNotNull { it.reason?.name }.distinct()
                "$model: " + said.joinToString().ifEmpty { "reference files not usable" }
            }.ifEmpty { null }
        ModelTest(fault, cause, selfTestRun(cpuOnly, ready.ladders()), report)
    }

    private suspend fun <T> withPair(
        pixels: Int,
        none: (CheckFault, String?) -> T,
        use: suspend (ModelInstall.Ready, Boolean) -> T,
    ): T {
        // Read once, so that a switch turned during the run cannot change what the run says about itself.
        val cpuOnly = cpuOnly()
        val opened = openModelFolder(folder, device, soc, fingerprint, dispatcher, scope, cpuOnly)
        val ready = when (opened) {
            ModelInstall.NotInBuild -> return none(CheckFault.NOT_IN_BUILD, null)
            ModelInstall.Missing -> return none(CheckFault.NOT_INSTALLED, null)
            is ModelInstall.Refused -> return none(CheckFault.REFUSED_FILES, opened.reason)
            is ModelInstall.Ready -> opened
        }
        try {
            val needed = heapNeeded(pixels, weightBytes(folder))
            if (needed > availableHeap()) System.gc()
            if (needed > availableHeap()) return none(CheckFault.LOW_MEMORY, null)
            return use(ready, cpuOnly)
        } finally {
            withContext(NonCancellable) { ready.close() }
        }
    }
}

private fun ModelInstall.Ready.ladders() = listOf(ModelId.MOBILESAM_ENC, ModelId.MOBILESAM_DEC).mapNotNull(ladder)

/** Compares with a pair that opened. The caller closes the pair and times the whole. */
internal suspend fun check(
    view: CheckedView,
    ready: ModelInstall.Ready,
    cpuOnly: Boolean,
    record: (MobileSamCall) -> Unit,
): ClothCheck {
    var backend: Backend? = null
    val calls = mutableListOf<MobileSamCall>()
    val result = ClothCrossCheck(ready.runtime, ready.abi) { call ->
        if (call.stage == InferenceStage.ENCODE && call.facts.delegateStatus == "ok") backend = call.facts.actual
        calls += call
        record(call)
    }.check(view.width, view.height, view.rgb, view.shape)
    return result.asCheck(view.onPhoto).copy(
        backend = backend, model = ready.encoder.takeIf { backend != null },
        backends = backendRun(cpuOnly, ready.ladders(), calls),
    )
}

internal fun CrossCheckResult.asCheck(onPhoto: (List<ScanPoint>) -> List<ImageFraction>?): ClothCheck = when (this) {
    is CrossCheckResult.NotChecked ->
        notChecked(fault.seen(), 0, listOfNotNull(fault.name, detail).joinToString(" "))
    is CrossCheckResult.Compared -> ClothCheck(
        if (differences.isEmpty()) CheckOutcome.AGREES else CheckOutcome.DISAGREES, 0,
        tolerance = tolerance.um(),
        beyond = beyond.um(),
        short = short.um(),
        places = differences.map {
            val (a, b) = it.topLeft to it.bottomRight
            val box = listOf(a.x to a.y, b.x to a.y, b.x to b.y, a.x to b.y)
                .map { (x, y) -> ScanPoint(x.value, y.value) }
            CheckedPlace(
                it.kind, it.left.um(), it.top.um(), it.width.um(), it.height.um(), it.depth.um(),
                onPhoto(box).orEmpty(),
            )
        },
    )
}

private fun CrossCheckFault.seen() = when (this) {
    CrossCheckFault.MODEL_UNAVAILABLE -> CheckFault.SELF_TEST
    CrossCheckFault.CONTRACT_MISMATCH -> CheckFault.REFUSED_FILES
    CrossCheckFault.MODEL_FAILED, CrossCheckFault.INVALID_CROP -> CheckFault.RUN_FAILED
    CrossCheckFault.OUTLINE_AMBIGUOUS, CrossCheckFault.EDGE_UNCLEAR, CrossCheckFault.UNSAFE_SHAPE ->
        CheckFault.NO_CLEAR_OUTLINE
}

private fun TapeInput.shown(): ShownSize? {
    if (!measured) return null
    return ShownSize(length.toInt(), width.toInt())
}

/** What a disagreement still asks before the cloth can be used, or null. */
internal fun ClothScan.checkBlock(input: TapeInput): ClothBlock? {
    if (check?.outcome != CheckOutcome.DISAGREES) return null
    val answered = check.places.isNotEmpty() && check.places.all { it.answeredFor(input) }
    return if (answered) null else ClothBlock.MODEL_DISAGREES
}

/** The tailor's word on one place, or null when there is nothing to answer. A changed size asks again. */
internal fun ClothScan.answered(index: Int, right: Boolean, input: TapeInput): ClothScan? {
    val asked = check?.takeIf { it.outcome == CheckOutcome.DISAGREES && index in it.places.indices } ?: return null
    val size = input.shown() ?: return null
    val places = asked.places.mapIndexed { i, place ->
        if (i == index) place.copy(right = if (right) size else null) else place
    }
    return copy(check = asked.copy(places = places))
}

/** Whether this place was answered for the sizes in [input]. */
internal fun CheckedPlace.answeredFor(input: TapeInput) = right != null && right == input.shown()

/** One line for the run log. */
internal fun ClothCheck.logged(): String {
    val ran = "$millis ms"
    if (outcome == CheckOutcome.COULD_NOT_CHECK) {
        return "Model check $outcome on ${backend ?: "no backend"}, $ran: " +
            listOfNotNull(fault?.name, cause).joinToString(", ") + backends?.let { ". ${it.logged()}" }.orEmpty()
    }
    val limit = "${if (places.isEmpty()) "within" else "past"} ${tolerance?.inMm()} mm"
    val said = "Model check $outcome $limit on $backend, $ran. " +
        "Edges apart by up to ${beyond?.inMm()} mm beyond, ${short?.inMm()} mm short"
    val where = places.mapIndexed { i, place ->
        val word = place.right?.let { "looked, outline right for ${it.length} x ${it.width} mm" } ?: "not answered"
        "${i + 1} ${place.kind} ${place.length.inMm()} x ${place.width.inMm()} mm, ${place.depth.inMm()} mm deep, " +
            "at ${place.left.inMm()}, ${place.top.inMm()} mm: $word"
    }
    val kept = later?.let { "Kept, a later look gave nothing: $it" }
    val ways = listOfNotNull(backends?.logged(), kept, laterBackends?.logged())
    return (listOf(said) + where + ways).joinToString(". ")
}

private fun Um.inMm() = value / 1e3

internal fun weightBytes(folder: File) =
    folder.listFiles { file -> file.extension == "tflite" }.orEmpty().sumOf { it.length() }

/**
 * [weights] counts twice: the verified files stay in memory, and the runtime gets a direct copy of each, which Android
 * also takes from the heap. Reading a file needs a third copy for a moment, but before the pixels' share is in use.
 */
internal fun heapNeeded(pixels: Int, weights: Long) = pixels * BYTES_PER_PIXEL + TENSOR_BYTES + 2 * weights

/** Masks, labels, distances and the flood queue of [ClothCrossCheck]. */
private const val BYTES_PER_PIXEL = 16L

/** The input, the embedding and the self-test's copies of both. */
private const val TENSOR_BYTES = 64_000_000L

internal fun availableHeap() = Runtime.getRuntime().run { maxMemory() - totalMemory() + freeMemory() }

private fun Mm.um() = Um((value * 1_000).roundToLong())
