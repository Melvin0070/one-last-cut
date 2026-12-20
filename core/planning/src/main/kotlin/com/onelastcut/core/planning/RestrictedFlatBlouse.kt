package com.onelastcut.core.planning

import com.onelastcut.core.drafting.TemplateDrafter
import com.onelastcut.core.model.DraftResult
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Turn

/** Called only after the bundled blouse order and stock pass the restricted board's admission checks. */
internal fun projectFlatBlouse(drafter: TemplateDrafter, order: Order, stock: RestrictedFlatStock.Ready): Problem? {
    val draft = drafter.draft(order) as? DraftResult.Drafted ?: return null
    val pieces = draft.pieces.associateBy { it.id }
    val front = pieces[PieceId("front")] ?: return null
    val back = pieces[PieceId("back")] ?: return null
    val sleeve = pieces[PieceId("sleeve")] ?: return null
    val twin = pieces[PieceId("sleeve_r")] ?: return null
    if (draft.pieces.size != 4 || pieces.size != 4) return null

    val turnZero = setOf(Turn.DEG_0)
    val grainTurns = if (stock.oneWay) turnZero else setOf(Turn.DEG_0, Turn.DEG_180)
    val halves = listOf(front, back).map { piece ->
        val half = draftFoldHalf(piece, emptyList(), piece.turns intersect grainTurns, emptyList())
        (half as? FoldInput.Ready)?.value ?: return null
    }
    val unfolded = unfoldFlatFoldPieces(stock.problem.copy(pieces = halves))
    val whole = (unfolded as? FoldInput.Ready)?.value ?: return null

    // Single-layer solver cannot enforce a same-turn link. Search only the shared turn-zero
    // partition, not independent sleeve turns. A miss here says nothing about other partitions.
    val pair = draftFoldPair(twin, sleeve, turnZero, turnZero, emptyList(), emptyList())
    val cutters = (pair as? FoldInput.Ready)?.value ?: return null
    return whole.copy(pieces = whole.pieces + cutters.map { it.copy(pairOf = null) })
}
