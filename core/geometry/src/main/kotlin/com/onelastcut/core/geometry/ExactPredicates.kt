package com.onelastcut.core.geometry

import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Um
import java.math.BigInteger

/**
 * True when [other] is covered by this region and its boundary is at least [clearance] from
 * every boundary of this region. Zero allows shared boundary; equality at positive clearance passes.
 * Both regions must satisfy [PolygonRegionUm]'s topology contract. Clearance must be nonnegative.
 */
fun PolygonRegionUm.coversWithClearance(other: PolygonRegionUm, clearance: Um = Um(0)): Boolean {
    require(clearance.value >= 0)
    val container = boundary()
    val piece = other.boundary()
    return container.covers(piece) && container.hasBoundaryClearance(piece, clearance)
}

private fun List<Edge>.covers(piece: List<Edge>): Boolean {
    if (piece.hasProperCrossing(this)) return false
    if (piece.anyArcAgainst(this) { it == Location.OUTSIDE || it == Location.OPPOSITE_SIDE }) return false
    // A contained boundary alone is insufficient: a piece can enclose a hole of the container.
    return !anyArcAgainst(piece) { it == Location.INSIDE }
}

/** Positive-area intersection, including coincidence but not boundary-only contact, for valid regions. */
fun PolygonRegionUm.overlapsInterior(other: PolygonRegionUm): Boolean = boundary().overlaps(other.boundary())

/**
 * True when valid regions have disjoint interiors and their Euclidean distance is at least
 * [clearance]. Zero permits a shared cut line, and equality passes. Clearance must be nonnegative.
 */
fun PolygonRegionUm.isSeparatedFrom(other: PolygonRegionUm, clearance: Um = Um(0)): Boolean {
    require(clearance.value >= 0)
    val a = boundary()
    val b = other.boundary()
    return !a.overlaps(b) && a.hasBoundaryClearance(b, clearance)
}

private data class Vec(val x: BigInteger, val y: BigInteger) : Comparable<Vec> {
    operator fun plus(other: Vec) = Vec(x + other.x, y + other.y)
    operator fun minus(other: Vec) = Vec(x - other.x, y - other.y)
    fun cross(other: Vec) = x * other.y - y * other.x
    fun dot(other: Vec) = x * other.x + y * other.y
    override fun compareTo(other: Vec): Int = if (x == other.x) y.compareTo(other.y) else x.compareTo(other.x)
}

private fun PointUm.exact() = Vec(BigInteger.valueOf(x.value), BigInteger.valueOf(y.value))

private class Edge(val a: Vec, val b: Vec) {
    val direction = b - a
    val low = minOf(a, b)
    val high = maxOf(a, b)
    val lengthSquared = direction.dot(direction)
    val twiceA = a + a
    val twiceB = b + b

    fun side(p: Vec) = direction.cross(p - a).signum()

    fun contains(p: Vec) = p in low..high && side(p) == 0

    fun properlyCrosses(other: Edge): Boolean =
        side(other.a) * side(other.b) < 0 && other.side(a) * other.side(b) < 0

    fun isPointAtLeast(p: Vec, gapSquared: BigInteger): Boolean {
        val distance = squaredDistanceTo(p)
        return distance.numerator >= gapSquared * distance.denominator
    }
}

private fun PolygonRegionUm.boundary(): List<Edge> = (listOf(outer) + holes).flatMapIndexed { index, ring ->
    val points = ring.vertices.map { it.exact() }
    val edges = points.indices.mapNotNull { i ->
        val a = points[i]
        val b = points[(i + 1) % points.size]
        if (a == b) null else Edge(a, b)
    }
    val areaSign = edges.fold(BigInteger.ZERO) { sum, edge -> sum + edge.a.cross(edge.b) }.signum()
    // Orient every edge with material on its left, including edges around voids.
    if (areaSign == (if (index == 0) 1 else -1)) edges else edges.map { Edge(it.b, it.a) }
}

private fun List<Edge>.overlaps(other: List<Edge>): Boolean =
    hasProperCrossing(other) ||
        anyArcAgainst(other) { it == Location.INSIDE || it == Location.SAME_SIDE } ||
        other.anyArcAgainst(this) { it == Location.INSIDE || it == Location.SAME_SIDE }

private fun List<Edge>.hasProperCrossing(other: List<Edge>): Boolean = any { a -> other.any(a::properlyCrosses) }

private enum class Location { INSIDE, OUTSIDE, SAME_SIDE, OPPOSITE_SIDE }

private inline fun List<Edge>.anyArcAgainst(other: List<Edge>, matches: (Location) -> Boolean): Boolean = any { edge ->
    // With proper crossings ruled out, only endpoints on this edge can split it into arcs.
    // Along a straight edge, lexicographic order is also an order along the edge.
    val splits = sortedSetOf(edge.low, edge.high)
    for (candidate in other) {
        if (edge.contains(candidate.a)) splits.add(candidate.a)
    }
    splits.zipWithNext().any { (start, end) -> matches(other.locateMidpoint(start + end, edge.direction)) }
}

