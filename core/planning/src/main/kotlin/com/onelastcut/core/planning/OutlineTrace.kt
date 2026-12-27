package com.onelastcut.core.planning

import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Um
import kotlin.math.hypot

/**
 * A traced outline with fewer points: a pixel outline has thousands, and the exact checks cost by the point. Every
 * dropped point lies within [tolerance] of the side that replaces it, and [tolerance] is added to that side's
 * [uncertainty], so what is said about the real edge stays true. Null when no ring is left.
 */
fun simplifiedRing(traced: PolygonUm, uncertainty: Um, tolerance: Um): MeasuredRing? {
    require(uncertainty.value >= 0 && tolerance.value >= 0) { "Expected non-negative distances" }
    val points = traced.vertices
    if (points.size < 3) return null
    val far = points.indices.maxBy { points[0].distanceTo(points[it]) }
    val kept = sortedSetOf(0, far)
    val open = ArrayDeque(listOf(0 to far, far to points.size))
    while (open.isNotEmpty()) {
        val (start, end) = open.removeLast()
        if (end - start < 2) continue
        val from = points[start]
        val to = points[end % points.size]
        val worst = (start + 1 until end).maxBy { points[it].distanceTo(from, to) }
        // One micrometre in hand for the floating-point distance.
        if (points[worst].distanceTo(from, to) <= tolerance.value - 1) continue
        kept += worst
        open += start to worst
        open += worst to end
    }
    if (kept.size < 3) return null
    return MeasuredRing(PolygonUm(kept.map { points[it] }), List(kept.size) { Um(uncertainty.value + tolerance.value) })
}

private fun PointUm.distanceTo(other: PointUm) =
    hypot((x.value - other.x.value).toDouble(), (y.value - other.y.value).toDouble())

private fun PointUm.distanceTo(from: PointUm, to: PointUm): Double {
    val dx = (to.x.value - from.x.value).toDouble()
    val dy = (to.y.value - from.y.value).toDouble()
    val length = dx * dx + dy * dy
    if (length == 0.0) return distanceTo(from)
    val vx = (x.value - from.x.value).toDouble()
    val vy = (y.value - from.y.value).toDouble()
    val t = ((vx * dx + vy * dy) / length).coerceIn(0.0, 1.0)
    return hypot(vx - t * dx, vy - t * dy)
}
