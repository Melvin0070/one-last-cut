package com.onelastcut.app

import com.onelastcut.core.model.Backend
import com.onelastcut.core.model.DeviceFacts
import com.onelastcut.core.model.InferenceStage
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.Um
import com.onelastcut.ml.ModelInstall
import com.onelastcut.ml.openModelFolder
import com.onelastcut.vision.reading.ClassicMatResult
import com.onelastcut.vision.reading.ClothCrossCheck
import com.onelastcut.vision.reading.ClothSide
import com.onelastcut.vision.reading.CrossCheckFault
import com.onelastcut.vision.reading.CrossCheckResult
import com.onelastcut.vision.reading.DifferenceKind
import com.onelastcut.vision.reading.MobileSamCall
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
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
}

/** How far the model's edge lies outside and inside the colour reading's on one side, at most. */
@Serializable
internal data class CheckedSide(val side: ClothSide, val beyond: Um, val short: Um)

/** One difference past the tolerance. [corners] are on the photo and empty when it cannot be placed there. */
@Serializable
internal data class CheckedPlace(
    val kind: DifferenceKind,
    val side: ClothSide,
    val farthest: Um,
    val corners: List<ImageFraction> = emptyList(),
)

/**
 * The tailor's answer to a disagreement: [looked] at the cloth, or measured it with a tape, in millimetres. [outline] is
 * what the tape should find on the photographed outline. An estimate has none, and the tape is held to the sizes shown.
 */
@Serializable
internal data class CheckAnswer(
    val looked: Boolean,
    val length: Int? = null,
    val width: Int? = null,
    val outline: TapedSize? = null,
)

@Serializable
internal data class TapedSize(val length: Um, val width: Um)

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
    val sides: List<CheckedSide> = emptyList(),
    val places: List<CheckedPlace> = emptyList(),
    val fault: CheckFault? = null,
    /** The part of [fault] that names a file or a step. */
    val cause: String? = null,
    val answer: CheckAnswer? = null,
) {
    val asksLength get() = places.any { it.side == ClothSide.LEFT || it.side == ClothSide.RIGHT }
    val asksWidth get() = places.any { it.side == ClothSide.TOP || it.side == ClothSide.BOTTOM }

    /** A tape across the cloth says nothing about an opening in it. */
    val tapeAnswers get() = places.isNotEmpty() && places.none { it.kind == DifferenceKind.MODEL_OPENING }

    fun turned(degrees: Int) = copy(
        places = places.map { place -> place.copy(corners = place.corners.map { it.turned(degrees) }) },
    )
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
}

private fun notChecked(fault: CheckFault, millis: Long, cause: String? = null) =
    ClothCheck(CheckOutcome.COULD_NOT_CHECK, millis, fault = fault, cause = cause)

internal val NoClothModel = ClothModel { _, _ -> notChecked(CheckFault.NOT_IN_BUILD, 0) }

/** Runs the check so that nothing it does can cost the tailor the colour reading. */
internal class ClothChecker(
    private val model: ClothModel = NoClothModel,
    private val record: (MobileSamCall) -> Unit = {},
) {
    suspend fun check(view: CheckedView): ClothCheck {
        val start = TimeSource.Monotonic.markNow()
        fun failed(fault: CheckFault, cause: String? = null) =
            notChecked(fault, start.elapsedNow().inWholeMilliseconds, cause)
        return try {
            model.check(view, record)
        } catch (e: CancellationException) {
            throw e
        } catch (_: OutOfMemoryError) {
            failed(CheckFault.LOW_MEMORY)
        } catch (e: RuntimeException) {
            failed(CheckFault.RUN_FAILED, e.javaClass.simpleName)
        }
    }
}

/**
 * The pair a person put in [folder]. It is opened for each photo and closed after, because the two models and their
 * working memory are too much to keep beside the camera.
 */
internal class InstalledClothModel(
    private val folder: File,
    private val soc: String,
    private val fingerprint: String,
    private val scope: CoroutineScope,
    private val device: () -> DeviceFacts,
) : ClothModel {
    private val dispatcher by lazy {
        Executors.newSingleThreadExecutor {
            Thread(it, "cloth-model").apply { isDaemon = true }
        }.asCoroutineDispatcher()
    }

    override suspend fun check(view: CheckedView, record: (MobileSamCall) -> Unit): ClothCheck {
        val start = TimeSource.Monotonic.markNow()
        fun none(fault: CheckFault, cause: String? = null) =
            notChecked(fault, start.elapsedNow().inWholeMilliseconds, cause)
        val ready = when (val opened = openModelFolder(folder, device, soc, fingerprint, dispatcher, scope)) {
            ModelInstall.NotInBuild -> return none(CheckFault.NOT_IN_BUILD)
            ModelInstall.Missing -> return none(CheckFault.NOT_INSTALLED)
            is ModelInstall.Refused -> return none(CheckFault.REFUSED_FILES, opened.reason)
            is ModelInstall.Ready -> opened
        }
        try {
            val needed = heapNeeded(view.rgb.size, weightBytes(folder))
            if (needed > availableHeap()) System.gc()
            if (needed > availableHeap()) return none(CheckFault.LOW_MEMORY)
            val check = check(view, ready, record)
            return check.copy(millis = start.elapsedNow().inWholeMilliseconds)
        } finally {
            withContext(NonCancellable) { ready.close() }
        }
    }
}

