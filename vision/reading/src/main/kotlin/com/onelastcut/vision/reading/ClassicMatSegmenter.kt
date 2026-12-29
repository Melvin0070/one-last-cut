package com.onelastcut.vision.reading

import com.onelastcut.core.model.Mm
import kotlin.math.ceil

internal const val CLASSIC_MM_PER_PIXEL = 0.5

/**
 * How far an outline, a hole or a skipped region from [ClassicMatSegmenter] may be from the edge in the raster. Closing
 * moves an edge by up to its 2 mm radius and the pixel-edge trace adds 0.5 mm. Not measured on cloth.
 */
val CLASSIC_EDGE_UNCERTAINTY = Mm(2.5)

/** Crop-local metric coordinates at pixel edges, positive right and down, not in the table frame. */
data class ClassicMatPoint(val x: Mm, val y: Mm)

sealed interface ClassicMatResult {
    /**
     * A raw raster proposal with no edge uncertainty or solver validity guarantee. [skipped] is background
     * the outline and [holes] claim as cloth; it needs the tailor's answer before the cloth is used.
     */
    data class Outline(
        val outer: List<ClassicMatPoint>,
        val holes: List<List<ClassicMatPoint>>,
        val skipped: List<SkippedRegion> = emptyList(),
    ) : ClassicMatResult

    sealed interface Refusal : ClassicMatResult {
        val action: String
    }

    data object NeedsMat : Refusal {
        override val action = "Classic mode needs the mat. Lay it or switch mode."
    }

    data object AmbiguousColor : Refusal {
        override val action = "Turn the mat over, or use AI or manual mode."
    }

    data object UnsafeShape : Refusal {
        override val action = "Show the entire cloth inside the prompt box, or trace it manually."
    }

    data object InvalidCrop : Refusal {
        override val action = "Supply a bounded rectified crop at 0.5 mm per pixel."
    }
}

/** Operates on an sRGB crop of the prompt box, sampled at 0.5 mm/px; alpha bits are ignored. */
object ClassicMatSegmenter {
    internal const val RING_PX = 60
    internal const val CLOSE_RADIUS_PX = 4
    private const val MAX_SIDE_PX = 4096
    private const val MAX_PIXELS = 8_100_000
    private const val MAX_HOLES = 128
    private const val HOLE_MIN_PIXELS = 1600 // 4 cm² = 400 mm² at 0.25 mm²/px.
    private const val OPEN: Byte = 2 // Outside the cloth, or inside a reported hole.
    private const val SMALL: Byte = 3
    private const val DOUBT: Byte = 4
    private const val MAX_MAT_SPREAD = 8.0
    internal const val MIN_CLOTH_CONTRAST = 10.0
    private const val MIN_SEPARABILITY = 0.5

    /**
     * The caller confirms mat presence: a homogeneous ring cannot establish that the intended mat is present.
     * The caller must not modify [rgb] during segmentation.
     */
    fun segment(width: Int, height: Int, rgb: IntArray, matPresent: Boolean): ClassicMatResult {
        if (!matPresent) return ClassicMatResult.NeedsMat
        if (!accepts(width, height, rgb)) return ClassicMatResult.InvalidCrop
        val mat = sampleMat(width, height, rgb) ?: return ClassicMatResult.NeedsMat
        val lab = DoubleArray(3)
        val delta = FloatArray(rgb.size)
        val histogram = IntArray(512)
        for (i in rgb.indices) {
            ClassicMatColor.lab(rgb[i], lab)
            val d = ClassicMatColor.distance(lab, mat).toFloat()
            delta[i] = d
            histogram[d.toInt()]++
        }
        val split = ClassicMatColor.otsu(histogram) ?: return ClassicMatResult.AmbiguousColor
        if (split.separability < MIN_SEPARABILITY) return ClassicMatResult.AmbiguousColor
        val mask = ClassicMatMask(width, height)
        val component = ByteArray(rgb.size)
        for (i in delta.indices) {
            if (delta[i] >= split.foregroundBin) {
                if (mask.onBoundary(i)) return ClassicMatResult.UnsafeShape
                component[i] = 1
            }
        }
        val gaps = component.copyOf()
        mask.close(component, CLOSE_RADIUS_PX)
        if (!mask.keepLargest(component)) return ClassicMatResult.UnsafeShape
        histogram.fill(0)
        var clothPixels = 0
        for (i in component.indices) {
            if (component[i].toInt() == 1) {
                histogram[delta[i].toInt()]++
                clothPixels++
            }
        }
        if ((0 until MIN_CLOTH_CONTRAST.toInt()).sumOf { histogram[it] } >= (clothPixels + 1) / 2) {
            return ClassicMatResult.AmbiguousColor
        }
        return interior(mask, component, gaps, delta, CLASSIC_EDGE_UNCERTAINTY, byColour = false)
    }

    internal fun accepts(width: Int, height: Int, rgb: IntArray) =
        width in (2 * RING_PX + 1)..MAX_SIDE_PX && height in (2 * RING_PX + 1)..MAX_SIDE_PX &&
            width * height <= MAX_PIXELS && rgb.size == width * height

