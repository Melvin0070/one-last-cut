package com.onelastcut.vision.reading

import com.onelastcut.core.model.InferenceFacts
import com.onelastcut.core.model.InferenceStage
import com.onelastcut.core.model.ModelId
import com.onelastcut.core.model.ModelRuntime
import com.onelastcut.core.model.Tensor
import com.onelastcut.core.model.TensorType
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.time.TimeSource

/**
 * The decoder ABI this integration expects: SAM's two-corner box (labels 2 and 3) plus points, multimask output with
 * mask channels before height and width. The inspected AI Hub release does not match it (plans/12), so no shipped
 * file is assumed; a model that disagrees is refused, never reinterpreted.
 */
data class MobileSamAbi(
    val inputSide: Int,
    val embeddingShape: List<Int>,
    val imageInput: String = "image",
    val embeddingName: String = "image_embeddings",
    val coordsName: String = "point_coords",
    val labelsName: String = "point_labels",
    val masksName: String = "masks",
    val scoresName: String = "scores",
)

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
)

sealed interface MobileSamResult {
    /** Candidate masks upsampled to the crop: logits > 0 is foreground. Highest score first. */
    data class Masks(val width: Int, val height: Int, val candidates: List<Candidate>) : MobileSamResult

    data class Candidate(val mask: BooleanArray, val score: Double)

    sealed interface Refusal : MobileSamResult {
        val action: String
    }

    /** The self-test chose no backend for this model: the files are absent, unpinned or failed their check. */
    data class ModelNotInstalled(val missing: List<ModelId>) : Refusal {
        override val action = "AI reading is not available on this phone. Use the mat (classic) or manual mode."
    }

    /** Output tensors do not match [MobileSamAbi]. */
    data class ContractMismatch(val model: ModelId, val detail: String) : Refusal {
        override val action = "The installed model does not match this app. Use classic or manual mode."
    }
}

/**
 * Encoder once per crop, decoder once per prompt set (section 3.2, 3.3). Builds on the public [ModelRuntime]; the
 * runtime picks and logs the backend, and every call is reported to [record] with its timings.
 */
