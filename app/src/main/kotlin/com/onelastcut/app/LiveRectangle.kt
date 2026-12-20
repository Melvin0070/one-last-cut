package com.onelastcut.app

import com.onelastcut.core.model.Layout
import com.onelastcut.core.model.Placement
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.SolvePiece
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import java.math.BigInteger

private class Bounds(val piece: SolvePiece) {
    private val points = piece.cutLine.vertices
    val left = points.minOf { it.x.value }
    val top = points.minOf { it.y.value }
    val right = points.maxOf { it.x.value }
    val bottom = points.maxOf { it.y.value }

    fun twiceArea() = points.indices.fold(BigInteger.ZERO) { sum, i ->
        val a = points[i]
        val b = points[(i + 1) % points.size]
        sum + a.x.value.toBigInteger() * b.y.value.toBigInteger() -
            a.y.value.toBigInteger() * b.x.value.toBigInteger()
    }.abs()
}

/** Only for the studio's plain rectangle and four unfolded, grain-aligned cut lines. */
internal class LiveRectangle(private val problem: Problem) {
    private val boxes = problem.pieces.map(::Bounds)
    private val length = problem.cloth.vertices.maxOf { it.x.value }
    private val width = problem.cloth.vertices.maxOf { it.y.value }
    private val edge = problem.edgeGuard.minOf { it.value }
    private val gap = problem.pieceGap.value
    private val step = problem.grid.value

    init {
        require(
            boxes.size == 4 && problem.pieces.all { piece ->
                piece.turns.isNotEmpty() && piece.turns.all { it == Turn.DEG_0 || it == Turn.DEG_180 }
            },
        )
    }

    fun shortfall(): Pair<LiveDecision, Long>? {
        // Half turns preserve both spans. Material area ignores gaps, so it can only give a lower bound.
        val across = boxes.maxOf { it.bottom - it.top } + 2 * edge
        if (width < across) return LiveDecision.NARROW to (across + 999) / 1000
        val along = boxes.maxOf { it.right - it.left } + 2 * edge
        if (length < along) return LiveDecision.SHORT to (along + 999) / 1000
        val area = boxes.sumOf { it.twiceArea() }
        val perMm = ((width - 2 * edge) * 2000L).toBigInteger()
        val materialMm = (area + perMm - BigInteger.ONE) / perMm + (2 * edge / 1000).toBigInteger()
        if (materialMm > (length / 1000).toBigInteger()) return LiveDecision.AREA to materialMm.longValueExact()
        return null
    }

    data class Candidate(val layout: Layout, val nodes: Long)

    /** Try all 24 orders and 8 column breaks. A miss says nothing about interlocking or rotated layouts. */
    fun columns(): Candidate? {
        if (problem.flaws.size > 1 || boxes.any { Turn.DEG_0 !in it.piece.turns }) return null
        val avoid = problem.flaws.singleOrNull()?.vertices
        val x0 = avoid?.minOf { it.x.value } ?: 0L
        val x1 = avoid?.maxOf { it.x.value } ?: 0L
        val y0 = avoid?.minOf { it.y.value } ?: 0L
        val y1 = avoid?.maxOf { it.y.value } ?: 0L
        val poses = mutableListOf<Placement>()
        var best: Layout? = null
        var shortest = length - edge + 1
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
                    best = Layout(poses.toList(), emptyList(), null)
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
        return best?.let { Candidate(it, nodes) }
    }
}
