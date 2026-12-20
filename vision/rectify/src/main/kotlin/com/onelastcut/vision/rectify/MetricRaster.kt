package com.onelastcut.vision.rectify

import com.onelastcut.core.model.Homography
import com.onelastcut.core.model.Mm
import java.math.BigDecimal
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

internal data class MetricRasterWorldPoint(val x: Mm, val y: Mm)
internal data class MetricRasterPoint(val u: Double, val v: Double)
internal data class MetricRasterBounds(val xMin: Mm, val yMin: Mm, val xMax: Mm, val yMax: Mm)

/** Table origin is the upper-left raster edge. Raster pixel centres are at half-integers. */
internal class MetricRasterFrame(
    val origin: MetricRasterWorldPoint,
    val width: Int,
    val height: Int,
) {
    val mmPerPx: Mm get() = Mm(MM_PER_PX)

    fun toWorld(point: MetricRasterPoint) = MetricRasterWorldPoint(Mm(worldX(point.u)), Mm(worldY(point.v)))

    fun toRaster(point: MetricRasterWorldPoint) = MetricRasterPoint(
        (point.x.value - origin.x.value) / MM_PER_PX,
        (origin.y.value - point.y.value) / MM_PER_PX,
    )

    internal fun worldX(u: Double) = origin.x.value + u * MM_PER_PX
    internal fun worldY(v: Double) = origin.y.value - v * MM_PER_PX
}

internal sealed interface MetricRasterResult {
    /** Owns a new packed RGBA buffer. Success is numerical only, not measurement acceptance. */
    class Success(val frame: MetricRasterFrame, val rgba: ByteArray) : MetricRasterResult
    data class Refused(val reason: MetricRasterRefusal) : MetricRasterResult
}

internal enum class MetricRasterRefusal {
    INVALID_SOURCE,
    INVALID_BOUNDS,
    RASTER_LIMIT,
    INVALID_TRANSFORM,
    PROJECTIVE_HORIZON,
    NONFINITE_SAMPLE,
    OUTSIDE_SOURCE,
    CANCELLED,
}

private const val MM_PER_PX = 0.5
private const val RGBA_CHANNELS = 4
private const val MAX_AXIS = 8192
private const val MAX_SOURCE_PIXELS = 16_777_216L
private const val MAX_RASTER_PIXELS = 12_582_912L

/** Same optical-domain and acceptance preconditions as the table-to-image overload; not an audit gate. */
internal fun warpMetricRaster(
    source: ByteArray,
    sourceWidth: Int,
    sourceHeight: Int,
    bounds: MetricRasterBounds,
    imageToTable: Homography,
    isCancelled: () -> Boolean = { false },
): MetricRasterResult {
    val matrix = imageToTable.rowMajor.toDoubleArray()
    if (matrix.size != 9) return MetricRasterResult.Refused(MetricRasterRefusal.INVALID_TRANSFORM)
    val normalized = normalize(matrix) ?: return MetricRasterResult.Refused(MetricRasterRefusal.INVALID_TRANSFORM)
    // Homogeneous scale cancels, so the adjugate is the inverse without a determinant division.
    return warpMetricRaster(source, sourceWidth, sourceHeight, bounds, adjugate(normalized), isCancelled)
}

/**
 * Section 6.4–6.5 inverse warp, after the caller has accepted the still. [tableToImage] is
 * row-major and maps table mm to source pixel centres (first centre at 0,0). Pass the image
 * in the same orientation and optical domain as those coordinates. In particular, fitting
 * undistorted points alone does not put the original pixel buffer in that domain.
 *
 * The realized rectangle keeps (xMin,yMax) fixed and rounds dimensions up to whole pixels.
 * The entire realized footprint must fit inside the source pixel edges, and sample centres
 * must fit inside the source centre rectangle. Either violation refuses without padding.
 * The caller must keep the input buffer unchanged until return. Channels are interpolated
 * independently as unsigned bytes in their supplied representation, with no alpha conversion.
 */
