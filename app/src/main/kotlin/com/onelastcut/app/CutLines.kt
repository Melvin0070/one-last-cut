package com.onelastcut.app

import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.DraftResult
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.Piece
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.Placement
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.UncertainPolygon
import com.onelastcut.core.model.Variant
import kotlin.math.cos
import kotlin.math.roundToLong
import kotlin.math.sin

/**
 * The cut lines of the pieces being cut now, in the solver frame. The `Layout` contract carries placements only, so
 * the cut verifier and the stale-plan input read the lines here. Whoever starts cutting must call [use] first; with
 * nothing set no cut can be verified, which reads as "cut not found" and never as a good cut.
 */
class CutLines {
    @Volatile
    var solverFrame: Map<PieceId, PolygonUm> = emptyMap()
        private set

    fun use(pieces: List<Piece>) {
        // The planner turns each draft a quarter turn clockwise into the solver frame; this must stay the same turn.
        solverFrame = pieces.associate { piece ->
            piece.id to PolygonUm(
                piece.cutLine.vertices.map {
                    PointUm(Um((it.y.value * UM_PER_MM).roundToLong()), Um((-it.x.value * UM_PER_MM).roundToLong()))
                },
            )
        }
    }

    /** The hole this placement leaves when cut exactly on the line, in the table frame of [cloth]. */
    fun hole(placement: Placement, cloth: ClothRecord, uncertainty: Mm = Mm(0.0)): UncertainPolygon? {
        val ring = solverFrame[placement.pieceId] ?: return null
        val frame = cloth.tableToCloth ?: return null
        val angle = Math.toRadians(frame.rotationDeg)
        val points = ring.vertices.map { vertex ->
            val x = vertex.x.value / UM_PER_MM
            val y = (if (placement.mirrored) -vertex.y.value else vertex.y.value) / UM_PER_MM
            val (turnedX, turnedY) = when (placement.turn) {
                Turn.DEG_0 -> x to y
                Turn.DEG_90 -> -y to x
                Turn.DEG_180 -> -x to -y
                Turn.DEG_270 -> y to -x
            }
            val dx = placement.at.x.value / UM_PER_MM + turnedX - frame.translation.dx.value
            val dy = placement.at.y.value / UM_PER_MM + turnedY - frame.translation.dy.value
            val tableX = dx * cos(angle) + dy * sin(angle)
            val tableY = -dx * sin(angle) + dy * cos(angle)
            PointMm(Mm(tableX), Mm(if (frame.reflected) -tableY else tableY))
        }
        return UncertainPolygon(points, List(points.size) { uncertainty })
    }

    private companion object {
        const val UM_PER_MM = 1000.0
    }
}

/** The pieces as [variant] cuts them: a shorter sleeve is a different draft, not the ordered one redrawn. */
internal fun AppGraph.piecesFor(order: Order, variant: Variant): List<Piece> {
    val options = order.options.copy(sleeveLength = Mm(variant.sleeveLength.value / 1000.0))
    return (drafter.draft(order.copy(options = options)) as? DraftResult.Drafted)?.pieces.orEmpty()
}
