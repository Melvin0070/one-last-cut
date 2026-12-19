package com.onelastcut.core.drafting

import com.onelastcut.core.model.DraftPoint
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Um

/** A directed straight seam edge, with its rounded allowance in the same frame. */
internal data class StraightCutEdge(val start: PointUm, val end: PointUm, val width: Um) {
    fun matchesSide(a: PointUm, b: PointUm): Boolean {
        // Rings have positive signed area. The right-hand normal points out of the seam.
        val dx = end.x.value.compareTo(start.x.value).toLong()
        val dy = end.y.value.compareTo(start.y.value).toLong()
        if ((dx == 0L) == (dy == 0L)) return false
        fun offset(p: PointUm) = PointUm(Um(p.x.value + dy * width.value), Um(p.y.value - dx * width.value))
        return offset(start) == a && offset(end) == b
    }
}

internal data class CutBox(val corners: List<PointUm>, val sideIds: List<String>, val borders: Set<String>) {
    fun marks(): List<DraftPoint> = corners.mapIndexed { i, at ->
        DraftPoint("box:$i", at.mm(), setOf(sideIds[(i + 3) % 4], sideIds[i]), "mark.corner")
    }
}

internal fun cutBox(cut: List<PointUm>, fold: String?, straightBorders: Map<String, StraightCutEdge>): CutBox {
    val left = cut.minBy { it.x.value }.x
    val top = cut.minBy { it.y.value }.y
    val right = cut.maxBy { it.x.value }.x
    val bottom = cut.maxBy { it.y.value }.y
    val corners = listOf(PointUm(left, top), PointUm(right, top), PointUm(right, bottom), PointUm(left, bottom))
    val borders = mutableSetOf<String>()
    val sideIds = corners.indices.map { i ->
        val a = corners[i]
        val b = corners[(i + 1) % 4]
        // The crease can be extended along the same line. A border must instead be the exact original cut edge.
        if (i == 3 && fold != null) {
            fold
        } else {
            straightBorders.entries.singleOrNull { (_, edge) -> edge.matchesSide(a, b) }
                ?.takeIf { cut.coversBoxSide(a, b) }
                ?.key?.also { borders += it } ?: "box:side:$i"
        }
    }
    return CutBox(corners, sideIds, borders)
}

private fun List<PointUm>.coversBoxSide(a: PointUm, b: PointUm): Boolean {
    val horizontal = a.y == b.y
    fun fixed(p: PointUm) = if (horizontal) p.y else p.x
    fun along(p: PointUm) = if (horizontal) p.x.value else p.y.value
    var reached = minOf(along(a), along(b))
    val intervals = indices.mapNotNull { i ->
        val p = this[i]
        val q = this[(i + 1) % size]
        if (fixed(p) != fixed(a) ||
            fixed(q) != fixed(a)
        ) {
            null
        } else {
            minOf(along(p), along(q)) to maxOf(along(p), along(q))
        }
    }.sortedBy { it.first }
    for ((lo, hi) in intervals) {
        if (lo > reached) return false
        reached = maxOf(reached, hi)
    }
    return reached == maxOf(along(a), along(b))
}