internal fun warpMetricRaster(
    source: ByteArray,
    sourceWidth: Int,
    sourceHeight: Int,
    bounds: MetricRasterBounds,
    tableToImage: DoubleArray,
    isCancelled: () -> Boolean = { false },
): MetricRasterResult {
    fun refuse(reason: MetricRasterRefusal) = MetricRasterResult.Refused(reason)

    val sourcePixels = sourceWidth.toLong() * sourceHeight
    if (sourceWidth !in 1..MAX_AXIS || sourceHeight !in 1..MAX_AXIS || sourcePixels > MAX_SOURCE_PIXELS ||
        source.size.toLong() != sourcePixels * RGBA_CHANNELS
    ) {
        return refuse(MetricRasterRefusal.INVALID_SOURCE)
    }

    val xMin = bounds.xMin.value
    val yMax = bounds.yMax.value
    val spanX = bounds.xMax.value - xMin
    val spanY = yMax - bounds.yMin.value
    if (!spanX.isFinite() || !spanY.isFinite() || spanX <= 0 || spanY <= 0) {
        return refuse(MetricRasterRefusal.INVALID_BOUNDS)
    }
    val columns = ceil(spanX / MM_PER_PX)
    val rows = ceil(spanY / MM_PER_PX)
    if (columns > MAX_AXIS || rows > MAX_AXIS || columns * rows > MAX_RASTER_PIXELS.toDouble()) {
        return refuse(MetricRasterRefusal.RASTER_LIMIT)
    }
    val frame = MetricRasterFrame(MetricRasterWorldPoint(bounds.xMin, bounds.yMax), columns.toInt(), rows.toInt())
    val (right, bottom) = frame.toWorld(MetricRasterPoint(columns, rows))
    // At extreme offsets, binary64 could collapse the metric grid or round away its half-pixel offsets.
    if (listOf(xMin, yMax, right.value, bottom.value).any { Math.ulp(it) > MM_PER_PX / 2 }) {
        return refuse(MetricRasterRefusal.INVALID_BOUNDS)
    }

    if (tableToImage.size != 9) return refuse(MetricRasterRefusal.INVALID_TRANSFORM)
    val matrix = tableToImage.copyOf()
    val h = normalize(matrix) ?: return refuse(MetricRasterRefusal.INVALID_TRANSFORM)
    if (!supportsRectangle(h, xMin, yMax, right.value, bottom.value)) {
        return refuse(MetricRasterRefusal.PROJECTIVE_HORIZON)
    }
    val footprintError = checkFootprint(matrix, frame, sourceWidth, sourceHeight)
    if (footprintError != null) return refuse(footprintError)
    if (isCancelled()) return refuse(MetricRasterRefusal.CANCELLED)

    val output = ByteArray(frame.width * frame.height * RGBA_CHANNELS)
    var offset = 0
    for (row in 0 until frame.height) {
        if (isCancelled()) return refuse(MetricRasterRefusal.CANCELLED)
        val y = frame.worldY(row + 0.5)
        val xBias = h[1] * y + h[2]
        val yBias = h[4] * y + h[5]
        val wBias = h[7] * y + h[8]
        for (column in 0 until frame.width) {
            val x = frame.worldX(column + 0.5)
            val w = h[6] * x + wBias
            if (!w.isFinite() || w == 0.0) return refuse(MetricRasterRefusal.PROJECTIVE_HORIZON)
            val sx = (h[0] * x + xBias) / w
            val sy = (h[3] * x + yBias) / w
            if (!sx.isFinite() || !sy.isFinite()) return refuse(MetricRasterRefusal.NONFINITE_SAMPLE)
            if (sx < 0 || sy < 0 || sx > sourceWidth - 1 || sy > sourceHeight - 1) {
                return refuse(MetricRasterRefusal.OUTSIDE_SOURCE)
            }
            interpolate(source, sourceWidth, sourceHeight, sx, sy, output, offset)
            offset += RGBA_CHANNELS
        }
    }
    if (isCancelled()) return refuse(MetricRasterRefusal.CANCELLED)
    return MetricRasterResult.Success(frame, output)
}

