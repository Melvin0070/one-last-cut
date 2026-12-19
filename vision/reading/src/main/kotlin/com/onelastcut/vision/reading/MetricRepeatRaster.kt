package com.onelastcut.vision.reading

import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm

/**
 * Borrowed 0.5 mm/px rectified raster and usable-region mask, stable for one estimate.
 * The top-left is the outer cell corner in table mm, not the first pixel centre. Columns advance
 * along table +x and rows along table -y. This is not a rectification or a shape confirmation.
 *
 * The adapter supplies 8-bit Lab L and marks a cell usable only if its entire footprint is inside
 * the usable outline, excluding holes, flaws and confirmed border bands. A missing L is null.
 * Callbacks must be constant-time, in-memory reads, not decoding or per-pixel polygon queries.
 */
interface MetricRepeatRaster {
    val widthPx: Int
    val heightPx: Int
    val pitch: Mm
    val topLeftTable: PointMm
    fun isUsable(x: Int, y: Int): Boolean
    fun lightness(x: Int, y: Int): Int?
}

internal const val SOURCE_MM_PER_PX = 0.5
internal const val MIN_WINDOW_PX = 500
internal const val MAX_WINDOW_PX = 1200
private const val MAX_MASK_PIXELS = 16_000_000L

internal data class RepeatWindow(val x: Int, val y: Int, val sidePx: Int) {
    fun bounds(origin: PointMm): RepeatArea = RepeatArea(
        left = Mm(origin.x.value + x * SOURCE_MM_PER_PX),
        top = Mm(origin.y.value - y * SOURCE_MM_PER_PX),
        side = Mm(sidePx * SOURCE_MM_PER_PX),
    )
}

internal fun MetricRepeatRaster.inputRefusal(): RepeatRefusal? = when {
    widthPx <= 0 || heightPx <= 0 || !axisResolvesCells(topLeftTable.x.value, widthPx) ||
        !axisResolvesCells(topLeftTable.y.value, -heightPx) -> RepeatRefusal.INVALID_RASTER
    pitch.value != SOURCE_MM_PER_PX -> RepeatRefusal.UNSUPPORTED_PITCH
    widthPx.toLong() * heightPx > MAX_MASK_PIXELS -> RepeatRefusal.RASTER_LIMIT
    else -> null
}

private fun axisResolvesCells(origin: Double, signedCells: Int): Boolean {
    val end = origin + signedCells * SOURCE_MM_PER_PX
    // Half-mm spacing alone can still round adjacent cell boundaries onto the same double.
    // Check both ends because moving away from zero can cross into a coarser binade.
    return maxOf(Math.ulp(origin), Math.ulp(end)) <= SOURCE_MM_PER_PX / 2
}

internal fun PointMm.isFinite() = x.value.isFinite() && y.value.isFinite()

/** Largest fully usable square in one mask pass and one DP row. Ties use first row-major location. */
internal fun MetricRepeatRaster.largestWindow(): RepeatWindow? {
    if (minOf(widthPx, heightPx) < MIN_WINDOW_PX) return null
    val bestPossible = minOf(MAX_WINDOW_PX, widthPx, heightPx) and -2
    val run = IntArray(widthPx + 1)
    var best = RepeatWindow(0, 0, 0)
    for (y in 0 until heightPx) {
        var diagonal = 0
        for (x in 0 until widthPx) {
            val above = run[x + 1]
            val side = if (isUsable(x, y)) minOf(diagonal, above, run[x]) + 1 else 0
            run[x + 1] = side
            diagonal = above
            // Exact 2×2 area samples give a 1 mm pitch without stretching odd crops.
            val even = side and -2
            if (even > best.sidePx) {
                best = RepeatWindow(x + 1 - even, y + 1 - even, even)
                if (even == bestPossible) return best
            }
        }
    }
    return best.takeIf { it.sidePx >= MIN_WINDOW_PX }
}

internal data class RepeatSamples(val luma: DoubleArray, val side: Int, val subpixelRms: Double)

internal fun MetricRepeatRaster.sample(window: RepeatWindow): RepeatSamples? {
    val n = window.sidePx / 2
    val luma = DoubleArray(n * n)
    var energy = 0.0
    var i = 0
    for (y in window.y until window.y + window.sidePx step 2) {
        for (x in window.x until window.x + window.sidePx step 2) {
            val a = lightness(x, y)?.takeIf { it in 0..255 } ?: return null
            val b = lightness(x + 1, y)?.takeIf { it in 0..255 } ?: return null
            val c = lightness(x, y + 1)?.takeIf { it in 0..255 } ?: return null
            val d = lightness(x + 1, y + 1)?.takeIf { it in 0..255 } ?: return null
            val mean = (a + b + c + d) * 0.25
            luma[i++] = mean
            energy += (a * a + b * b + c * c + d * d) * 0.25 - mean * mean
        }
    }
    return RepeatSamples(luma, n, kotlin.math.sqrt(energy / luma.size))
}
