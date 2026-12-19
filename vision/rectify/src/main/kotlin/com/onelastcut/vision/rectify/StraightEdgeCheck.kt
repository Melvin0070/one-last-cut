package com.onelastcut.vision.rectify

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

internal data class EdgeDeviationPx(val maxPx: Double, val rmsPx: Double)

internal enum class StraightEdgeRefusal { TOO_FEW_POINTS, INVALID_POINTS, DEGENERATE_EDGE }

internal sealed interface StraightEdgeResult {
    val offerCalibration: Boolean get() = this is Fail

    data class Pass(val deviationPx: EdgeDeviationPx) : StraightEdgeResult
    data class Fail(val deviationPx: EdgeDeviationPx) : StraightEdgeResult
    data class Refused(val reason: StraightEdgeRefusal) : StraightEdgeResult
}

/** Points from one known-straight physical edge in raw still sensor pixels, before undistortion. */
internal fun checkStraightEdge(points: List<StillPixel>): StraightEdgeResult {
    fun refuse(reason: StraightEdgeRefusal) = StraightEdgeResult.Refused(reason)
    if (points.size < 3) return refuse(StraightEdgeRefusal.TOO_FEW_POINTS)
    if (points.any { !it.x.isFinite() || !it.y.isFinite() }) return refuse(StraightEdgeRefusal.INVALID_POINTS)
    val count = points.size.toDouble()
    val meanX = points.sumOf { it.x / count }
    val meanY = points.sumOf { it.y / count }
    val centred = points.map { StillPixel(it.x - meanX, it.y - meanY) }
    val xx = centred.sumOf { it.x * it.x / count }
    val yy = centred.sumOf { it.y * it.y / count }
    val xy = centred.sumOf { it.x * it.y / count }
    val spread = xx + yy
    val gap = hypot(xx - yy, 2 * xy)
    if (!spread.isFinite() || !gap.isFinite()) return refuse(StraightEdgeRefusal.INVALID_POINTS)
    if (gap <= 1e-12 * spread) return refuse(StraightEdgeRefusal.DEGENERATE_EDGE)

    // Orthogonal least squares treats both image axes equally, including vertical rules.
    val angle = 0.5 * atan2(2 * xy, xx - yy)
    val nx = -sin(angle)
    val ny = cos(angle)
    val residuals = centred.map { abs(nx * it.x + ny * it.y) }
    val deviation = EdgeDeviationPx(residuals.max(), sqrt(residuals.sumOf { it * it / count }))
    if (!deviation.maxPx.isFinite() || !deviation.rmsPx.isFinite()) {
        return refuse(StraightEdgeRefusal.INVALID_POINTS)
    }
    return if (deviation.maxPx <= 1.0) StraightEdgeResult.Pass(deviation) else StraightEdgeResult.Fail(deviation)
}