    /**
     * The outline of [component], its cut-outs, and what the tailor must be asked about. [component] is the closed
     * mask with only the largest piece left, [cloth] the mask before closing, and [delta] the distance from the mat's
     * colour. Both masks are overwritten.
     *
     * With [byColour] the outline came from something that does not see openings, and [cloth] leaves out what has the
     * mat's colour. Openings are then taken from [cloth], and a doubtful one is asked about instead of refused.
     */
    internal fun interior(
        mask: ClassicMatMask,
        component: ByteArray,
        cloth: ByteArray,
        delta: FloatArray,
        uncertainty: Mm,
        byColour: Boolean,
    ): ClassicMatResult {
        val outer = mask.trace(component, component.indexOf(1), hole = false) ?: return ClassicMatResult.UnsafeShape
        mask.flood(component, 0, 0, OPEN)
        val edgePx = uncertainty.value / CLASSIC_MM_PER_PIXEL
        if (byColour) openByColour(mask, component, cloth, edgePx)
        val holes = ArrayList<List<ClassicMatPoint>>()
        for (i in component.indices) {
            if (component[i].toInt() != 0) continue
            val count = mask.flood(component, i, 0, OPEN)
            if (count <= HOLE_MIN_PIXELS) {
                for (j in 0 until count) component[mask.queue[j]] = SMALL
                continue
            }
            var matPixels = 0
            for (j in 0 until count) {
                if (delta[mask.queue[j]] <= MIN_CLOTH_CONTRAST) matPixels++
            }
            if (matPixels <= count / 2 && byColour) {
                for (j in 0 until count) component[mask.queue[j]] = DOUBT
                continue
            }
            if (matPixels <= count / 2 || holes.size == MAX_HOLES) return ClassicMatResult.UnsafeShape
            holes += mask.trace(component, i, hole = true) ?: return ClassicMatResult.UnsafeShape
        }
        return ClassicMatResult.Outline(outer, holes, skippedRegions(mask, component, cloth, edgePx))
    }

    /** Clears from [component] what is not cloth by colour, closed first as the classic mask is. */
    private fun openByColour(mask: ClassicMatMask, component: ByteArray, cloth: ByteArray, edgePx: Double) {
        for (i in component.indices) {
            // Mat this close to the outer edge is inside the edge's own uncertainty, which planning already keeps off.
            if (component[i].toInt() == 1 && cloth[i].toInt() == 0 && mask.near(component, i, OPEN, edgePx)) {
                cloth[i] = 1
            }
        }
        val closed = cloth.copyOf()
        mask.close(closed, CLOSE_RADIUS_PX)
        for (i in component.indices) {
            if (component[i].toInt() == 1 && closed[i].toInt() == 0) component[i] = 0
        }
    }

    /** [component] holds the final labels; [gaps] is the cloth mask before closing and is overwritten. */
    private fun skippedRegions(
        mask: ClassicMatMask,
        component: ByteArray,
        gaps: ByteArray,
        edgePx: Double,
    ): List<SkippedRegion> {
        for (i in gaps.indices) {
            val asked = component[i] == SMALL || component[i] == DOUBT
            gaps[i] = if (asked || (component[i].toInt() == 1 && gaps[i].toInt() == 0)) 1 else 0
        }
        val regions = ArrayList<SkippedRegion>()
        for (i in gaps.indices) {
            if (gaps[i].toInt() != 1) continue
            val count = mask.flood(gaps, i, 1, 2, diagonal = true)
            val pixels = 0 until count
            if (pixels.any { component[mask.queue[it]] == DOUBT }) {
                regions += mask.skipped(count, SkippedKind.UNCLEAR)
            } else if (pixels.any { component[mask.queue[it]] == SMALL }) {
                regions += mask.skipped(count, SkippedKind.SMALL_HOLE)
            } else if (!pixels.all { mask.near(component, mask.queue[it], OPEN, edgePx) }) {
                // Shallower closing only smooths a reported edge, inside the uncertainty that edge carries.
                regions += mask.skipped(count, SkippedKind.CLOSED_GAP)
            }
        }
        return regions
    }

    internal fun sampleMat(width: Int, height: Int, rgb: IntArray): DoubleArray? {
        val ringSize = rgb.size - (width - 2 * RING_PX) * (height - 2 * RING_PX)
        val samples = Array(3) { DoubleArray(ringSize) }
        val lab = DoubleArray(3)
        fun forRing(sample: (Int) -> Unit) {
            for (y in 0 until height) {
                val row = y * width
                if (y < RING_PX || y >= height - RING_PX) {
                    for (x in 0 until width) sample(rgb[row + x])
                } else {
                    for (x in 0 until RING_PX) sample(rgb[row + x])
                    for (x in width - RING_PX until width) sample(rgb[row + x])
                }
            }
        }
        var i = 0
        forRing { color ->
            ClassicMatColor.lab(color, lab)
            for (c in 0..2) samples[c][i] = lab[c]
            i++
        }
        val mat = DoubleArray(3) { c ->
            samples[c].sort()
            (samples[c][(ringSize - 1) / 2] + samples[c][ringSize / 2]) / 2
        }
        var withinSpread = 0
        forRing { color ->
            ClassicMatColor.lab(color, lab)
            if (ClassicMatColor.distance(lab, mat) <= MAX_MAT_SPREAD) withinSpread++
        }
        return mat.takeIf { withinSpread >= ceil(0.9 * ringSize).toInt() }
    }
}