class MobileSamSegmenter(
    private val runtime: ModelRuntime,
    private val abi: MobileSamAbi,
    private val record: (MobileSamCall) -> Unit,
) {
    private var embedding: Tensor? = null
    private var geometry: Geometry? = null

    private class Geometry(val width: Int, val height: Int, val scale: Double)

    /** Null when both models are installed; otherwise the refusal to show. */
    suspend fun availability(): MobileSamResult.ModelNotInstalled? {
        val chosen = runtime.selfTest().chosen
        val missing = listOf(ModelId.MOBILESAM_ENC, ModelId.MOBILESAM_DEC).filter { chosen[it] == null }
        return if (missing.isEmpty()) null else MobileSamResult.ModelNotInstalled(missing)
    }

    /** Encodes [rgb] (0.5 mm/px crop, packed RGB). A later [decode] reuses the embedding until the next encode. */
    suspend fun encode(width: Int, height: Int, rgb: IntArray): MobileSamResult.Refusal? {
        availability()?.let { return it }
        require(rgb.size == width * height)
        val pre = TimeSource.Monotonic.markNow()
        val side = abi.inputSide
        // Fit the long side, pad bottom and right; area sampling keeps thin edges from aliasing.
        val scale = max(width, height).toDouble() / side
        val image = ByteBuffer.allocateDirect(side * side * 3 * 4).order(ByteOrder.nativeOrder())
        for (v in 0 until side) {
            for (u in 0 until side) {
                val x0 = (u * scale).toInt()
                val y0 = (v * scale).toInt()
                val x1 = minOf(width, max(x0 + 1, ((u + 1) * scale).toInt()))
                val y1 = minOf(height, max(y0 + 1, ((v + 1) * scale).toInt()))
                var r = 0.0
                var g = 0.0
                var b = 0.0
                var n = 0
                for (y in y0 until y1) {
                    for (x in x0 until x1) {
                        val c = rgb[y * width + x]
                        r += (c ushr 16) and 255
                        g += (c ushr 8) and 255
                        b += c and 255
                        n++
                    }
                }
                val k = if (n == 0) 0.0 else 1.0 / (255.0 * n)
                image.putFloat((r * k).toFloat()).putFloat((g * k).toFloat()).putFloat((b * k).toFloat())
            }
        }
        image.rewind()
        val input = Tensor(TensorType.FLOAT32, listOf(1, side, side, 3), image)
        val preMs = pre.elapsedNow().inWholeMicroseconds / 1000.0
        val result = runtime.run(ModelId.MOBILESAM_ENC, mapOf(abi.imageInput to input))
        val post = TimeSource.Monotonic.markNow()
        val out = result.outputs[abi.embeddingName]
        val refusal = if (out == null || out.type != TensorType.FLOAT32 || out.shape != abi.embeddingShape) {
            MobileSamResult.ContractMismatch(ModelId.MOBILESAM_ENC, "embedding ${out?.shape}")
        } else {
            null
        }
        embedding = out.takeIf { refusal == null }
        geometry = Geometry(width, height, scale).takeIf { refusal == null }
        record(
            MobileSamCall(
                InferenceStage.ENCODE, ModelId.MOBILESAM_ENC, preMs,
                post.elapsedNow().inWholeMicroseconds / 1000.0, 0, result.facts,
            ),
        )
        return refusal
    }

    suspend fun decode(box: PromptBox, points: List<PromptPoint> = emptyList()): MobileSamResult {
        val emb = checkNotNull(embedding) { "encode first" }
        val geo = geometry!!
        val pre = TimeSource.Monotonic.markNow()
        val n = 2 + points.size
        val coords = ByteBuffer.allocateDirect(n * 2 * 4).order(ByteOrder.nativeOrder())
        val labels = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder())
        fun put(x: Double, y: Double, label: Float) {
            coords.putFloat((x / geo.scale).toFloat()).putFloat((y / geo.scale).toFloat())
            labels.putFloat(label)
        }
        put(box.left, box.top, BOX_TOP_LEFT)
        put(box.right, box.bottom, BOX_BOTTOM_RIGHT)
        points.forEach { put(it.x, it.y, if (it.onCloth) 1f else 0f) }
        coords.rewind()
        labels.rewind()
        val inputs = mapOf(
            abi.embeddingName to emb.also { it.data.rewind() },
            abi.coordsName to Tensor(TensorType.FLOAT32, listOf(1, n, 2), coords),
            abi.labelsName to Tensor(TensorType.FLOAT32, listOf(1, n), labels),
        )
        val preMs = pre.elapsedNow().inWholeMicroseconds / 1000.0
        val result = runtime.run(ModelId.MOBILESAM_DEC, inputs)
        val post = TimeSource.Monotonic.markNow()
        val parsed = parse(result.outputs, geo)
        record(
            MobileSamCall(
                InferenceStage.DECODE, ModelId.MOBILESAM_DEC, preMs,
                post.elapsedNow().inWholeMicroseconds / 1000.0, n, result.facts,
            ),
        )
        return parsed
    }

    private fun parse(outputs: Map<String, Tensor>, geo: Geometry): MobileSamResult {
        val masks = outputs[abi.masksName]
        val scores = outputs[abi.scoresName]
        fun mismatch(d: String) = MobileSamResult.ContractMismatch(ModelId.MOBILESAM_DEC, d)
        if (masks == null || scores == null) return mismatch("missing outputs ${outputs.keys}")
        if (masks.type != TensorType.FLOAT32 || scores.type != TensorType.FLOAT32) return mismatch("non-float outputs")
        if (masks.shape.size != 4 || masks.shape[0] != 1) return mismatch("masks ${masks.shape}")
        val count = masks.shape[1]
        val mh = masks.shape[2]
        val mw = masks.shape[3]
        if (scores.shape != listOf(1, count)) return mismatch("scores ${scores.shape} for masks ${masks.shape}")
        val m = masks.data.duplicate().order(ByteOrder.nativeOrder()).apply { rewind() }.asFloatBuffer()
        val s = scores.data.duplicate().order(ByteOrder.nativeOrder()).apply { rewind() }.asFloatBuffer()
        if (m.remaining() != count * mh * mw || s.remaining() != count) return mismatch("buffer size")
        // Low-res mask covers the padded square input; map each crop pixel through the same scale.
        val cellPerCropPx = mw / (abi.inputSide * geo.scale)
        val candidates = (0 until count).map { c ->
            val score = s.get(c).toDouble()
            if (!score.isFinite()) return mismatch("non-finite score")
            val mask = BooleanArray(geo.width * geo.height) { i ->
                val u = ((i % geo.width + 0.5) * cellPerCropPx).toInt().coerceIn(0, mw - 1)
                val v = ((i / geo.width + 0.5) * cellPerCropPx * mh / mw).toInt().coerceIn(0, mh - 1)
                m.get(c * mh * mw + v * mw + u) > 0f
            }
            MobileSamResult.Candidate(mask, score)
        }.sortedByDescending { it.score }
        return MobileSamResult.Masks(geo.width, geo.height, candidates)
    }

    private companion object {
        const val BOX_TOP_LEFT = 2f
        const val BOX_BOTTOM_RIGHT = 3f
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
