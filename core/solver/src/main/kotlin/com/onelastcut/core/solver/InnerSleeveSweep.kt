package com.onelastcut.core.solver

import com.onelastcut.core.model.DraftPoint
import com.onelastcut.core.model.JoinId
import com.onelastcut.core.model.JoinKind
import com.onelastcut.core.model.JoinProposal
import com.onelastcut.core.model.Piece
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Um

/**
 * Caller-approved input for the isolated flat rectangular sleeve subset, not permission to cut.
 * Offsets run inward from the named under-edge of the stitch rectangle, from first to last inclusive
 * in 10 mm increments. The caller supplies the allowed section and the JOIN allowance, not shop defaults.
 */
data class ApprovedInnerSleeveSweep(
    val parent: Piece,
    val underEdge: String,
    val firstOffset: Um,
    val lastOffset: Um,
    val allowance: Um,
    val stripId: PieceId,
    val mainId: PieceId,
)

internal val innerSleeveJoin = JoinId("inner_sleeve_piecing")
internal const val JOIN_CANDIDATE_CAP = 32
private const val POSITION_STEP_UM = 10_000L
private const val JOIN_EDGE = "inner_sleeve_join"
private const val JOIN_START = "join_start"
private const val JOIN_END = "join_end"

internal fun prepareInnerSleeveSweep(
    problem: Problem,
    sweep: ApprovedInnerSleeveSweep,
    remainingCandidates: Int,
    limit: Limit,
): List<PreparedJoin> {
    limit.requireRemainingNodes()
    val parent = sweep.parent.frozenDraft()
    val draft = BoundJoinDraft.of(problem, parent)
    val (_, seam, cut) = draft
    verifyReplacementIds(problem, sweep.stripId, sweep.mainId)
    val fromLeft = when (sweep.underEdge) {
        "under_l" -> true
        "under_r" -> false
        else -> throw Refusal("Inner-sleeve sweep requires under_l or under_r")
    }
    val edgeX = if (fromLeft) seam.x0 else seam.x1
    val start = PointUm(Um(edgeX), Um(seam.y0))
    val end = PointUm(Um(edgeX), Um(seam.y1))
    val marks = parent.draftPoints.map { it to it.at.exact() }
    val edgeMarks = marks.filter { (mark, _) -> sweep.underEdge in mark.edges }.map { it.second }
    requireSolver(
        start in edgeMarks && end in edgeMarks && edgeMarks.all { it.x.value == edgeX && seam.contains(it) },
        "Named under-edge does not trace the exact stitch side",
    )
    requireSolver(
        marks.all { (mark, at) ->
            cut.contains(at) && mark.id !in setOf(JOIN_START, JOIN_END) &&
                JOIN_EDGE !in mark.edges
        },
        "Parent draft marks are outside the cut or conflict with the new seam marks",
    )

    val width = seam.x1 - seam.x0
    val first = sweep.firstOffset.value
    val last = sweep.lastOffset.value
    val allowance = sweep.allowance.value
    requireSolver(first in 1 until width && last in first until width, "Inner-sleeve offsets must be inside the seam")
    requireSolver((last - first) % POSITION_STEP_UM == 0L, "Inner-sleeve range must align to 10 mm steps")
    requireSolver(allowance in 1..minOf(first, width - last), "JOIN allowance must stay within the stitch width")
    val count = (last - first) / POSITION_STEP_UM + 1
    requireSolver(count <= remainingCandidates, "Join candidate count exceeds cap")

    return List(count.toInt()) { index ->
        limit.requireRemainingNodes()
        val offset = first + index * POSITION_STEP_UM
        val split = if (fromLeft) edgeX + offset else edgeX - offset
        // Leave old marks on their original section. A mark on the new stitch line needs drafting review.
        requireSolver(marks.none { (_, at) -> at.x.value == split }, "Split intersects an existing draft mark")
        val (leftMarks, rightMarks) = marks.partition { (_, at) -> at.x.value < split }
        val joinMarks = listOf(
            DraftPoint(JOIN_START, PointUm(Um(split), Um(seam.y0)).inDraftFrame(), setOf(JOIN_EDGE), "join.start"),
            DraftPoint(JOIN_END, PointUm(Um(split), Um(seam.y1)).inDraftFrame(), setOf(JOIN_EDGE), "join.end"),
        )
        val left = parent.copy(
            id = if (fromLeft) sweep.stripId else sweep.mainId,
            seamLine = seam.copy(x1 = split).inDraftFrame(),
            cutLine = cut.copy(x1 = split + allowance).inDraftFrame(),
            draftPoints = leftMarks.map { it.first } + joinMarks,
        )
        val right = parent.copy(
            id = if (fromLeft) sweep.mainId else sweep.stripId,
            seamLine = seam.copy(x0 = split).inDraftFrame(),
            cutLine = cut.copy(x0 = split - allowance).inDraftFrame(),
            draftPoints = rightMarks.map { it.first } + joinMarks,
        )
        val proposal = JoinProposal(
            innerSleeveJoin, JoinKind.HIDDEN, parent.id, Um(split),
            if (fromLeft) listOf(left, right) else listOf(right, left), "join.worn.under_sleeve",
        )
        prepareRectangularSplit(problem, draft, proposal, split, sweep.allowance)
    }
}
