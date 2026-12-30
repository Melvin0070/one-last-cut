package com.onelastcut.core.planning

import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.SolvePiece
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um

/** A piece already cut out. [turn] is how it lay, which the other piece of its pair has to share. */
data class CutPiece(val id: PieceId, val turn: Turn)

/**
 * Cloth that is gone since the cloth was measured. [ring] is in the squared frame and its real edge lies within
 * [uncertainty] of it. Only a [certain] area can help to prove NO FIT; any other just limits FITS.
 */
data class GoneArea(val ring: PolygonUm, val uncertainty: Um, val certain: Boolean)

/** How far the edge left by a cut may lie from its marked line and still count as cut on it (solver spec, section 10). */
val CUTTING_ALLOWANCE = Um(5_000)

/**
 * This cloth less the [gone] areas. The outline does not change, so neither does the squared frame: places, chalk lines
 * and layouts found on this cloth keep their coordinates.
 */
fun SquaredCloth.without(gone: List<GoneArea>): ClothSquaring {
    var left = measured
    for (area in gone) {
        val ring = PolygonUm(area.ring.vertices.map(frame::toMeasured))
        val edge = MeasuredRing(ring, List(ring.vertices.size) { Um(area.uncertainty.value + FRAME_ROUNDING_UM) })
        val holed = left.copy(holes = left.holes + edge)
        // A cut that opens to the edge, or into another, is no hole of its own. Kept clear, it can prove nothing.
        val separate = area.certain &&
            PolygonRegionUm(holed.outline.ring, holed.holes.map { it.ring }).isSimpleRegion()
        left = if (separate) holed else left.copy(avoid = left.avoid + edge)
    }
    return squareCloth(left)
}

/** The pieces still to cut, or null when [cut] is not a part of this order. */
internal fun List<SolvePiece>.without(cut: List<CutPiece>): List<SolvePiece>? {
    val turns = cut.associate { it.id to it.turn }
    if (turns.size != cut.size || !map { it.id }.containsAll(turns.keys)) return null
    return filter { it.id !in turns }.map { piece ->
        val turn = turns[piece.pairOf] ?: return@map piece
        if (turn !in piece.turns) return null
        piece.copy(turns = setOf(turn), pairOf = null)
    }
}

/** A point rounded to whole micrometres on each axis moves by less than this. */
private const val FRAME_ROUNDING_UM = 2L
