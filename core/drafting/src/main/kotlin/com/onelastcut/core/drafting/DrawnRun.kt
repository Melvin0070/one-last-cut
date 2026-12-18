package com.onelastcut.core.drafting

import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Um
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToLong

internal data class DrawnRun(val solver: List<PointUm>, val nominalInterior: List<PointUm>)

internal fun drawnConcave(start: PointUm, control: PointUm, end: PointUm): DrawnRun? {
    val dx = end.x.value - start.x.value
    val dy = end.y.value - start.y.value
    val cross = dx * (control.y.value - start.y.value) - dy * (control.x.value - start.x.value)
    // Monotonicity lets rounding preserve the material side of each inward scoop.
    if (cross <= 0 || control.x.value !in between(start.x, end.x) || control.y.value !in between(start.y, end.y)) {
        return null
    }
    val interior = (flatten(start, control, end) ?: return null).drop(1).dropLast(1)
    return DrawnRun(listOf(start) + interior.map { it.outward(dy > 0, dx < 0) }, interior.map { it.nearest() })
}

/** The v1 cap supports a symmetric single peak and the orthogonal corner construction. */
internal fun drawnCap(start: PointUm, peak: PointUm, end: PointUm): DrawnRun? {
    if (abs(2 * peak.x.value - start.x.value - end.x.value) > 1) return null
    // A horizontal tangent at the peak fixes control Y but not control X. This convention
    // puts the controls over the underarms (vertical endpoint tangents), not at a fitted location.
    val left = flatten(start, PointUm(start.x, peak.y), peak, verticalBound = true) ?: return null
    val right = flatten(peak, PointUm(end.x, peak.y), end, verticalBound = true) ?: return null
    // A common vertical shift, with a short vertical closure at either end, keeps both
    // original underarm corners fixed. Tapering the shift to zero at the corners can clip the cap.
    // The equal-X chord error is smaller than the shift, and rounding X away from the peak
    // and Y upwards can only extend the conservative region on each monotone half.
    val cap = left.map { it.capVertex(roundXUp = false) } + right.drop(1).map { it.capVertex(roundXUp = true) }
    val nominal = (left.drop(1) + right.drop(1).dropLast(1)).map { it.nearest() }
    return DrawnRun(listOf(start) + cap, nominal)
}

private fun between(a: Um, b: Um) = minOf(a.value, b.value)..maxOf(a.value, b.value)

// Double precision holds sub-micrometre de Casteljau intermediates, not stored seam geometry.
private data class Sample(val x: Double, val y: Double) {
    fun mid(other: Sample) = Sample((x + other.x) / 2, (y + other.y) / 2)

    fun nearest() = PointUm(Um(x.roundToLong()), Um(y.roundToLong()))

    fun outward(roundXUp: Boolean, roundYUp: Boolean) = PointUm(x.quantize(roundXUp), y.quantize(roundYUp))

    fun capVertex(roundXUp: Boolean) = Sample(x, y - CAP_SHIFT_UM).outward(roundXUp, roundYUp = false)
}

private fun Double.quantize(up: Boolean) = Um((if (up) ceil(this) else floor(this)).toLong())

private fun PointUm.sample() = Sample(x.value.toDouble(), y.value.toDouble())

private fun flatten(
    start: PointUm,
    control: PointUm,
    end: PointUm,
    verticalBound: Boolean = false,
): List<Sample>? {
    val result = mutableListOf(start.sample())
    fun split(a: Sample, b: Sample, c: Sample, depth: Int): Boolean {
        val chordMid = a.mid(c)
        val ab = a.mid(b)
        val bc = b.mid(c)
        val curveMid = ab.mid(bc)
        // For a quadratic, the maximum same-parameter deviation is exactly the midpoint
        // deviation. The vertical bound also controls deviation at equal X on the monotone cap.
        val dx = curveMid.x - chordMid.x
        val dy = curveMid.y - chordMid.y
        val vertical = if (verticalBound) abs(dy - dx * (c.y - a.y) / (c.x - a.x)) else 0.0
        if (hypot(dx, dy) <= FLATTEN_LIMIT_UM && vertical <= FLATTEN_LIMIT_UM) {
            result += c
            return true
        }
        if (depth == MAX_SUBDIVISION_DEPTH) return false
        return split(a, ab, curveMid, depth + 1) && split(curveMid, bc, c, depth + 1)
    }
    return result.takeIf { split(it.first(), control.sample(), end.sample(), 0) }
}

private const val CAP_SHIFT_UM = 500

// Leave room for outward rounding of each coordinate to a whole micrometre.
private const val FLATTEN_LIMIT_UM = 498.0
private const val MAX_SUBDIVISION_DEPTH = 12
