package com.onelastcut.core.solver

import com.onelastcut.core.geometry.TransformResult
import com.onelastcut.core.geometry.TransformUm
import com.onelastcut.core.model.BorderEdge
import com.onelastcut.core.model.LineUm
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import java.math.BigInteger
import kotlin.math.abs

internal fun PolygonUm.segments(): List<LineUm> = vertices.mapIndexed { i, point ->
    LineUm(point, vertices[(i + 1) % vertices.size])
}

private fun Long.big() = BigInteger.valueOf(this)
private fun Long.squared() = this * this
private val LineUm.dx get() = to.x.value - from.x.value
private val LineUm.dy get() = to.y.value - from.y.value
private val LineUm.lengthSquared get() = dx.squared() + dy.squared()
private fun LineUm.cross(p: PointUm) = dx * (p.y.value - from.y.value) - dy * (p.x.value - from.x.value)
private fun LineUm.project(p: PointUm) = dx * (p.x.value - from.x.value) + dy * (p.y.value - from.y.value)
private fun LineUm.contains(p: PointUm) = cross(p) == 0L && project(p) in 0..lengthSquared

private fun LineUm.pointClears(p: PointUm, distanceSquared: Long): Boolean {
    val projection = project(p)
    return when {
        projection <= 0 -> (p.x.value - from.x.value).squared() + (p.y.value - from.y.value).squared() >=
            distanceSquared
        projection >= lengthSquared ->
            (p.x.value - to.x.value).squared() + (p.y.value - to.y.value).squared() >= distanceSquared
        else -> cross(p).big().pow(2) >= distanceSquared.big() * lengthSquared.big()
    }
}

// Raw containment excludes proper crossings first; an endpoint then attains the minimum distance.
internal fun LineUm.clears(other: LineUm, distance: Long): Boolean {
    val squared = distance.squared()
    return pointClears(other.from, squared) && pointClears(other.to, squared) &&
        other.pointClears(from, squared) && other.pointClears(to, squared)
}

internal fun LineUm.isBounded() = from != to && listOf(from, to).all {
    it.x.value in -COORDINATE_CAP..COORDINATE_CAP && it.y.value in -COORDINATE_CAP..COORDINATE_CAP
}

internal fun LineUm.liesOn(ring: PolygonUm): Boolean {
    val parts = ring.segments().filter { cross(it.from) == 0L && cross(it.to) == 0L }
        .map { minOf(project(it.from), project(it.to))..maxOf(project(it.from), project(it.to)) }
        .sortedBy { it.first }
    var covered = 0L
    for (part in parts) {
        if (part.first > covered) break
        covered = maxOf(covered, part.last)
    }
    return covered >= lengthSquared
}

/**
 * A hem follows one side of the cloth at a stated depth, on the border. [tolerance] is how far that side may really lie
 * from where it was read. It widens the accepted depth by that much each way and, so the hem cannot leave the border
 * because of it, is also kept clear of every band edge. Zero is the exact rule.
 */
internal class BorderBandGeometry(
    cloth: PolygonUm,
    band: PolygonUm,
    explicit: LineUm?,
    private val tolerance: Long = 0,
) {
    private val edges = band.segments()
    private val side = resolveSide(cloth.segments(), explicit)
    private val orientation = cloth.segments().fold(BigInteger.ZERO) { area, edge ->
        area + edge.from.x.value.big() * edge.to.y.value.big() - edge.from.y.value.big() * edge.to.x.value.big()
    }.signum()

    init {
        requireSolver(
            band.vertices.all { vertex ->
                val inward = side.cross(vertex) * orientation
                val along = side.project(vertex)
                val past = maxOf(-along, along - side.lengthSquared, 0)
                (inward >= 0 || side.withinReach(-inward)) && side.withinReach(past)
            },
            "Border reference segment does not span the band",
        )
    }

    private fun resolveSide(boundaries: List<LineUm>, explicit: LineUm?): LineUm {
        fun sharesBoundary(boundary: LineUm) = edges.any { edge ->
            val start = maxOf(0L, minOf(boundary.project(edge.from), boundary.project(edge.to)))
            val end = minOf(boundary.lengthSquared, maxOf(boundary.project(edge.from), boundary.project(edge.to)))
            // An overlap no longer than the tolerance is what a perpendicular band edge at a corner leaves.
            start < end && listOf(edge.from, edge.to).all { boundary.withinReach(abs(boundary.cross(it))) } &&
                !(tolerance > 0 && boundary.withinReach(end - start))
        }
        if (explicit == null) {
            return boundaries.singleOrNull(::sharesBoundary)
                ?: throw Refusal("Border reference segment is missing or ambiguous")
        }
        requireSolver(explicit.isBounded(), "Invalid explicit border reference segment")
        val reversed = LineUm(explicit.to, explicit.from)
        // The ring's direction, not the caller's endpoint order, determines inward.
        val selected = boundaries.singleOrNull { it == explicit || it == reversed }
            ?: throw Refusal("Explicit border reference must match one exact outer-ring segment")
        requireSolver(
            sharesBoundary(selected),
            "Explicit border reference does not share a positive-length boundary with the band",
        )
        return selected
    }

    fun matches(rule: BorderEdge, transform: TransformUm): Boolean {
        val hem = (transform.apply(rule.edge) as TransformResult.Success).value
        val nearest = side.scaledSquare(maxOf(0, rule.depth.value - tolerance))
        val farthest = side.scaledSquare(rule.depth.value + tolerance)
        // Depth is linear along the hem, so both ends in range puts all of it in range.
        return listOf(hem.from, hem.to).all { point ->
            val inward = side.cross(point) * orientation
            inward >= 0 && inward.big().pow(2) in nearest..farthest
        } && hem.coveredBy(edges) && (tolerance == 0L || edges.all { hem.clears(it, tolerance) })
    }

    /** Whether [scaled], a distance times this line's length, is at most the tolerance. */
    private fun LineUm.withinReach(scaled: Long) = scaled == 0L || scaled.big().pow(2) <= scaledSquare(tolerance)

    private fun LineUm.scaledSquare(distance: Long) = distance.big().pow(2) * lengthSquared.big()
}

private fun LineUm.coveredBy(edges: List<LineUm>): Boolean {
    fun LineUm.crosses(other: LineUm) = cross(other.from).compareTo(0) * cross(other.to).compareTo(0) < 0
    if (edges.any { crosses(it) && it.crosses(this) }) return false
    val splits = (edges.map { it.from }.filter(::contains) + listOf(from, to)).distinct().sortedBy(::project)
    // No proper crossing: membership can change only at a band vertex or a hem endpoint.
    return splits.zipWithNext().all { (a, b) ->
        val x2 = a.x.value + b.x.value
        val y2 = a.y.value + b.y.value
        var inside = false
        for (edge in edges) {
            val ex = x2 - 2 * edge.from.x.value
            val ey = y2 - 2 * edge.from.y.value
            val cross = edge.dx * ey - edge.dy * ex
            if (cross == 0L && edge.dx * ex + edge.dy * ey in 0..2 * edge.lengthSquared) return@all true
            if ((2 * edge.from.y.value > y2) != (2 * edge.to.y.value > y2) &&
                cross.compareTo(0) == edge.dy.compareTo(0)
            ) {
                inside = !inside
            }
        }
        inside
    }
}
