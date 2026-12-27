package com.onelastcut.core.planning

import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.RectUm
import com.onelastcut.core.model.Shortfall
import com.onelastcut.core.model.SolvePiece
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import java.math.BigInteger

internal class PieceBox(val piece: SolvePiece) {
    val bounds = piece.cutLine.box()
    val left = bounds.x.value
    val top = bounds.y.value
    val right = left + bounds.width.value
    val bottom = top + bounds.height.value
}

/**
 * Proof by size alone that no layout exists, or null when size settles nothing. It drops the piece gap, flaws,
 * holes and every rule, and widens the cloth to its bounding box, so it can only miss a refusal, never invent one.
 * A half turn keeps a piece's spans and area; a quarter turn does not, so such pieces are left to the search.
 */
internal fun Problem.sizeShortfall(): Shortfall? {
    if (!turnsKeepSpans() || edgeGuard.isEmpty()) return null
    val edge = edgeGuard.minOf { it.value }
    val stock = cloth.box()
    val clear = RectUm(
        Um(stock.x.value + edge), Um(stock.y.value + edge),
        Um(stock.width.value - 2 * edge), Um(stock.height.value - 2 * edge),
    )
    val boxes = pieces.map(::PieceBox)
    val widest = boxes.maxBy { it.bounds.height.value }
    if (widest.bounds.height.value > clear.height.value) {
        return Shortfall.PieceTooLarge(widest.piece.id, widest.bounds, clear)
    }
    val longest = boxes.maxBy { it.bounds.width.value }
    if (longest.bounds.width.value > clear.width.value) {
        return Shortfall.PieceTooLarge(longest.piece.id, longest.bounds, clear)
    }
    val short = materialLength(clear.height.value, edge) - stock.width.value
    if (short <= 0) return null
    val squareMm = short.toBigInteger() * stock.height.value.toBigInteger() / SQUARE_MM.toBigInteger()
    return Shortfall.Area(squareMm.toLong(), Um(short))
}

/** No rectangle of this cloth's width and guard shorter than this can hold the pieces. Null when width rules it out. */
internal fun Problem.minimumLength(): Um? {
    if (!turnsKeepSpans() || edgeGuard.isEmpty()) return null
    val edge = edgeGuard.minOf { it.value }
    val across = cloth.box().height.value - 2 * edge
    val boxes = pieces.map { it.cutLine.box() }
    if (boxes.maxOf { it.height.value } > across) return null
    return Um(maxOf(boxes.maxOf { it.width.value } + 2 * edge, materialLength(across, edge)))
}

/** Length at which the pieces' own area fills the cloth inside its guard. */
private fun Problem.materialLength(across: Long, edge: Long): Long {
    val twice = pieces.fold(BigInteger.ZERO) { sum, piece -> sum + piece.cutLine.twiceArea() }
    val span = (across * 2).toBigInteger()
    return ((twice + span - BigInteger.ONE) / span).longValueExact() + 2 * edge
}

private fun Problem.turnsKeepSpans() = pieces.isNotEmpty() && pieces.all { piece ->
    piece.turns.isNotEmpty() && piece.turns.all { it == Turn.DEG_0 || it == Turn.DEG_180 }
}

internal fun PolygonUm.box(): RectUm {
    val x = vertices.minOf { it.x.value }
    val y = vertices.minOf { it.y.value }
    return RectUm(Um(x), Um(y), Um(vertices.maxOf { it.x.value } - x), Um(vertices.maxOf { it.y.value } - y))
}

private const val SQUARE_MM = 1_000_000L
