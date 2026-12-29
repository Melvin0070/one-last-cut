package com.onelastcut.vision.reading

import com.onelastcut.core.model.DecodeFigures
import com.onelastcut.core.model.InferenceFacts
import com.onelastcut.core.model.InferenceStage
import com.onelastcut.core.model.ModelId
import com.onelastcut.core.model.ModelRuntime
import com.onelastcut.core.model.Tensor
import com.onelastcut.core.model.TensorType
import com.onelastcut.ml.MobileSamAbi
import com.onelastcut.ml.MobileSamAbi.Companion.INPUT_SIDE
import com.onelastcut.ml.MobileSamAbi.Companion.MASK_SIDE
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Box in crop pixels at 0.5 mm/px, from the inner hull of the tag sheets (section 3.1 step 1). */
data class PromptBox(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    init {
        require(left < right && top < bottom)
    }
}

/** A tap in crop pixels. */
data class PromptPoint(val x: Double, val y: Double, val onCloth: Boolean)

/** One timed model call, enough for the caller to write `LogEntry.Inference`. */
data class MobileSamCall(
    val stage: InferenceStage,
    val model: ModelId,
    val preprocessMs: Double,
    val postprocessMs: Double,
    val prompts: Int,
    val facts: InferenceFacts,
    val figures: DecodeFigures?,
)

sealed interface MobileSamResult {
    /** The admitted candidate, still at the decoder's resolution. [maskAt] reads it on the crop's own pixels. */
    class Mask internal constructor(
        val predictedIou: Double,
        val stability: Double,
        private val logits: FloatArray,
        private val frame: ModelFrame,
    ) : MobileSamResult {
        /** Side of one mask cell on the crop. An edge cannot be placed much better than this from the mask alone. */
        val cellPx: Double get() = max(frame.width, frame.height).toDouble() / MASK_SIDE

        /** Foreground probability at the centre of crop pixel ([x], [y]): bilinear on the logits, then the sigmoid. */
        fun maskAt(x: Int, y: Int): Float {
            val u = ((x + 0.5) * frame.scaleX / CELL - 0.5).coerceIn(0.0, MASK_SIDE - 1.0)
            val v = ((y + 0.5) * frame.scaleY / CELL - 0.5).coerceIn(0.0, MASK_SIDE - 1.0)
            val x0 = minOf(u.toInt(), MASK_SIDE - 2)
            val y0 = minOf(v.toInt(), MASK_SIDE - 2)
            val fx = u - x0
            val fy = v - y0
            val i = y0 * MASK_SIDE + x0
            val top = logits[i] * (1 - fx) + logits[i + 1] * fx
            val low = logits[i + MASK_SIDE] * (1 - fx) + logits[i + MASK_SIDE + 1] * fx
            return sigmoid(top * (1 - fy) + low * fy)
        }
    }

    sealed interface Refusal : MobileSamResult

    /** The self-test chose no backend for this model: the files are absent, unpinned or failed their check. */
    data class ModelNotInstalled(val missing: List<ModelId>) : Refusal

    /** The model was run and gave nothing. [status] is the runtime's own `failed:<reason>`. */
    data class RunFailed(val model: ModelId, val status: String) : Refusal

    /** Output tensors do not match [MobileSamAbi], or there are more prompts than its slots. */
    data class ContractMismatch(val model: ModelId, val detail: String) : Refusal

    /** No candidate passed [ModelMaskAdmission]. */
    data object OutlineAmbiguous : Refusal
}

/** How a crop lies in the encoder's square input: scaled to fit the long side, against the top-left corner. */
internal class ModelFrame(val width: Int, val height: Int) {
    val fittedWidth = fitted(width)
    val fittedHeight = fitted(height)

    // Each axis has its own scale because the fitted size is a whole number of pixels.
    val scaleX = fittedWidth.toDouble() / width
    val scaleY = fittedHeight.toDouble() / height

