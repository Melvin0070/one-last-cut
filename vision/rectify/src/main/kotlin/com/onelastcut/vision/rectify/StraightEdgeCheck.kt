package com.onelastcut.vision.rectify

internal data class EdgeDeviationPx(val maxPx: Double, val rmsPx: Double)

internal enum class StraightEdgeRefusal { TOO_FEW_POINTS, INVALID_POINTS, DEGENERATE_EDGE }

internal sealed interface StraightEdgeResult {
    val offerCalibration: Boolean get() = this is Fail

    data class Pass(val deviationPx: EdgeDeviationPx) : StraightEdgeResult
    data class Fail(val deviationPx: EdgeDeviationPx) : StraightEdgeResult
    data class Refused(val reason: StraightEdgeRefusal) : StraightEdgeResult
}

/** Points from one known-straight physical edge in raw still sensor pixels, before undistortion. */
@Suppress("UNUSED_PARAMETER")
internal fun checkStraightEdge(points: List<StillPixel>): StraightEdgeResult =
    StraightEdgeResult.Refused(StraightEdgeRefusal.DEGENERATE_EDGE)
