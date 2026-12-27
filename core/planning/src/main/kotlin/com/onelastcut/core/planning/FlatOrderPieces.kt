package com.onelastcut.core.planning

import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.TransformUm
import com.onelastcut.core.geometry.coversWithClearance
import com.onelastcut.core.model.Axis
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.Piece
import com.onelastcut.core.model.SolvePiece
import com.onelastcut.core.model.Turn

/** Why a flat, single-layer plan cannot answer this order, or null when it can. */
internal fun flatOrderRefusal(order: Order): String? {
    val options = order.options
    return when {
        order.done.isNotEmpty() -> "Previously cut pieces are outside flat board scope"
        options.foldSchemes != setOf(FoldScheme.FLAT) -> "Only explicitly flat orders are supported"
        options.borderEdges.any { it.value != "none" } -> "Selected border placement is outside flat board scope"
        options.boxMode -> "Box cut geometry is outside flat board scope"
        else -> null
    }
}

/**
 * Every drafted piece as one whole layer, with every turn its template allows: halves are unfolded, and a mirrored
 * pair keeps its marks so the solver holds both to one turn. Null if any piece cannot be represented exactly, because
 * leaving it out would answer a smaller order.
 */
internal fun wholeFlatPieces(drafted: List<Piece>, oneWay: Boolean): List<SolvePiece>? {
    fun turnsOf(piece: Piece) = if (oneWay) piece.turns intersect setOf(Turn.DEG_0) else piece.turns
    val twins = drafted.filter { it.mirrorOf != null }.associateBy { it.mirrorOf }
    val solved = drafted.filter { it.mirrorOf == null }.flatMap { piece ->
        val turns = turnsOf(piece)
        val twin = twins[piece.id]
        when {
            turns.isEmpty() -> return null
            twin != null -> draftFoldPair(twin, piece, turnsOf(twin), turns, emptyList(), emptyList()).ready()
            piece.foldEdge != null -> draftFoldHalf(piece, emptyList(), turns, emptyList()).ready()
                ?.let { half -> half.unfolded()?.let { listOf(half.copy(cutLine = it, fold = null)) } }
            else -> straightSolvePiece(piece, turns)?.let(::listOf)
        } ?: return null
    }
    return solved.takeIf { it.isNotEmpty() && it.size == drafted.size }
}

internal fun straightSolvePiece(piece: Piece, turns: Set<Turn>): SolvePiece? {
    if (piece.grain != Axis.Y || piece.foldEdge != null || piece.mirrorOf != null ||
        piece.matchGroup != null
    ) {
        return null
    }
    val transform = TransformUm(Turn.DEG_270)
    val cut = piece.cutLine.vertices.restrictedRing(transform) ?: return null
    val seam = piece.seamLine.vertices.restrictedRing(transform) ?: return null
    val region = PolygonRegionUm(cut)
    if (!region.isSupportedRegion() || !region.coversWithClearance(PolygonRegionUm(seam))) return null
    // Border-capable edges are not active constraints on a borderless cloth with no border requested.
    return SolvePiece(piece.id, cut, turns, emptyList(), null, null)
}

private fun <T> FoldInput<T>.ready(): T? = (this as? FoldInput.Ready)?.value
