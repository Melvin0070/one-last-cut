package com.onelastcut.vision.reading

import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.ModelRuntime
import com.onelastcut.ml.MobileSamAbi
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.sqrt

enum class ModelClothFault {
    INVALID_CROP,

    /** The margin is not one even colour. Openings are found by the mat showing through, so there is nothing to find. */
    NEEDS_MAT,

    /** The cloth is too close to the mat's colour to tell an opening from cloth. */
    LOW_CONTRAST,
    OUTLINE_AMBIGUOUS,

    /** Some stretch of the edge is known to no better than 10 mm (section 4). */
    EDGE_UNCLEAR,

    /** The mat's colour shows inside the edge, or something else outside it, further than the stated uncertainty. */
    OUTLINE_CONTRADICTED,
    UNSAFE_SHAPE,
    MODEL_UNAVAILABLE,
    MODEL_FAILED,
    CONTRACT_MISMATCH,
}

sealed interface ModelClothResult {
    /**
     * A proposal in the same frame and form as the classic one, so that it goes through the same checks. The real edge
     * is taken to lie within [uncertainty] of [shape]. That is the mask's own spread and resolution, not a measurement.
     */
    data class Outline(
        val shape: ClassicMatResult.Outline,
        val uncertainty: Mm,
        val predictedIou: Double,
        val stability: Double,
    ) : ModelClothResult

    data class Refusal(val fault: ModelClothFault, val detail: String? = null) : ModelClothResult
}

/**
 * The AI reading of one crop: MobileSAM proposes the outer edge, and the mat's colour finds the openings inside it.
 * MobileSAM draws one filled shape and passes over cut-outs, so its mask is never taken as proof that there are none.
 */
class ModelClothSegmenter(runtime: ModelRuntime, abi: MobileSamAbi, record: (MobileSamCall) -> Unit) {
    private val sam = MobileSamSegmenter(runtime, abi, record)

    /** The crop is that of [ClassicMatSegmenter.segment], and the caller must not modify [rgb] meanwhile. */
    suspend fun segment(width: Int, height: Int, rgb: IntArray, matPresent: Boolean): ModelClothResult {
        if (!ClassicMatSegmenter.accepts(width, height, rgb)) return refused(ModelClothFault.INVALID_CROP)
        if (!matPresent) return refused(ModelClothFault.NEEDS_MAT)
        val mat = ClassicMatSegmenter.sampleMat(width, height, rgb) ?: return refused(ModelClothFault.NEEDS_MAT)
        sam.encode(width, height, rgb)?.let { return refused(it) }

        // The margin must be bare mat, so the cloth lies inside it and the box can leave it out.
        val margin = ClassicMatSegmenter.RING_PX.toDouble()
        val whole = PromptBox(margin, margin, width - margin, height - margin)
        val first = when (val result = sam.decode(whole)) {
            is MobileSamResult.Refusal -> return refused(result)
            is MobileSamResult.Mask -> result
        }
        val around = bounds(first, width, height) ?: return refused(ModelClothFault.OUTLINE_AMBIGUOUS)
        val near = PromptBox(
            max(margin, around.left - REGROW_PX), max(margin, around.top - REGROW_PX),
            minOf(width - margin, around.right + REGROW_PX), minOf(height - margin, around.bottom + REGROW_PX),
        )
        // A closer box gives a steadier edge. It must also find the same cloth, or the photo has more than one answer.
        val second = when (val result = sam.decode(near)) {
            is MobileSamResult.Refusal -> return refused(result)
            is MobileSamResult.Mask -> result
        }
        if (!agree(first, second, width, height)) return refused(ModelClothFault.OUTLINE_AMBIGUOUS)
        return outline(second, width, height, rgb, mat)
    }

    private fun outline(
        mask: MobileSamResult.Mask,
        width: Int,
        height: Int,
        rgb: IntArray,
        mat: DoubleArray,
    ): ModelClothResult {
        val level = ByteArray(rgb.size) {
            val p = mask.maskAt(it % width, it / width)
            when {
                p >= HIGH -> SURE
                p >= FOREGROUND -> LIKELY
                p >= LOW -> UNLIKELY
                else -> NONE
            }
        }
        val pixels = ClassicMatMask(width, height)
        val cloth = ByteArray(rgb.size) { if (level[it] >= LIKELY) 1 else 0 }
        val closed = cloth.copyOf()
        pixels.close(closed, ClassicMatSegmenter.CLOSE_RADIUS_PX)
        if (!pixels.keepLargest(closed)) return refused(ModelClothFault.UNSAFE_SHAPE)

        val spread = edgeSpreadPx(level, closed, width) * CLASSIC_MM_PER_PIXEL
        if (spread > MAX_SPREAD_MM) return refused(ModelClothFault.EDGE_UNCLEAR)
        val doubt = max(spread, mask.cellPx * CLASSIC_MM_PER_PIXEL) + CLASSIC_EDGE_UNCERTAINTY.value
        val uncertainty = Mm(ceil(doubt * 2) / 2)

        val delta = FloatArray(rgb.size)
        val lab = DoubleArray(3)
        val histogram = IntArray(HISTOGRAM)
        var count = 0
        for (i in rgb.indices) {
            ClassicMatColor.lab(rgb[i], lab)
            delta[i] = ClassicMatColor.distance(lab, mat).toFloat()
            if (closed[i].toInt() == 1) {
                histogram[delta[i].toInt()]++
                count++
            }
        }
        val median = histogram.asSequence().runningReduce(Int::plus).indexOfFirst { it >= (count + 1) / 2 }
        if (median < ClassicMatSegmenter.MIN_CLOTH_CONTRAST) return refused(ModelClothFault.LOW_CONTRAST)
        // Halfway between mat and cloth, where a blurred cut edge crosses from one to the other.
        val matLimit = max(ClassicMatSegmenter.MIN_CLOTH_CONTRAST, median / 2.0)
        for (i in cloth.indices) if (delta[i] <= matLimit) cloth[i] = 0
        pixels.contradiction(closed, cloth, delta, uncertainty)?.let {
            return refused(ModelClothFault.OUTLINE_CONTRADICTED, it)
        }
        val result = ClassicMatSegmenter.interior(pixels, closed, cloth, delta, byColour = true)
        val shape = result as? ClassicMatResult.Outline ?: return refused(ModelClothFault.UNSAFE_SHAPE)
        return ModelClothResult.Outline(shape, uncertainty, mask.predictedIou, mask.stability)
    }

