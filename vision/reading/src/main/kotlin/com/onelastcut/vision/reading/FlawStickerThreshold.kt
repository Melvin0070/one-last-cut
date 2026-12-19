package com.onelastcut.vision.reading

import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import kotlin.math.ulp
import kotlin.time.TimeSource

/** Inclusive bounds selected by the caller. A decreasing hue interval wraps through zero. */
data class FlawStickerHsvSettings(
    val hueStart: Double,
    val hueEnd: Double,
    val minSaturation: Double,
    val maxSaturation: Double,
    val minValue: Double,
    val maxValue: Double,
    val minAreaMm2: Double,
    val maxAreaMm2: Double,
) {
    init {
        require(hueStart >= 0.0 && hueStart < 360.0 && hueEnd >= 0.0 && hueEnd < 360.0)
        require(minSaturation in 0.0..maxSaturation && maxSaturation in 0.0..1.0)
        require(minValue in 0.0..maxValue && maxValue in 0.0..1.0)
        require(minAreaMm2 > 0.0 && minAreaMm2 <= maxAreaMm2 && maxAreaMm2.isFinite())
    }

    internal fun matches(rgb: Int): Boolean {
        val r = (rgb ushr 16) and 0xff
        val g = (rgb ushr 8) and 0xff
        val b = rgb and 0xff
        val peak = maxOf(r, g, b)
        val delta = peak - minOf(r, g, b)
        // An achromatic pixel has no hue, even if the caller allows zero saturation.
        if (delta == 0) return false
        val value = peak / 255.0
        val saturation = delta.toDouble() / peak
        if (value !in minValue..maxValue || saturation !in minSaturation..maxSaturation) return false
        val turn = when (peak) {
            r -> (g - b).toDouble() / delta
            g -> (b - r).toDouble() / delta + 2.0
            else -> (r - g).toDouble() / delta + 4.0
        }
        val hue = if (turn < 0.0) turn * 60.0 + 360.0 else turn * 60.0
        return if (hueStart <= hueEnd) hue in hueStart..hueEnd else hue >= hueStart || hue <= hueEnd
    }
}

/**
 * Borrowed, row-major packed RGB (0xRRGGBB, high byte ignored) from the 0.5 mm/px metric raster.
 * [left] and [top] are the outer corner in table mm, not the first pixel centre. Rows go toward smaller table Y.
 * The optional mask excludes non-cloth pixels. The caller must not mutate either buffer during detection.
 * The detector accepts up to 4096 pixels per axis and 8,388,608 pixels total.
 */
class FlawStickerRoi(
    val width: Int,
    val height: Int,
    internal val rgb: IntArray,
    val left: Mm,
    val top: Mm,
    internal val clothMask: BooleanArray? = null,
) {
    init {
        require(width in 1..MAX_ROI_AXIS && height in 1..MAX_ROI_AXIS) { "ROI axis outside 1..$MAX_ROI_AXIS" }
        val pixelCount = width * height
        require(pixelCount <= MAX_ROI_PIXELS) { "ROI pixel count above $MAX_ROI_PIXELS" }
        require(pixelCount == rgb.size)
        require(clothMask == null || clothMask.size == rgb.size)
        require(axisHasResolution(left.value, width * MM_PER_PIXEL)) { "ROI x cannot resolve half-mm pixels" }
        require(axisHasResolution(top.value, -height * MM_PER_PIXEL)) { "ROI y cannot resolve half-mm pixels" }
    }
}

/** Table-frame bounds for review. A proposal is never a trusted flaw, even if it matches a repeat on the cloth. */
data class FlawStickerProposal(val min: PointMm, val max: PointMm, val openedAreaMm2: Double)

data class FlawStickerThresholdResult(val proposals: List<FlawStickerProposal>) {
    val method: String get() = THRESHOLD_METHOD
}

/** Detector-local provenance. The caller supplies the sink; this is not a model inference event. */
data class FlawStickerThresholdLog(
    val settings: FlawStickerHsvSettings,
    val proposalCount: Int,
    val elapsedMs: Long,
) {
    val method: String get() = THRESHOLD_METHOD
}

