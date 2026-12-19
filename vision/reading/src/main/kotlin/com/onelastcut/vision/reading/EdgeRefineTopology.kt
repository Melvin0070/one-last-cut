package com.onelastcut.vision.reading

import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import kotlin.math.abs
import kotlin.math.roundToLong

// The coordinate cap keeps all exact cross products and the capped shoelace sum within Long.
internal const val EDGE_COORD_MM = 10_000.0
internal const val EDGE_MAX_VERTICES = 16_384

private data class GridPoint(val x: Long, val y: Long)

internal fun edgeRefineGridPoint(p: PointMm): PointMm = PointMm(
    Mm((p.x.value * 1000).roundToLong() / 1000.0),
    Mm((p.y.value * 1000).roundToLong() / 1000.0),
)

internal fun edgeRefineWinding(ring: List<PointMm>): Int {
    return area(gridRing(ring) ?: return 0).compareTo(0L)
}

private fun gridRing(ring: List<PointMm>): List<GridPoint>? {
    if (ring.size !in 3..EDGE_MAX_VERTICES) return null
    return ring.map {
        if (!(abs(it.x.value) <= EDGE_COORD_MM && abs(it.y.value) <= EDGE_COORD_MM)) return null
        GridPoint((it.x.value * 1000).roundToLong(), (it.y.value * 1000).roundToLong())
    }
}

private fun area(ring: List<GridPoint>): Long = ring.indices.sumOf { i ->
    val a = ring[i]
    val b = ring[(i + 1) % ring.size]
    a.x * b.y - a.y * b.x
}

private fun cross(a: GridPoint, b: GridPoint, c: GridPoint): Long =
    (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)

private class Edge(val a: GridPoint, val b: GridPoint, val index: Int, val ring: Int) {
    val minX = minOf(a.x, b.x)
    val maxX = maxOf(a.x, b.x)
    val minY = minOf(a.y, b.y)
    val maxY = maxOf(a.y, b.y)

    fun contains(p: GridPoint) = p.x in minX..maxX && p.y in minY..maxY && cross(a, b, p) == 0L

    fun touches(other: Edge): Boolean {
        if (maxY < other.minY || other.maxY < minY) return false
        val c = cross(a, b, other.a).compareTo(0L)
        val d = cross(a, b, other.b).compareTo(0L)
        val e = cross(other.a, other.b, a).compareTo(0L)
        val f = cross(other.a, other.b, b).compareTo(0L)
        return (c * d < 0 && e * f < 0) ||
            (c == 0 && contains(other.a)) || (d == 0 && contains(other.b)) ||
            (e == 0 && other.contains(a)) || (f == 0 && other.contains(b))
    }
}

private fun inside(p: GridPoint, ring: List<GridPoint>): Boolean {
    var inside = false
    for (i in ring.indices) {
        val a = ring[i]
        val b = ring[(i + 1) % ring.size]
        if ((a.y > p.y) != (b.y > p.y) && cross(a, b, p).compareTo(0L) == b.y.compareTo(a.y)) inside = !inside
    }
    return inside
}

/** Exact at the published whole-micrometre coordinates, including endpoint contact and hole containment. */
internal fun edgeRefineValidRegion(region: List<List<PointMm>>): Boolean {
    if (region.isEmpty() || region.sumOf { it.size.toLong() } > EDGE_MAX_VERTICES) return false
    val rings = region.map { gridRing(it) ?: return false }
    val edges = ArrayList<Edge>()
    for ((r, ring) in rings.withIndex()) {
        if (area(ring) == 0L) return false
        for (i in ring.indices) {
            val a = ring[i]
            val b = ring[(i + 1) % ring.size]
            val c = ring[(i + 2) % ring.size]
            if (a == b ||
                (cross(a, b, c) == 0L && (b.x - a.x) * (c.x - b.x) + (b.y - a.y) * (c.y - b.y) <= 0)
            ) {
                return false
            }
            edges.add(Edge(a, b, i, r))
        }
    }
    val active = ArrayList<Edge>()
    for (edge in edges.sortedBy { it.minX }) {
        val it = active.iterator()
        while (it.hasNext()) {
            val other = it.next()
            if (other.maxX < edge.minX) {
                it.remove()
                continue
            }
            if (edge.ring == other.ring) {
                val d = abs(edge.index - other.index)
                if (d == 1 || d == rings[edge.ring].lastIndex) continue
            }
            if (edge.touches(other)) return false
        }
        active.add(edge)
    }
    for (i in 1 until rings.size) {
        if (!inside(rings[i].first(), rings.first())) return false
        for (j in 1 until i) {
            if (inside(rings[i].first(), rings[j]) || inside(rings[j].first(), rings[i])) return false
        }
    }
    return true
}