    /**
     * The widest gap between the 0.3 and 0.7 contours: the 90th percentile over each 50 mm square the edge crosses, and
     * the largest of those. One blurred side is not averaged away by three sharp ones.
     */
    private fun edgeSpreadPx(level: ByteArray, cloth: ByteArray, width: Int): Double {
        fun distance(i: Int, wanted: (Byte) -> Boolean): Double {
            val x = i % width
            val y = i / width
            var best = Double.POSITIVE_INFINITY
            for (r in 0..SEARCH_PX) {
                if (r > best) break
                for (dy in -r..r) {
                    val step = if (dy == -r || dy == r || r == 0) 1 else 2 * r
                    for (dx in -r..r step step) {
                        val nx = x + dx
                        val ny = y + dy
                        if (nx !in 0 until width || ny !in 0 until level.size / width) continue
                        if (wanted(level[ny * width + nx])) best = minOf(best, sqrt((dx * dx + dy * dy).toDouble()))
                    }
                }
            }
            return best
        }
        val squares = HashMap<Int, ArrayList<Double>>()
        for (i in cloth.indices) {
            val x = i % width
            val y = i / width
            if (cloth[i].toInt() != 1 || (x + y) % SAMPLE_EVERY != 0) continue
            // Cloth never reaches the crop's border here, so every neighbour exists.
            if (cloth[i - 1] + cloth[i + 1] + cloth[i - width] + cloth[i + width] == 4) continue
            val sure = distance(i) { it == SURE }
            val none = distance(i) { it == NONE }
            squares.getOrPut(y / SQUARE_PX * width + x / SQUARE_PX) { ArrayList() } += sure + none
        }
        return squares.values.filter { it.size >= MIN_SAMPLES }
            .maxOfOrNull { samples -> samples.sorted()[(samples.size * 9 - 1) / 10] } ?: Double.POSITIVE_INFINITY
    }

    private fun bounds(mask: MobileSamResult.Mask, width: Int, height: Int): PromptBox? {
        var left = width
        var top = height
        var right = 0
        var bottom = 0
        for (y in 0 until height step COARSE_PX) {
            for (x in 0 until width step COARSE_PX) {
                if (mask.maskAt(x, y) < FOREGROUND) continue
                left = minOf(left, x)
                right = max(right, x)
                top = minOf(top, y)
                bottom = max(bottom, y)
            }
        }
        if (left >= right || top >= bottom) return null
        return PromptBox(left.toDouble(), top.toDouble(), right.toDouble(), bottom.toDouble())
    }

    private fun agree(a: MobileSamResult.Mask, b: MobileSamResult.Mask, width: Int, height: Int): Boolean {
        var both = 0
        var either = 0
        for (y in 0 until height step COARSE_PX) {
            for (x in 0 until width step COARSE_PX) {
                val inA = a.maskAt(x, y) >= FOREGROUND
                val inB = b.maskAt(x, y) >= FOREGROUND
                if (inA && inB) both++
                if (inA || inB) either++
            }
        }
        return both >= MIN_AGREEMENT * either
    }

    private fun refused(fault: ModelClothFault, detail: String? = null) = ModelClothResult.Refusal(fault, detail)

    private fun refused(result: MobileSamResult.Refusal) = when (result) {
        is MobileSamResult.ModelNotInstalled ->
            refused(ModelClothFault.MODEL_UNAVAILABLE, result.missing.joinToString())
        is MobileSamResult.RunFailed -> refused(ModelClothFault.MODEL_FAILED, "${result.model} ${result.status}")
        is MobileSamResult.ContractMismatch ->
            refused(ModelClothFault.CONTRACT_MISMATCH, "${result.model} ${result.detail}")
        MobileSamResult.OutlineAmbiguous -> refused(ModelClothFault.OUTLINE_AMBIGUOUS)
    }

    private companion object {
        const val LOW = 0.3f
        const val FOREGROUND = 0.5f
        const val HIGH = 0.7f
        const val NONE: Byte = 0
        const val UNLIKELY: Byte = 1
        const val LIKELY: Byte = 2
        const val SURE: Byte = 3

        /** Starting values, set on synthetic scenes only. */
        const val REGROW_PX = 40.0 // 20 mm.
        const val MIN_AGREEMENT = 0.9
        const val COARSE_PX = 4

        const val MAX_SPREAD_MM = 10.0
        const val SEARCH_PX = 40
        const val SQUARE_PX = 100
        const val SAMPLE_EVERY = 4
        const val MIN_SAMPLES = 10
        const val HISTOGRAM = 512
    }
}