private fun normalize(matrix: DoubleArray): DoubleArray? {
    if (matrix.any { !it.isFinite() }) return null
    val scale = matrix.maxOf(::abs)
    if (scale == 0.0) return null
    // Power-of-two scaling does not perturb exact source boundary coordinates by rounding each coefficient.
    val h = DoubleArray(9) { Math.scalb(matrix[it], -Math.getExponent(scale)) }
    if (h.indices.any { h[it] == 0.0 && matrix[it] != 0.0 }) return null
    val positive = doubleArrayOf(h[0] * h[4] * h[8], h[1] * h[5] * h[6], h[2] * h[3] * h[7])
    val negative = doubleArrayOf(h[2] * h[4] * h[6], h[1] * h[3] * h[8], h[0] * h[5] * h[7])
    val determinant = positive.sum() - negative.sum()
    val terms = positive.sumOf(::abs) + negative.sumOf(::abs)
    return h.takeIf { abs(determinant) > 8 * Math.ulp(terms) }
}

private fun supportsRectangle(h: DoubleArray, left: Double, top: Double, right: Double, bottom: Double): Boolean {
    // An affine denominator has its extrema at corners. Use the magnitude of the terms, not just
    // the rounded sum, to conservatively exclude a near-zero sign from cancellation.
    var sign = 0
    for (x in doubleArrayOf(left, right)) {
        for (y in doubleArrayOf(top, bottom)) {
            val a = h[6] * x
            val b = h[7] * y
            val w = a + (b + h[8])
            val guard = 8 * Math.ulp(abs(a) + abs(b) + abs(h[8]))
            val cornerSign = when {
                w > guard -> 1
                w < -guard -> -1
                else -> return false
            }
            if (sign != 0 && sign != cornerSign) return false
            sign = cornerSign
        }
    }
    return true
}

private fun checkFootprint(
    matrix: DoubleArray,
    frame: MetricRasterFrame,
    width: Int,
    height: Int,
): MetricRasterRefusal? {
    // With the horizon excluded, each transformed coordinate is bounded by its values at
    // the corners. Exact comparisons avoid rounding an out-of-frame corner onto a sensor edge.
    val h = matrix.map { BigDecimal(it) }
    val half = BigDecimal.valueOf(0.5)
    val left = BigDecimal(frame.origin.x.value)
    val top = BigDecimal(frame.origin.y.value)
    val right = left + half * BigDecimal.valueOf(frame.width.toLong())
    val bottom = top - half * BigDecimal.valueOf(frame.height.toLong())
    val maxX = BigDecimal.valueOf(width - 0.5)
    val maxY = BigDecimal.valueOf(height - 0.5)
    var sign = 0
    for (x in listOf(left, right)) {
        for (y in listOf(top, bottom)) {
            val w = h[6] * x + h[7] * y + h[8]
            if (w.signum() == 0 || (sign != 0 && w.signum() != sign)) {
                return MetricRasterRefusal.PROJECTIVE_HORIZON
            }
            sign = w.signum()
            val sx = (h[0] * x + h[1] * y + h[2]) * BigDecimal.valueOf(sign.toLong())
            val sy = (h[3] * x + h[4] * y + h[5]) * BigDecimal.valueOf(sign.toLong())
            val magnitude = w.abs()
            val min = -half * magnitude
            if (sx < min || sx > maxX * magnitude || sy < min || sy > maxY * magnitude) {
                return MetricRasterRefusal.OUTSIDE_SOURCE
            }
        }
    }
    return null
}

private fun interpolate(
    source: ByteArray,
    width: Int,
    height: Int,
    x: Double,
    y: Double,
    output: ByteArray,
    offset: Int,
) {
    val left = x.toInt()
    val top = y.toInt()
    val right = minOf(left + 1, width - 1)
    val bottom = minOf(top + 1, height - 1)
    val xWeight = x - left
    val yWeight = y - top
    val tl = (top * width + left) * RGBA_CHANNELS
    val tr = (top * width + right) * RGBA_CHANNELS
    val bl = (bottom * width + left) * RGBA_CHANNELS
    val br = (bottom * width + right) * RGBA_CHANNELS
    for (channel in 0 until RGBA_CHANNELS) {
        val upper = lerp(source[tl + channel].toInt() and 255, source[tr + channel].toInt() and 255, xWeight)
        val lower = lerp(source[bl + channel].toInt() and 255, source[br + channel].toInt() and 255, xWeight)
        output[offset + channel] = (upper + (lower - upper) * yWeight).roundToInt().toByte()
    }
}

private fun lerp(a: Int, b: Int, weight: Double) = a + (b - a) * weight