class FlawStickerThreshold(private val record: (FlawStickerThresholdLog) -> Unit) {
    fun propose(roi: FlawStickerRoi, settings: FlawStickerHsvSettings): FlawStickerThresholdResult {
        val start = TimeSource.Monotonic.markNow()
        val thresholded = BooleanArray(roi.rgb.size) { i ->
            roi.clothMask?.get(i) != false && settings.matches(roi.rgb[i])
        }
        val opened = open(thresholded, roi.width, roi.height)
        val proposals = components(opened, roi, settings)
        record(FlawStickerThresholdLog(settings, proposals.size, start.elapsedNow().inWholeMilliseconds))
        return FlawStickerThresholdResult(proposals)
    }

    private fun open(mask: BooleanArray, width: Int, height: Int): BooleanArray {
        val opened = BooleanArray(mask.size)
        // Dilate each surviving erosion centre directly. The 3x3 cross removes specks and narrow threads.
        for (y in 1 until height - 1) {
            for (x in 1 until width - 1) {
                val i = y * width + x
                if (mask[i] && mask[i - 1] && mask[i + 1] && mask[i - width] && mask[i + width]) {
                    opened[i] = true
                    opened[i - 1] = true
                    opened[i + 1] = true
                    opened[i - width] = true
                    opened[i + width] = true
                }
            }
        }
        return opened
    }

    private fun components(
        mask: BooleanArray,
        roi: FlawStickerRoi,
        settings: FlawStickerHsvSettings,
    ): List<FlawStickerProposal> {
        val proposals = mutableListOf<FlawStickerProposal>()
        val width = roi.width
        // Reuse a growing worklist rather than allocating a raster-sized index array for sparse stickers.
        var queue = IntArray(minOf(mask.size, 256))
        for (seed in mask.indices) {
            if (!mask[seed]) continue
            var head = 0
            var size = 0
            var minX = seed % width
            var maxX = minX
            var minY = seed / width
            var maxY = minY
            fun enqueue(i: Int) {
                if (!mask[i]) return
                if (size == queue.size) queue = queue.copyOf(minOf(mask.size.toLong(), queue.size * 2L).toInt())
                mask[i] = false
                queue[size++] = i
            }
            enqueue(seed)
            while (head < size) {
                val i = queue[head++]
                val x = i % width
                val y = i / width
                minX = minOf(minX, x)
                maxX = maxOf(maxX, x)
                minY = minOf(minY, y)
                maxY = maxOf(maxY, y)
                if (x > 0) enqueue(i - 1)
                if (x < width - 1) enqueue(i + 1)
                if (y > 0) enqueue(i - width)
                if (y < roi.height - 1) enqueue(i + width)
            }
            val area = size * MM_PER_PIXEL * MM_PER_PIXEL
            if (area in settings.minAreaMm2..settings.maxAreaMm2) {
                proposals += FlawStickerProposal(
                    roi.tablePoint(minX, maxY + 1),
                    roi.tablePoint(maxX + 1, minY),
                    area,
                )
            }
        }
        return proposals.toList()
    }
}

private fun FlawStickerRoi.tablePoint(x: Int, y: Int): PointMm =
    PointMm(Mm(left.value + x * MM_PER_PIXEL), Mm(top.value - y * MM_PER_PIXEL))

private fun axisHasResolution(origin: Double, span: Double): Boolean {
    val end = origin + span
    // Check both extreme magnitudes. Two representable intervals per pixel prevent adjacent boundaries collapsing
    // even when a fractional crop origin rounds at the far edge.
    return origin.isFinite() && end.isFinite() && maxOf(origin.ulp, end.ulp) <= MM_PER_PIXEL / 2
}

// Includes the documented ~2940 x 2740 raster without permitting a 4096-square worklist.
private const val MAX_ROI_AXIS = 4096
private const val MAX_ROI_PIXELS = 8_388_608
private const val MM_PER_PIXEL = 0.5
private const val THRESHOLD_METHOD = "threshold"