private fun List<Edge>.locateMidpoint(twicePoint: Vec, arcDirection: Vec): Location {
    var inside = false
    for (edge in this) {
        val side = edge.direction.cross(twicePoint - edge.twiceA).signum()
        if (side == 0 && twicePoint >= minOf(edge.twiceA, edge.twiceB) &&
            twicePoint <= maxOf(edge.twiceA, edge.twiceB)
        ) {
            return if (edge.direction.dot(arcDirection).signum() > 0) Location.SAME_SIDE else Location.OPPOSITE_SIDE
        }
        // Half-open ray crossing counts a vertex only once and works across outer and hole rings.
        if ((edge.twiceA.y > twicePoint.y) != (edge.twiceB.y > twicePoint.y) &&
            side == edge.b.y.compareTo(edge.a.y)
        ) {
            inside = !inside
        }
    }
    return if (inside) Location.INSIDE else Location.OUTSIDE
}

private fun List<Edge>.hasBoundaryClearance(other: List<Edge>, clearance: Um): Boolean {
    if (clearance.value == 0L) return true
    val gap = BigInteger.valueOf(clearance.value)
    val squared = gap * gap
    // The topology gates exclude proper crossings. For remaining segment pairs the minimum
    // is attained by an endpoint projected onto the other segment (including endpoint contact).
    return all { a ->
        other.all { b ->
            a.isPointAtLeast(b.a, squared) && a.isPointAtLeast(b.b, squared) &&
                b.isPointAtLeast(a.a, squared) && b.isPointAtLeast(a.b, squared)
        }
    }
}

sealed interface ClearanceResult {
    data class Measured(val distance: Um) : ClearanceResult
    data object NoConstraints : ClearanceResult
    data object OutOfRange : ClearanceResult
}

/**
 * Measures the minimum of piece-to-cloth boundary (including holes), piece-to-obstacle,
 * and unordered piece-to-piece distances. Regions must satisfy [PolygonRegionUm]'s topology
 * contract and share a frame. Cloth is usable material; obstacles and pieces are solid
 * material except at their holes. Outside the usable cloth, intersection and contact
 * contribute zero. This unsigned metric is not a layout validity check.
 *
 * Raw cut lines and boundaries give raw spacing. For residual slack supply the already-grown
 * pieces/obstacles and usable cloth with guards already applied as appropriate. This function
 * neither applies nor subtracts any gap, offset or guard. It reports absence when there are no
 * comparisons, and rounds a representable exact minimum down to whole micrometres.
 */
fun minimumLayoutClearance(
    pieces: List<PolygonRegionUm>,
    cloth: PolygonRegionUm? = null,
    obstacles: List<PolygonRegionUm> = emptyList(),
): ClearanceResult {
    if (pieces.isEmpty() || (pieces.size == 1 && cloth == null && obstacles.isEmpty())) {
        return ClearanceResult.NoConstraints
    }
    val pieceEdges = pieces.map { it.boundary() }
    val clothEdges = cloth?.boundary()
    val obstacleEdges = obstacles.map { it.boundary() }
    var minimum: SquaredDistance? = null
    fun measure(a: List<Edge>, b: List<Edge>) {
        for (edge in a) {
            for (other in b) {
                // Topology checks exclude proper crossings, so an endpoint attains the minimum.
                val candidate = minOf(
                    edge.squaredDistanceTo(other.a), edge.squaredDistanceTo(other.b),
                    other.squaredDistanceTo(edge.a), other.squaredDistanceTo(edge.b),
                )
                if (minimum == null || candidate < checkNotNull(minimum)) minimum = candidate
            }
        }
    }
    val zero = ClearanceResult.Measured(Um(0))
    for ((i, piece) in pieceEdges.withIndex()) {
        if (clothEdges != null) {
            if (!clothEdges.covers(piece)) return zero
            measure(piece, clothEdges)
        }
        for (obstacle in obstacleEdges) {
            if (piece.overlaps(obstacle)) return zero
            measure(piece, obstacle)
        }
        for (j in 0 until i) {
            if (piece.overlaps(pieceEdges[j])) return zero
            measure(piece, pieceEdges[j])
        }
        if (minimum?.numerator == BigInteger.ZERO) return zero
    }
    val distance = checkNotNull(minimum)
    // A distance above Long.MAX_VALUE can still have a representable integer floor.
    val firstUnrepresentable = BigInteger.ONE.shiftLeft(Long.SIZE_BITS - 1)
    if (distance.numerator >= firstUnrepresentable.pow(2) * distance.denominator) return ClearanceResult.OutOfRange
    return ClearanceResult.Measured(Um(integerSquareRoot(distance.numerator / distance.denominator)))
}

private data class SquaredDistance(
    val numerator: BigInteger,
    val denominator: BigInteger,
) : Comparable<SquaredDistance> {
    override fun compareTo(other: SquaredDistance): Int =
        (numerator * other.denominator).compareTo(other.numerator * denominator)
}

private fun Edge.squaredDistanceTo(p: Vec): SquaredDistance {
    val v = p - a
    val projection = direction.dot(v)
    if (projection.signum() <= 0) return SquaredDistance(v.dot(v), BigInteger.ONE)
    if (projection >= lengthSquared) {
        val fromEnd = p - b
        return SquaredDistance(fromEnd.dot(fromEnd), BigInteger.ONE)
    }
    val cross = direction.cross(v)
    return SquaredDistance(cross * cross, lengthSquared)
}

private fun integerSquareRoot(n: BigInteger): Long {
    if (n.signum() == 0) return 0L
    // Newton iterates from above the root, stopping at the integer floor.
    var root = BigInteger.ONE.shiftLeft((n.bitLength() + 1) / 2)
    while (true) {
        val next = (root + n / root).shiftRight(1)
        if (next >= root) return root.toLong()
        root = next
    }
}
