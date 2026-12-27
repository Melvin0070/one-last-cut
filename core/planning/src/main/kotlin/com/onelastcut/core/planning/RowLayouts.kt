package com.onelastcut.core.planning

import com.onelastcut.core.model.Layout
import com.onelastcut.core.model.Placement
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um

/** `shortestFirst` holds each complete layout that used less length than all before it, best last seen first. */
internal data class RowLayouts(val shortestFirst: List<Layout>, val nodes: Long)

/**
 * Bounding boxes in columns on a plain rectangle: every order of up to four pieces and every column break. It has no
 * cell cap and takes milliseconds. A miss says nothing about interlocking or turned layouts.
 */
internal fun Problem.rowLayouts(): RowLayouts {
    val none = RowLayouts(emptyList(), 0)
    if (pieces.size !in 1..4 || pieces.any { Turn.DEG_0 !in it.turns || it.borderEdges.isNotEmpty() } ||
        holes.isNotEmpty() || links.isNotEmpty() || flaws.size > 1 || !cloth.isRectangleAtOrigin()
    ) {
        return none
    }
    val boxes = pieces.map(::PieceBox)
    val stock = cloth.box()
    val width = stock.height.value
    val edge = edgeGuard.maxOf { it.value }
    val gap = pieceGap.value
    val step = grid.value
    val avoid = flaws.singleOrNull()?.box()
    val x0 = avoid?.x?.value ?: 0L
    val x1 = avoid?.let { x0 + it.width.value } ?: 0L
    val y0 = avoid?.y?.value ?: 0L
    val y1 = avoid?.let { y0 + it.height.value } ?: 0L
    val poses = mutableListOf<Placement>()
    val found = ArrayDeque<Layout>()
    var shortest = stock.width.value - edge + 1
    var nodes = 0L
    fun snap(x: Long) = -Math.floorDiv(-x, step) * step

    fun place(left: Long, top: Long, right: Long) {
        for (box in boxes) {
            if (poses.any { it.pieceId == box.piece.id }) continue
            nodes++
            val x = snap(left - box.left)
            var y = snap(top - box.top)
            if (x + box.right > x0 && x + box.left < x1 && y + box.bottom > y0 && y + box.top < y1) {
                y = snap(y1 - box.top)
            }
            val end = maxOf(right, x + box.right)
            val bottom = y + box.bottom
            if (end >= shortest || bottom > width - edge) continue
            poses.add(Placement(box.piece.id, Turn.DEG_0, false, PointUm(Um(x), Um(y)), 1))
            if (poses.size == boxes.size) {
                shortest = end
                found.addFirst(Layout(poses.toList(), emptyList(), null))
            } else {
                place(left, bottom + gap, end)
                place(end + gap, edge, end)
                if (end + gap < x1) place(x1, edge, end)
            }
            poses.removeAt(poses.lastIndex)
        }
    }
    place(edge, edge, edge)
    if (x1 > edge) place(x1, edge, edge)
    return RowLayouts(found.toList(), nodes)
}

internal fun PolygonUm.isRectangleAtOrigin(): Boolean {
    val box = box()
    val corners = listOf(
        PointUm(Um(0), Um(0)), PointUm(box.width, Um(0)), PointUm(box.width, box.height), PointUm(Um(0), box.height),
    )
    return vertices.size == 4 && vertices.toSet() == corners.toSet() &&
        vertices.indices.all { i ->
            val next = vertices[(i + 1) % 4]
            (vertices[i].x == next.x) != (vertices[i].y == next.y)
        }
}
