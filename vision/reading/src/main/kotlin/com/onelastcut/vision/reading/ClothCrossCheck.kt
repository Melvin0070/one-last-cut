package com.onelastcut.vision.reading

import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.ModelRuntime
import com.onelastcut.ml.MobileSamAbi
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.sqrt

/** Why a photo could not be cross-checked. It says nothing about the cloth. */
enum class CrossCheckFault {
    INVALID_CROP,
    OUTLINE_AMBIGUOUS,

    /** Some stretch of the model's edge is known to no better than 10 mm (section 4). */
    EDGE_UNCLEAR,
    UNSAFE_SHAPE,
    MODEL_UNAVAILABLE,
    MODEL_FAILED,
    CONTRACT_MISMATCH,
}

enum class DifferenceKind {
    /** The model counts as cloth what the colour reading leaves out. */
    MODEL_BEYOND,

    /** The model leaves out what the colour reading counts as cloth. */
    MODEL_SHORT,

    /** The model sees an opening where the colour reading found none. */
    MODEL_OPENING,

    /** The model sees a second piece, apart from the cloth. */
    MODEL_PIECE,
}

/**
 * One place where the outlines part by more than the tolerance, in the box between the two corners of the crop. [left]
 * and [top] are where that box starts, from the upper-left corner of the colour outline's own box, and are negative
 * outside it. [depth] is how far the place reaches from the edge it starts at. For an opening or a piece it is how far
 * that reaches from anything colour found.
 */
data class OutlineDifference(
    val kind: DifferenceKind,
    val left: Mm,
    val top: Mm,
    val depth: Mm,
    val topLeft: ClassicMatPoint,
    val bottomRight: ClassicMatPoint,
) {
    val width get() = Mm(bottomRight.x.value - topLeft.x.value)
    val height get() = Mm(bottomRight.y.value - topLeft.y.value)
}

sealed interface CrossCheckResult {
    /**
     * Agreement is the absence of [differences]. It makes neither outline more certain. [beyond] and [short] are the
     * farthest the model's edge lies outside and inside the colour reading's anywhere.
     */
    data class Compared(
        val tolerance: Mm,
        val beyond: Mm,
        val short: Mm,
        val differences: List<OutlineDifference>,
    ) : CrossCheckResult

    data class NotChecked(val fault: CrossCheckFault, val detail: String? = null) : CrossCheckResult
}

/**
 * A second look at a crop that the colour reading has outlined. MobileSAM outlines the cloth from the photo alone, and
 * the two are compared. Its mask never leaves this class: it is not an outline to plan on.
 */
class ClothCrossCheck(
    runtime: ModelRuntime,
    abi: MobileSamAbi,
    /** Runs the comparison, so that the caller can time it apart from the model calls. */
    private val comparing: (() -> CrossCheckResult) -> CrossCheckResult = { it() },
    record: (MobileSamCall) -> Unit,
) {
    private val sam = MobileSamSegmenter(runtime, abi, record)

    /** The crop is the one [ClassicMatSegmenter.segment] read [colour] from. The caller must not modify [rgb]. */
    suspend fun check(width: Int, height: Int, rgb: IntArray, colour: ClassicMatResult.Outline): CrossCheckResult {
        if (!ClassicMatSegmenter.accepts(width, height, rgb)) return refused(CrossCheckFault.INVALID_CROP)
        sam.encode(width, height, rgb)?.let { return refused(it) }

        // The margin must be bare mat, so the cloth lies inside it and the box can leave it out.
        val margin = ClassicMatSegmenter.RING_PX.toDouble()
        val whole = PromptBox(margin, margin, width - margin, height - margin)
        val first = when (val result = sam.decode(whole)) {
            is MobileSamResult.Refusal -> return refused(result)
            is MobileSamResult.Mask -> result
        }
        val around = bounds(first, width, height) ?: return refused(CrossCheckFault.OUTLINE_AMBIGUOUS)
        val near = PromptBox(
            max(margin, around.left - REGROW_PX), max(margin, around.top - REGROW_PX),
            minOf(width - margin, around.right + REGROW_PX), minOf(height - margin, around.bottom + REGROW_PX),
        )
        // A closer box gives a steadier edge. It must also find the same cloth, or the photo has more than one answer.
        val second = when (val result = sam.decode(near)) {
            is MobileSamResult.Refusal -> return refused(result)
            is MobileSamResult.Mask -> result
        }
        if (!agree(first, second, width, height)) return refused(CrossCheckFault.OUTLINE_AMBIGUOUS)
        return comparing { compare(second, width, height, colour) }
    }

    private fun compare(
        mask: MobileSamResult.Mask,
        width: Int,
        height: Int,
        colour: ClassicMatResult.Outline,
    ): CrossCheckResult {
        val level = ByteArray(width * height) {
            val p = mask.maskAt(it % width, it / width)
            when {
                p >= HIGH -> SURE
                p >= FOREGROUND -> LIKELY
                p >= LOW -> UNLIKELY
                else -> NONE
            }
        }
        val pixels = ClassicMatMask(width, height)
        val cloth = ByteArray(level.size) { if (level[it] >= LIKELY) 1 else 0 }
        pixels.close(cloth, ClassicMatSegmenter.CLOSE_RADIUS_PX)
        val pieces = cloth.copyOf()
        if (!pixels.keepLargest(cloth)) return refused(CrossCheckFault.UNSAFE_SHAPE)
        for (i in pieces.indices) if (cloth[i].toInt() == 1) pieces[i] = 0
        val spread = edgeSpreadPx(level, cloth, width) * CLASSIC_MM_PER_PIXEL
        if (spread > MAX_SPREAD_MM) return refused(CrossCheckFault.EDGE_UNCLEAR)
        val doubt = max(spread, mask.cellPx * CLASSIC_MM_PER_PIXEL) + CLASSIC_EDGE_UNCERTAINTY.value
        val tolerance = Mm(ceil(doubt * 2) / 2 + CLASSIC_EDGE_UNCERTAINTY.value)
        return compareOutlines(pixels, cloth, pieces, colour, width, tolerance)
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

    private fun refused(fault: CrossCheckFault, detail: String? = null) = CrossCheckResult.NotChecked(fault, detail)

    private fun refused(result: MobileSamResult.Refusal) = when (result) {
        is MobileSamResult.ModelNotInstalled ->
            refused(CrossCheckFault.MODEL_UNAVAILABLE, result.missing.joinToString())
        is MobileSamResult.RunFailed -> refused(CrossCheckFault.MODEL_FAILED, "${result.model} ${result.status}")
        is MobileSamResult.ContractMismatch ->
            refused(CrossCheckFault.CONTRACT_MISMATCH, "${result.model} ${result.detail}")
        MobileSamResult.OutlineAmbiguous -> refused(CrossCheckFault.OUTLINE_AMBIGUOUS)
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
    }
}
