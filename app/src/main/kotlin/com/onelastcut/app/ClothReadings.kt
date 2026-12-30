package com.onelastcut.app

import com.onelastcut.core.model.Backend
import com.onelastcut.core.model.DeviceFacts
import com.onelastcut.core.model.InferenceStage
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.Um
import com.onelastcut.ml.ModelInstall
import com.onelastcut.ml.openModelFolder
import com.onelastcut.vision.reading.CLASSIC_EDGE_UNCERTAINTY
import com.onelastcut.vision.reading.ClassicMatResult
import com.onelastcut.vision.reading.ClassicMatSegmenter
import com.onelastcut.vision.reading.MobileSamCall
import com.onelastcut.vision.reading.ModelClothFault
import com.onelastcut.vision.reading.ModelClothResult
import com.onelastcut.vision.reading.ModelClothSegmenter
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.roundToLong
import kotlin.time.Duration
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
internal enum class ReadBy { CLASSIC, AI }

/** Who read an outline and what it cost. [backend] is null when nothing ran. */
@Serializable
internal data class ReadingFacts(
    val by: ReadBy,
    val millis: Long,
    val backend: Backend? = null,
    val model: Sha256? = null,
)

internal const val AI_NOT_IN_BUILD = "AI reading is not in this build."
internal const val AI_MISSING = "No AI model installed."
internal const val AI_REFUSED = "The installed AI model does not match what the app expects."
internal const val AI_FAILED = "The AI model did not run."
internal const val AI_AMBIGUOUS = "The AI model gave no single clear outline."
internal const val AI_EDGE = "The AI outline is too vague along part of the edge."
internal const val AI_CONTRADICTED = "The colours on the table do not agree with the AI outline."

/** The bare part of the table seen from above at 0.5 mm per pixel, and how an outline on it becomes a size. */
internal class TopView(
    val width: Int,
    val height: Int,
    val rgb: IntArray,
    private val size: (ClassicMatResult.Outline, Um) -> ClothScan,
) {
    fun scan(shape: ClassicMatResult.Outline, edge: Um) = size(shape, edge).copy(edge = edge)
}

/** What a photo gives before anything is read: a view to read, or the reason there is none. */
internal sealed interface ScanView {
    class Table(val view: TopView) : ScanView
    class None(val scan: ClothScan) : ScanView
}

/** The AI reading as the studio sees it. It never throws for a missing or failing model: the scan says what happened. */
internal fun interface ModelReading {
    suspend fun read(view: TopView, record: (MobileSamCall) -> Unit): ClothScan
}

internal val NoModelReading = ModelReading { _, _ -> ClothScan(AI_NOT_IN_BUILD, reading = ReadingFacts(ReadBy.AI, 0)) }

/** Both readings of one view. The classic one is used until the tailor picks the other. */
internal class ClothReadings(
    private val model: ModelReading = NoModelReading,
    private val record: (MobileSamCall) -> Unit = {},
) {
    suspend fun read(found: ScanView): ClothScan = when (found) {
        is ScanView.None -> found.scan
        is ScanView.Table -> {
            val classic = classicReading(found.view)
            val ai = try {
                model.read(found.view, record)
            } catch (_: OutOfMemoryError) {
                ClothScan(SCAN_LOW_MEMORY, reading = ReadingFacts(ReadBy.AI, 0))
            }
            classic.copy(others = listOf(ai))
        }
    }
}

internal fun classicReading(view: TopView): ClothScan {
    val start = TimeSource.Monotonic.markNow()
    val shape = ClassicMatSegmenter.segment(view.width, view.height, view.rgb, matPresent = true)
    val scan = if (shape is ClassicMatResult.Outline) view.scan(shape, CLASSIC_EDGE) else ClothScan(SCAN_UNCLEAR)
    return scan.copy(
        reading = ReadingFacts(ReadBy.CLASSIC, start.elapsedNow().inWholeMilliseconds, Backend.CPU),
    )
}

/**
 * The pair a person put in [folder]. It is opened for each photo and closed after, because the two models and their
 * working memory are too much to keep beside the camera.
 */
internal class InstalledModel(
    private val folder: File,
    private val soc: String,
    private val fingerprint: String,
    private val scope: CoroutineScope,
    private val device: () -> DeviceFacts,
) : ModelReading {
    private val dispatcher by lazy {
        Executors.newSingleThreadExecutor {
            Thread(it, "cloth-model").apply { isDaemon = true }
        }.asCoroutineDispatcher()
    }

    override suspend fun read(view: TopView, record: (MobileSamCall) -> Unit): ClothScan {
        val start = TimeSource.Monotonic.markNow()
        fun none(message: String, cause: String? = null) = ClothScan(
            message, cause = cause, reading = ReadingFacts(ReadBy.AI, start.elapsedNow().inWholeMilliseconds),
        )
        val opened = openModelFolder(folder, device, soc, fingerprint, dispatcher, scope)
        val ready = when (opened) {
            ModelInstall.NotInBuild -> return none(AI_NOT_IN_BUILD)
            ModelInstall.Missing -> return none(AI_MISSING)
            is ModelInstall.Refused -> return none(AI_REFUSED, opened.reason)
            is ModelInstall.Ready -> opened
        }
        try {
            val needed = heapNeeded(view.rgb.size, weightBytes(folder))
            if (needed > availableHeap()) System.gc()
            if (needed > availableHeap()) return none(SCAN_LOW_MEMORY)
            return read(view, ready, record, start::elapsedNow)
        } finally {
            withContext(NonCancellable) { ready.close() }
        }
    }
}

