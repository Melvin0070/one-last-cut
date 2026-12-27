package com.onelastcut.core.planning

import com.onelastcut.core.drafting.TemplateDrafter
import com.onelastcut.core.model.DraftResult
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Turn

/** Called only after the bundled blouse order and stock pass the restricted board's admission checks. */
internal fun projectFlatBlouse(drafter: TemplateDrafter, order: Order, stock: RestrictedFlatStock.Ready): Problem? {
    val draft = drafter.draft(order) as? DraftResult.Drafted ?: return null
    if (draft.pieces.map { it.id.value }.toSet() != blousePieces || draft.pieces.size != blousePieces.size) return null
    val whole = wholeFlatPieces(draft.pieces, stock.oneWay) ?: return null
    // The prepared board refuses pair marks, so this path searches only the shared turn-zero partition of the
    // sleeves. A miss here says nothing about the other one. OrderPlanner searches both.
    val pieces = whole.map { if (it.pairOf == null) it else it.copy(turns = setOf(Turn.DEG_0), pairOf = null) }
    return stock.problem.copy(pieces = pieces)
}

private val blousePieces = setOf("front", "back", "sleeve", "sleeve_r")
