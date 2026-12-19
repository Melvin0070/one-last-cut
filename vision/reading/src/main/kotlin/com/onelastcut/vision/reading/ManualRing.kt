package com.onelastcut.vision.reading

import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.Polygon
import java.math.BigDecimal

internal const val MAX_MANUAL_VERTICES = 128
internal const val MAX_TABLE_MM = 10_000.0

// Exact signs over the decimal values carried by the table coordinates. Do not accept topology
// based on a floating-point epsilon or on a raster that can miss a thin crossing.
internal class ManualRing private constructor(val polygon: Polygon, private val points: List<P>) {
    private val edges = points.indices.map { Edge(points[it], points[(it + 1) % points.size]) }
    val winding = edges.fold(BigDecimal.ZERO) { sum, edge -> sum + edge.a.cross(edge.b) }.signum()
    val convex = edges.indices.all { i ->
        val turn = edges[i].side(edges[(i + 1) % edges.size].b)
        turn == 0 || turn == winding
    }

    fun strictlyContains(other: ManualRing) = !touches(other) && locate(other.points.first()) == Location.INSIDE

    fun disjoint(other: ManualRing) = !touches(other) && locate(other.points.first()) == Location.OUTSIDE &&
        other.locate(points.first()) == Location.OUTSIDE

    fun covers(other: ManualRing): Boolean {
        if (convex) return other.points.all { locate(it) != Location.OUTSIDE }
        return edges.none { a -> other.edges.any(a::crosses) } &&
            other.edges.none { edge -> edge.anyArcAgainst(this, Location.OUTSIDE) } &&
            edges.none { edge -> edge.anyArcAgainst(other, Location.INSIDE) }
    }

    private fun touches(other: ManualRing) = edges.any { a -> other.edges.any(a::intersects) }

    private fun locate(point: P): Location {
        var inside = false
        for (edge in edges) {
            if (edge.contains(point)) return Location.BOUNDARY
            if ((edge.a.y > point.y) != (edge.b.y > point.y) && edge.side(point) == edge.b.y.compareTo(edge.a.y)) {
                inside = !inside
            }
        }
        return if (inside) Location.INSIDE else Location.OUTSIDE
    }

    private fun Edge.anyArcAgainst(other: ManualRing, location: Location): Boolean {
        // Proper crossings were checked first. Every remaining boundary event is at an endpoint.
        val splits = sortedSetOf(a, b)
        other.points.filterTo(splits, ::contains)
        return splits.zipWithNext().any { (start, end) -> other.locate(start.midpoint(end)) == location }
    }

    private enum class Location { INSIDE, OUTSIDE, BOUNDARY }

    private data class P(val x: BigDecimal, val y: BigDecimal) : Comparable<P> {
        override fun compareTo(other: P): Int = x.compareTo(other.x).takeIf { it != 0 } ?: y.compareTo(other.y)
        operator fun minus(other: P) = P(x - other.x, y - other.y)
        fun cross(other: P) = x * other.y - y * other.x
        fun midpoint(other: P) = P((x + other.x).divide(TWO), (y + other.y).divide(TWO))
    }

    private class Edge(val a: P, val b: P) {
        private val direction = b - a
        fun side(point: P) = direction.cross(point - a).signum()
        fun contains(point: P) = point in minOf(a, b)..maxOf(a, b) && side(point) == 0
        fun crosses(other: Edge) = side(other.a) * side(other.b) < 0 && other.side(a) * other.side(b) < 0
        fun intersects(other: Edge) = crosses(other) || contains(other.a) || contains(other.b) ||
            other.contains(a) || other.contains(b)
    }

    companion object {
        private val TWO = BigDecimal.valueOf(2L)

        fun read(polygon: Polygon): ManualRing? {
            val vertices = polygon.vertices
            if (vertices.size !in 3..MAX_MANUAL_VERTICES || vertices.any { !it.bounded() }) return null
            val points = vertices.map { P(it.x.value.toBigDecimal(), it.y.value.toBigDecimal()) }
            if (points.toSortedSet().size != points.size) return null
            val ring = ManualRing(Polygon(java.util.Collections.unmodifiableList(ArrayList(vertices))), points)
            if (ring.winding == 0) return null
            for ((i, edge) in ring.edges.withIndex()) {
                val next = ring.edges[(i + 1) % points.size]
                if (edge.contains(next.b) || next.contains(edge.a)) return null
                for (j in i + 2 until points.size) {
                    if (i == 0 && j == points.lastIndex) continue
                    if (edge.intersects(ring.edges[j])) return null
                }
            }
            return ring
        }

        private fun PointMm.bounded() = x.value in -MAX_TABLE_MM..MAX_TABLE_MM && y.value in -MAX_TABLE_MM..MAX_TABLE_MM
    }
}