internal fun weightBytes(folder: File) = folder.listFiles { file ->
    file.extension == "tflite"
}.orEmpty().sumOf { it.length() }

/**
 * [weights] counts twice: the verified files stay in memory, and the runtime gets a direct copy of each, which Android
 * also takes from the heap. Reading a file needs a third copy for a moment, but before the pixels' share is in use.
 */
internal fun heapNeeded(pixels: Int, weights: Long) = pixels * BYTES_PER_PIXEL + TENSOR_BYTES + 2 * weights

/** Labels, distances and the flood queue of [ModelClothSegmenter], with its closing buffers. */
private const val BYTES_PER_PIXEL = 16L

/** The input, the embedding and the self-test's copies of both. */
private const val TENSOR_BYTES = 64_000_000L

/** Reads [view] with a pair that opened, and says which backend ran. The caller closes the pair. */
internal suspend fun read(
    view: TopView,
    ready: ModelInstall.Ready,
    record: (MobileSamCall) -> Unit,
    elapsed: () -> Duration,
): ClothScan {
    var backend: Backend? = null
    val segmenter = ModelClothSegmenter(ready.runtime, ready.abi) { call ->
        if (call.stage == InferenceStage.ENCODE && call.facts.delegateStatus == "ok") backend = call.facts.actual
        record(call)
    }
    val scan = when (val result = segmenter.segment(view.width, view.height, view.rgb, matPresent = true)) {
        is ModelClothResult.Refusal ->
            ClothScan(result.fault.message(), cause = listOfNotNull(result.fault.name, result.detail).joinToString(" "))
        is ModelClothResult.Outline ->
            view.scan(result.shape, Um((result.uncertainty.value * 1_000).roundToLong()))
    }
    return scan.copy(
        reading = ReadingFacts(
            ReadBy.AI, elapsed().inWholeMilliseconds, backend, ready.encoder.takeIf { backend != null },
        ),
    )
}

private fun ModelClothFault.message() = when (this) {
    ModelClothFault.NEEDS_MAT, ModelClothFault.LOW_CONTRAST, ModelClothFault.UNSAFE_SHAPE -> SCAN_UNCLEAR
    ModelClothFault.INVALID_CROP -> SCAN_RANGE
    ModelClothFault.OUTLINE_AMBIGUOUS -> AI_AMBIGUOUS
    ModelClothFault.EDGE_UNCLEAR -> AI_EDGE
    ModelClothFault.OUTLINE_CONTRADICTED -> AI_CONTRADICTED
    ModelClothFault.CONTRACT_MISMATCH -> AI_REFUSED
    ModelClothFault.MODEL_UNAVAILABLE, ModelClothFault.MODEL_FAILED -> AI_FAILED
}

/** The reading by [by] put in use, with the one it replaces kept for comparison. Null when there is no such size. */
internal fun ClothScan.picked(by: ReadBy): ClothScan? {
    val next = others.firstOrNull { it.reading?.by == by && it.grain != null } ?: return null
    return next.copy(others = listOf(copy(others = emptyList())) + others.filterNot { it === next })
}

/** Applies [change] to this reading and to those kept beside it. */
internal fun ClothScan.eachReading(change: (ClothScan) -> ClothScan) =
    change(this).copy(others = others.map(change))

/** Who read the outline and what became of the other readings, for the run log. */
internal fun ClothScan.readings(): String? {
    val used = reading ?: return null
    val rest = others.mapNotNull { other ->
        val facts = other.reading ?: return@mapNotNull null
        val result = other.grain?.let { "$it x ${other.width} mm" }
            ?: listOfNotNull(other.message.trimEnd('.'), other.cause).joinToString(": ")
        "${facts.by} not used: $result"
    }
    return (listOf("Outline by ${used.by} on ${used.backend}, ${used.millis} ms") + rest).joinToString(". ")
}

/** Whose outline the order still uses. Null only once both the length and the width are the tailor's own. */
internal val LiveTicket.readBy: ReadBy?
    get() = scan?.takeIf {
        it.grain != null && (input.length == "${it.grain}" || input.width == "${it.width}")
    }?.reading?.by

internal fun availableHeap() = Runtime.getRuntime().run { maxMemory() - totalMemory() + freeMemory() }

private val CLASSIC_EDGE = Um((CLASSIC_EDGE_UNCERTAINTY.value * 1_000).roundToLong())