    private fun fitted(side: Int) = max(1, Math.rint(side.toDouble() * INPUT_SIDE / max(width, height)).toInt())
}

/**
 * Encoder once per crop, decoder once per prompt set (section 3.2, 3.3). Builds on the public [ModelRuntime]; the
 * runtime picks and reports the backend, and every call is reported to [record] with its timings. Preprocessing is
 * revision 1 of `tools/models/fixture.py`, which also made the reference tensors.
 */
class MobileSamSegmenter(
    private val runtime: ModelRuntime,
    private val abi: MobileSamAbi,
    private val record: (MobileSamCall) -> Unit,
) {
    private class Encoded(val embedding: Tensor, val frame: ModelFrame)

    private var encoded: Encoded? = null

    /** Null when both models can run; otherwise the refusal to show. */
    suspend fun availability(): MobileSamResult.ModelNotInstalled? {
        val chosen = runtime.selfTest().chosen
        val missing = listOf(ModelId.MOBILESAM_ENC, ModelId.MOBILESAM_DEC).filter { chosen[it] == null }
        return if (missing.isEmpty()) null else MobileSamResult.ModelNotInstalled(missing)
    }

    /** Encodes [rgb] (0.5 mm/px crop, packed RGB). A later [decode] reuses the embedding until the next encode. */
    suspend fun encode(width: Int, height: Int, rgb: IntArray): MobileSamResult.Refusal? {
        encoded = null
        availability()?.let { return it }
        require(width > 0 && height > 0 && rgb.size == width * height)
        val start = TimeSource.Monotonic.markNow()
        val frame = ModelFrame(width, height)
        val image = Tensor(TensorType.FLOAT32, MobileSamAbi.IMAGE_SHAPE, modelImage(frame, rgb))
        val preMs = start.ms()
        val result = runtime.run(ModelId.MOBILESAM_ENC, mapOf(abi.image to image))
        val after = TimeSource.Monotonic.markNow()
        val out = result.outputs[abi.embeddingOut]
        val refusal = when {
            result.facts.delegateStatus != OK ->
                MobileSamResult.RunFailed(ModelId.MOBILESAM_ENC, result.facts.delegateStatus)
            out == null || out.type != TensorType.FLOAT32 || out.shape != MobileSamAbi.EMBEDDING_SHAPE ->
                MobileSamResult.ContractMismatch(ModelId.MOBILESAM_ENC, "embedding ${out?.shape}")
            else -> null
        }
        if (refusal == null) encoded = Encoded(checkNotNull(out), frame)
        record(
            MobileSamCall(
                InferenceStage.ENCODE, ModelId.MOBILESAM_ENC, preMs, after.ms(), 0, result.facts, figures = null,
            ),
        )
        return refusal
    }

    /** The best candidate that lies inside [box] and passes [ModelMaskAdmission], or why there is none. */
    suspend fun decode(box: PromptBox, points: List<PromptPoint> = emptyList()): MobileSamResult {
        val (embedding, frame) = checkNotNull(encoded) { "encode first" }.let { it.embedding to it.frame }
        val used = 2 + points.size
        if (used > abi.points) {
            return MobileSamResult.ContractMismatch(ModelId.MOBILESAM_DEC, "$used prompts for ${abi.points} slots")
        }
        val start = TimeSource.Monotonic.markNow()
        val coords = floats(abi.points * 2)
        val labels = floats(abi.points)
        fun put(x: Double, y: Double, label: Float) {
            coords.putFloat((x * frame.scaleX).toFloat()).putFloat((y * frame.scaleY).toFloat())
            labels.putFloat(label)
        }
        put(box.left, box.top, MobileSamAbi.BOX_TOP_LEFT)
        put(box.right, box.bottom, MobileSamAbi.BOX_BOTTOM_RIGHT)
        for (point in points) {
            put(point.x, point.y, if (point.onCloth) MobileSamAbi.POSITIVE else MobileSamAbi.NEGATIVE)
        }
        repeat(abi.points - used) { put(0.0, 0.0, MobileSamAbi.PADDING) }
        val inputs = mapOf(
            abi.embeddingIn to Tensor(embedding.type, embedding.shape, embedding.data.rewound()),
            abi.coords to Tensor(TensorType.FLOAT32, listOf(1, abi.points, 2), coords.apply { flip() }),
            abi.labels to Tensor(TensorType.FLOAT32, listOf(1, abi.points), labels.apply { flip() }),
        )
        val preMs = start.ms()
        val result = runtime.run(ModelId.MOBILESAM_DEC, inputs)
        val after = TimeSource.Monotonic.markNow()
        val chosen = if (result.facts.delegateStatus == OK) {
            choose(result.outputs, frame, box)
        } else {
            MobileSamResult.RunFailed(ModelId.MOBILESAM_DEC, result.facts.delegateStatus)
        }
        val figures = (chosen as? MobileSamResult.Mask)?.let {
            DecodeFigures(it.predictedIou, it.stability, null, null, null)
        }
        record(
            MobileSamCall(
                InferenceStage.DECODE, ModelId.MOBILESAM_DEC, preMs, after.ms(), used, result.facts, figures,
            ),
        )
        return chosen
    }

    private fun choose(outputs: Map<String, Tensor>, frame: ModelFrame, box: PromptBox): MobileSamResult {
        fun mismatch(detail: String) = MobileSamResult.ContractMismatch(ModelId.MOBILESAM_DEC, detail)
        val masks = outputs[abi.masks] ?: return mismatch("no masks")
        val scores = outputs[abi.scores] ?: return mismatch("no scores")
        if (masks.type != TensorType.FLOAT32 || scores.type != TensorType.FLOAT32) return mismatch("non-float outputs")
        if (masks.shape != MobileSamAbi.MASKS_SHAPE) return mismatch("masks ${masks.shape}")
        if (scores.shape != MobileSamAbi.SCORES_SHAPE) return mismatch("scores ${scores.shape}")
        val m = masks.data.rewound().asFloatBuffer()
        val s = scores.data.rewound().asFloatBuffer()
        if (m.remaining() != MobileSamAbi.CANDIDATES * MASK_SIDE * MASK_SIDE ||
            s.remaining() != MobileSamAbi.CANDIDATES
        ) {
            return mismatch("buffer size")
        }
        // Only the cells that hold the crop take part; what the model says about the padding means nothing.
        val columns = ceil(frame.fittedWidth / CELL).toInt()
        val rows = ceil(frame.fittedHeight / CELL).toInt()
        val grid = ModelMaskAdmissionRegistration(columns, rows)
        val bounds = ModelMaskAdmissionBox(
            floor(box.left * frame.scaleX / CELL).toInt().coerceAtLeast(0),
            floor(box.top * frame.scaleY / CELL).toInt().coerceAtLeast(0),
            ceil(box.right * frame.scaleX / CELL).toInt().coerceAtMost(columns),
            ceil(box.bottom * frame.scaleY / CELL).toInt().coerceAtMost(rows),
        )
        val logits = List(MobileSamAbi.CANDIDATES) { FloatArray(MASK_SIDE * MASK_SIDE).also(m::get) }
        val candidates = logits.map { values ->
            ModelMaskAdmissionCandidate(
                grid, s.get().toDouble(),
                FloatArray(columns * rows) { sigmoid(values[it / columns * MASK_SIDE + it % columns].toDouble()) },
            )
        }
        return when (val result = ModelMaskAdmission.select(grid, bounds, candidates)) {
            is ModelMaskAdmissionResult.Incomplete -> mismatch("${result.reason}")
            is ModelMaskAdmissionResult.Refused -> MobileSamResult.OutlineAmbiguous
            is ModelMaskAdmissionResult.Proposal -> MobileSamResult.Mask(
                result.candidate.predictedIou, result.stability, logits[result.candidateIndex], frame,
            )
        }
    }

    private companion object {
        const val OK = "ok"
    }
}

