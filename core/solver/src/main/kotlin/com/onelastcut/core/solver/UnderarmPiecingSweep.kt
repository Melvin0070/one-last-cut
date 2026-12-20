package com.onelastcut.core.solver

import com.onelastcut.core.model.DraftPoint
import com.onelastcut.core.model.JoinId
import com.onelastcut.core.model.JoinKind
import com.onelastcut.core.model.JoinProposal
import com.onelastcut.core.model.Piece
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.SolvePiece
import com.onelastcut.core.model.Um

/**
 * Caller-approved input for under-arm piecing on one side of a flat rectangular back or front, not permission
 * to cut. The join line runs parallel to the named side edge, `offset` outside the stitch line, so the stitch
 * rectangle stays whole in the main piece and only side inlay moves to the strip. Offsets run from first to
 * last inclusive in 10 mm steps. The caller supplies the JOIN allowance; shop defaults are not assumed here.
 */
data class ApprovedUnderarmPiecing(
    val parent: Piece,
    val sideEdge: String,
    val firstOffset: Um,
    val lastOffset: Um,
    val allowance: Um,
    val stripId: PieceId,
    val mainId: PieceId,
)

internal val underarmJoin = JoinId("underarm_piecing")
private const val POSITION_STEP_UM = 10_000L

// Architecture 05 section 7: SIDE >= s + JOIN + 1/4 in, so the strip keeps a usable outer margin.
private const val STRIP_MARGIN_UM = 6_350L
private const val JOIN_EDGE = "underarm_join"
private const val JOIN_START = "join_start"
private const val JOIN_END = "join_end"

internal fun prepareUnderarmPiecing(
    problem: Problem,
    piecing: ApprovedUnderarmPiecing,
    remainingCandidates: Int,
    limit: Limit,
): List<PreparedJoin> {
    limit.requireRemainingNodes()
    val parent = piecing.parent.frozenDraft()
    val (target, seam, cut) = BoundJoinDraft.of(problem, parent)
    verifyReplacementIds(problem, piecing.stripId, piecing.mainId)
    val fromLeft = when (piecing.sideEdge) {
        "side_l" -> true
        "side_r" -> false
        else -> throw Refusal("Under-arm piecing requires side_l or side_r")
    }
    val edgeX = if (fromLeft) seam.x0 else seam.x1
    val marks = parent.draftPoints.map { it to it.at.exact() }
    val edgeMarks = marks.filter { (mark, _) -> piecing.sideEdge in mark.edges }.map { it.second }
    requireSolver(
        PointUm(Um(edgeX), Um(seam.y0)) in edgeMarks && PointUm(Um(edgeX), Um(seam.y1)) in edgeMarks &&
            edgeMarks.all { it.x.value == edgeX && seam.contains(it) },
        "Named side edge does not trace the exact stitch side",
    )
    requireSolver(
        marks.all { (mark, at) ->
            seam.contains(at) && mark.id !in setOf(JOIN_START, JOIN_END) && JOIN_EDGE !in mark.edges
        },
        "Parent draft marks must stay on the stitch rectangle and not reuse join mark names",
    )

    val side = if (fromLeft) seam.x0 - cut.x0 else cut.x1 - seam.x1
    val first = piecing.firstOffset.value
    val last = piecing.lastOffset.value
    val allowance = piecing.allowance.value
    requireSolver(allowance > 0, "JOIN allowance must be positive")
    requireSolver(
        first >= allowance && last >= first && last <= side - allowance - STRIP_MARGIN_UM,
        "Under-arm offsets must leave JOIN allowance and the strip margin inside the side inlay",
    )
    requireSolver((last - first) % POSITION_STEP_UM == 0L, "Under-arm range must align to 10 mm steps")
    val count = (last - first) / POSITION_STEP_UM + 1
    requireSolver(count <= remainingCandidates, "Join candidate count exceeds cap")

    return List(count.toInt()) { index ->
        limit.requireRemainingNodes()
        val offset = first + index * POSITION_STEP_UM
        val split = if (fromLeft) edgeX - offset else edgeX + offset
        val joinMarks = listOf(
            DraftPoint(JOIN_START, PointUm(Um(split), Um(seam.y0)).inDraftFrame(), setOf(JOIN_EDGE), "join.start"),
            DraftPoint(JOIN_END, PointUm(Um(split), Um(seam.y1)).inDraftFrame(), setOf(JOIN_EDGE), "join.end"),
        )
        // The strip is inlay only: its body runs from the join line to the old outer cut, plus JOIN inward.
        val mainCut = if (fromLeft) cut.copy(x0 = split - allowance) else cut.copy(x1 = split + allowance)
        val stripCut = if (fromLeft) cut.copy(x1 = split + allowance) else cut.copy(x0 = split - allowance)
        val stripBody = if (fromLeft) cut.copy(x1 = split) else cut.copy(x0 = split)
        val main = parent.copy(
            id = piecing.mainId,
            cutLine = mainCut.inDraftFrame(),
            draftPoints = marks.map { it.first } + joinMarks,
        )
        val strip = parent.copy(
            id = piecing.stripId,
            seamLine = stripBody.inDraftFrame(),
            cutLine = stripCut.inDraftFrame(),
            draftPoints = joinMarks,
        )
        val proposal = JoinProposal(
            underarmJoin, JoinKind.HIDDEN, parent.id, Um(split),
            listOf(strip.frozenDraft(), main.frozenDraft()).frozenList(), "join.worn.side_inlay",
        )
        val replacement = listOf(strip to stripCut, main to mainCut).map { (piece, rect) ->
            SolvePiece(piece.id, rect.inSolverFrame(), target.turns, emptyList(), null, null)
        }
        PreparedJoin(problem, target, replacement, proposal)
    }
}