/** Compares with a pair that opened. The caller closes the pair and times the whole. */
internal suspend fun check(
    view: CheckedView,
    ready: ModelInstall.Ready,
    record: (MobileSamCall) -> Unit,
): ClothCheck {
    var backend: Backend? = null
    val result = ClothCrossCheck(ready.runtime, ready.abi) { call ->
        if (call.stage == InferenceStage.ENCODE && call.facts.delegateStatus == "ok") backend = call.facts.actual
        record(call)
    }.check(view.width, view.height, view.rgb, view.shape)
    return result.asCheck(view.onPhoto).copy(backend = backend, model = ready.encoder.takeIf { backend != null })
}

internal fun CrossCheckResult.asCheck(onPhoto: (List<ScanPoint>) -> List<ImageFraction>?): ClothCheck = when (this) {
    is CrossCheckResult.NotChecked ->
        notChecked(fault.seen(), 0, listOfNotNull(fault.name, detail).joinToString(" "))
    is CrossCheckResult.Compared -> ClothCheck(
        if (differences.isEmpty()) CheckOutcome.AGREES else CheckOutcome.DISAGREES, 0,
        tolerance = tolerance.um(),
        sides = offsets.map { CheckedSide(it.side, it.beyond.um(), it.short.um()) },
        places = differences.map {
            val (a, b) = it.topLeft to it.bottomRight
            val box = listOf(a.x to a.y, b.x to a.y, b.x to b.y, a.x to b.y)
                .map { (x, y) -> ScanPoint(x.value, y.value) }
            CheckedPlace(it.kind, it.side, it.farthest.um(), onPhoto(box).orEmpty())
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

/** What a disagreement still asks before the cloth can be used, or null. */
internal fun ClothScan.checkBlock(input: TapeInput): ClothBlock? {
    if (check?.outcome != CheckOutcome.DISAGREES) return null
    val answer = check.answer ?: return ClothBlock.MODEL_DISAGREES
    return if (answer.looked || matches(answer, input)) null else ClothBlock.TAPE_DIFFERS
}

private fun ClothScan.matches(answer: CheckAnswer, input: TapeInput): Boolean {
    val (length, width) = answer.outline ?: input.typed() ?: return false
    // An edge read a little inside the cloth's own makes the tape longer, never the cloth shorter.
    val doubt = 2 * (outline?.uncertainty?.value ?: EDGE_UM)
    fun near(tape: Int?, shown: Um) =
        tape == null || tape * 1_000L - shown.value in -TAPE_SLACK.value..TAPE_SLACK.value + doubt
    return near(answer.length, length) && near(answer.width, width)
}

private fun TapeInput.typed(): TapedSize? {
    val length = length.toIntOrNull() ?: return null
    val width = width.toIntOrNull() ?: return null
    return TapedSize(Um(length * 1_000L), Um(width * 1_000L))
}

/** This scan with [answer], or null when the answer does not fit the disagreement. */
internal fun ClothScan.answered(answer: CheckAnswer, input: TapeInput): ClothScan? {
    val asked = check?.takeIf { it.outcome == CheckOutcome.DISAGREES } ?: return null
    if (answer.looked) {
        // Looking cannot take back a tape that contradicts the photo.
        if (asked.answer?.looked == false) return null
        return copy(check = asked.copy(answer = CheckAnswer(looked = true)))
    }
    if (!asked.tapeAnswers) return null
    if (asked.asksLength != (answer.length != null) || asked.asksWidth != (answer.width != null)) return null
    val measured = outline?.let {
        val (length, width) = LivePlanning.tapeSize(input.copy(photo = photoCloth(input))) ?: return null
        TapedSize(length, width)
    }
    return copy(check = asked.copy(answer = answer.copy(outline = measured)))
}

/** One line for the run log. */
internal fun ClothCheck.logged(): String {
    val ran = "$millis ms"
    if (outcome == CheckOutcome.COULD_NOT_CHECK) {
        return "Model check $outcome on ${backend ?: "no backend"}, $ran: " +
            listOfNotNull(fault?.name, cause).joinToString(", ")
    }
    val limit = "${if (places.isEmpty()) "within" else "past"} ${tolerance?.inMm()} mm"
    val said = "Model check $outcome $limit on $backend, $ran"
    val edges = sides.joinToString { "${it.side} ${it.beyond.inMm()} beyond ${it.short.inMm()} short" }
    if (places.isEmpty()) return "$said. Edges in mm: $edges"
    val where = places.joinToString { "${it.kind} ${it.side} ${it.farthest.inMm()} mm" }
    val reply = when {
        answer == null -> "not answered"
        answer.looked -> "looked at the cloth"
        else -> "tape " + listOfNotNull(
            answer.length?.let { "length $it mm" }, answer.width?.let { "width $it mm" },
        ).joinToString()
    }
    return "$said: $where. Edges in mm: $edges. Answer: $reply"
}

private fun Um.inMm() = value / 1e3

/** How far a careful tape and a right size may part: half the least guard, as after a cut. */
private val TAPE_SLACK = Um(5_000)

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