/** Encoder pixels per mask cell. */
private const val CELL = INPUT_SIDE.toDouble() / MASK_SIDE

/** The source's mean colour in 0..1. The graph turns it into the zeros the source pads with. */
private val PADDING_RGB = floatArrayOf(123.675f / 255f, 116.28f / 255f, 103.53f / 255f)

private fun sigmoid(logit: Double) = (1 / (1 + exp(-logit))).toFloat()

private fun floats(count: Int) = ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder())

private fun ByteBuffer.rewound() = duplicate().order(ByteOrder.nativeOrder()).apply { rewind() }

private fun TimeMark.ms() = elapsedNow().inWholeMicroseconds / 1000.0

/** The crop as the encoder takes it: RGB planes in 0..1, area-averaged like Pillow's BOX filter, then padded. */
internal fun modelImage(frame: ModelFrame, rgb: IntArray): ByteBuffer {
    val across = spans(frame.width, frame.fittedWidth)
    val down = spans(frame.height, frame.fittedHeight)
    // Pillow averages rows first and rounds to whole levels after each pass.
    val rows = Array(3) { ByteArray(frame.fittedWidth * frame.height) }
    for (y in 0 until frame.height) {
        for (u in 0 until frame.fittedWidth) {
            var r = 0
            var g = 0
            var b = 0
            for (x in across[u]) {
                val color = rgb[y * frame.width + x]
                r += color ushr 16 and 255
                g += color ushr 8 and 255
                b += color and 255
            }
            val count = across[u].count()
            val i = y * frame.fittedWidth + u
            rows[0][i] = mean(r, count)
            rows[1][i] = mean(g, count)
            rows[2][i] = mean(b, count)
        }
    }
    val image = floats(3 * INPUT_SIDE * INPUT_SIDE)
    val out = image.asFloatBuffer()
    for (channel in 0..2) {
        val plane = rows[channel]
        for (v in 0 until INPUT_SIDE) {
            for (u in 0 until INPUT_SIDE) {
                if (u >= frame.fittedWidth || v >= frame.fittedHeight) {
                    out.put(PADDING_RGB[channel])
                    continue
                }
                var sum = 0
                for (y in down[v]) sum += plane[y * frame.fittedWidth + u].toInt() and 255
                out.put((mean(sum, down[v].count()).toInt() and 255) / 255f)
            }
        }
    }
    return image
}

private fun mean(sum: Int, count: Int) = ((2 * sum + count) / (2 * count)).toByte()

/** The source pixels behind each output pixel, chosen by their centres as Pillow does. */
private fun spans(from: Int, to: Int): List<IntRange> {
    val scale = from.toDouble() / to
    val reach = max(scale, 1.0) / 2
    return List(to) {
        val centre = (it + 0.5) * scale
        val first = (centre - reach + 0.5).toInt().coerceIn(0, from - 1)
        first until (centre + reach + 0.5).toInt().coerceIn(first + 1, from)
    }
}

/**
 * Section 3.1 step 1: the tag hull rectangle in table mm mapped to crop pixels. Like the metric raster, crop rows go
 * toward smaller table Y from [cropTopMm].
 */
fun promptBoxFromTagHull(
    hullMinX: Double,
    hullMinY: Double,
    hullMaxX: Double,
    hullMaxY: Double,
    cropLeftMm: Double,
    cropTopMm: Double,
): PromptBox = PromptBox(
    (hullMinX - cropLeftMm) / CLASSIC_MM_PER_PIXEL,
    (cropTopMm - hullMaxY) / CLASSIC_MM_PER_PIXEL,
    (hullMaxX - cropLeftMm) / CLASSIC_MM_PER_PIXEL,
    (cropTopMm - hullMinY) / CLASSIC_MM_PER_PIXEL,
)
