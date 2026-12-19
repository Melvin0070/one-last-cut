package com.onelastcut.core.solver

import com.onelastcut.core.geometry.TransformResult
import com.onelastcut.core.geometry.TransformUm
import com.onelastcut.core.model.Axis
import com.onelastcut.core.model.JoinId
import com.onelastcut.core.model.JoinKind
import com.onelastcut.core.model.JoinProposal
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Piece
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Polygon
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.SolvePiece
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import java.util.Collections
import kotlin.math.roundToLong

internal class PreparedJoin(
    private val baseline: Problem,
    private val target: SolvePiece,
    private val halves: List<SolvePiece>,
    val proposal: JoinProposal,
) {
    val turns get() = target.turns

    fun problemFor(turn: Turn): Problem = baseline.copy(
        pieces = baseline.pieces.flatMap { piece ->
            if (piece.id == target.id) halves.map { it.copy(turns = setOf(turn)) } else listOf(piece)
        },
    )
}

/** Only a flat, already unfolded rectangular back has enough structure for these independent checks. */
internal fun prepareCentreBack(problem: Problem, option: ApprovedJoinOption): PreparedJoin {
    val parent = option.parent.frozenDraft()
    val proposal = option.proposal
    requireSolver(
        proposal.join == JoinId("cb_seam") && proposal.kind == JoinKind.HIDDEN &&
            proposal.wornKey == "join.worn.centre_back",
        "Unsupported join family or worn label",
    )
    val draft = BoundJoinDraft.of(problem, parent)
    val seam = draft.seam
    val split = proposal.splitAt.value
    requireSolver(split in (seam.x0 + 1) until seam.x1 && split * 2 == seam.x0 + seam.x1, "Not a centre-back split")
    requireSolver(
        draft.cut.x1 - seam.x1 == seam.x0 - draft.cut.x0,
        "Centre-back cut halves must be mirrored in the draft",
    )
    return prepareRectangularSplit(problem, draft, proposal, split)
}

internal fun prepareRectangularSplit(
    problem: Problem,
    draft: BoundJoinDraft,
    candidate: JoinProposal,
    split: Long,
    exactAllowance: Um? = null,
): PreparedJoin {
    val (target, seam, cut) = draft
    requireSolver(candidate.pieces.size == 2, "One join requires two replacement halves")
    // Check the owned value that will be published, not a caller-owned draft that can change afterward.
    val proposal = candidate.copy(pieces = candidate.pieces.map { it.frozenDraft() }.frozenList())
    requireSolver(proposal.splits == target.id && proposal.splitAt.value == split, "Proposal does not match the split")
    requireSolver(split in (seam.x0 + 1) until seam.x1, "Split must be inside the stitch rectangle")
    val halves = proposal.pieces
    requireSolver(halves.size == 2, "One join requires two replacement halves")
    verifyReplacementIds(problem, halves[0].id, halves[1].id)
    halves.forEach { verifyFlatDraft(it, target) }

    val halfSeams = halves.map { DraftRectangle.of(it.seamLine) }
    val leftIndex = halfSeams.indexOf(seam.copy(x1 = split))
    val rightIndex = halfSeams.indexOf(seam.copy(x0 = split))
    requireSolver(leftIndex >= 0 && rightIndex >= 0, "Joined stitch lines must reconstruct the intact panel")
    val leftCut = DraftRectangle.of(halves[leftIndex].cutLine)
    val rightCut = DraftRectangle.of(halves[rightIndex].cutLine)
    requireSolver(
        leftCut.copy(x1 = cut.x1) == cut && rightCut.copy(x0 = cut.x0) == cut &&
            leftCut.x1 in (split + 1)..seam.x1 && rightCut.x0 in seam.x0 until split &&
            leftCut.x1 - split == split - rightCut.x0 &&
            (exactAllowance == null || leftCut.x1 - split == exactAllowance.value),
        "Joined cuts must preserve outer allowances and add equal positive allowance on both seam edges",
    )
    val start = PointUm(Um(split), Um(seam.y0))
    val end = PointUm(Um(split), Um(seam.y1))
    for ((index, half) in halves.withIndex()) {
        val marks = half.draftPoints.filter { it.at.exact() in listOf(start, end) }
        val marksAtStart = marks.filter { it.at.exact() == start }.flatMap { it.edges }.toSet()
        val marksAtEnd = marks.filter { it.at.exact() == end }.flatMap { it.edges }.toSet()
        requireSolver(marksAtStart.intersect(marksAtEnd).isNotEmpty(), "Both seam endpoints need a shared edge mark")
        val halfCut = if (index == leftIndex) leftCut else rightCut
        requireSolver(half.draftPoints.all { halfCut.contains(it.at.exact()) }, "Draft mark is outside its cut half")
    }
    val replacement = halves.mapIndexed { index, half ->
        val halfCut = if (index == leftIndex) leftCut else rightCut
        SolvePiece(half.id, halfCut.inSolverFrame(), target.turns, emptyList(), null, null)
    }
    return PreparedJoin(problem, target, replacement, proposal)
}

internal fun Piece.frozenDraft(): Piece {
    requireSolver(
        seamLine.vertices.size == 4 && cutLine.vertices.size == 4,
        "Only exact rectangular join drafts are supported",
    )
    requireSolver(draftPoints.size <= 128, "Draft point cap")
    requireSolver(turns.size <= Turn.entries.size && borderEdges.isEmpty(), "Unsupported draft turns or borders")
    return copy(
        seamLine = Polygon(seamLine.vertices.frozenList()),
        cutLine = Polygon(cutLine.vertices.frozenList()),
        turns = turns.frozenSet(),
        borderEdges = borderEdges.frozenSet(),
        draftPoints = draftPoints.map {
            requireSolver(it.edges.size <= 2, "Draft point edge cap")
            it.copy(edges = it.edges.frozenSet())
        }.frozenList(),
    )
}

internal fun <T> Collection<T>.frozenList(): List<T> = Collections.unmodifiableList(ArrayList(this))

internal fun <T> Collection<T>.frozenSet(): Set<T> = Collections.unmodifiableSet(LinkedHashSet(this))

internal data class BoundJoinDraft(val target: SolvePiece, val seam: DraftRectangle, val cut: DraftRectangle) {
    companion object {
        fun of(problem: Problem, parent: Piece): BoundJoinDraft {
            val target = problem.pieces.singleOrNull { it.id == parent.id }
                ?: throw Refusal("Join proposal does not identify one intact panel")
            requireSolver(problem.pieces.size < 32, "Joining this panel exceeds the flat piece cap")
            requireSolver(target.borderEdges.isEmpty(), "Border rules on the split panel are unsupported")
            verifyFlatDraft(parent, target)
            val seam = DraftRectangle.of(parent.seamLine)
            val cut = DraftRectangle.of(parent.cutLine)
            requireSolver(cut.contains(seam), "Intact cut does not cover the stitch rectangle")
            requireSolver(
                target.cutLine.sameRectangle(cut.inSolverFrame()),
                "Draft does not match intact solver cut line",
            )
            return BoundJoinDraft(target, seam, cut)
        }
    }
}

internal fun verifyReplacementIds(problem: Problem, first: PieceId, second: PieceId) {
    requireSolver(
        first != second && listOf(first, second).none { id ->
            id.value.isBlank() || problem.pieces.any { it.id == id }
        },
        "Replacement identities must be distinct and fresh",
    )
}

private fun verifyFlatDraft(piece: Piece, target: SolvePiece) {
    requireSolver(
        piece.grain == Axis.Y && piece.turns == target.turns && piece.foldEdge == null &&
            piece.mirrorOf == null && piece.borderEdges.isEmpty() && piece.matchGroup == null,
        "Replacement grain, turn, fold, pair, border or match constraints are unsupported",
    )
    verifyDraftPoints(piece)
}

private fun verifyDraftPoints(piece: Piece) {
    requireSolver(piece.draftPoints.size <= 128, "Draft point cap")
    val ids = mutableSetOf<String>()
    for (mark in piece.draftPoints) {
        requireSolver(
            mark.id.isNotBlank() && ids.add(mark.id) && mark.textKey.isNotBlank() && mark.edges.size <= 2 &&
                mark.edges.none { it.isBlank() },
            "Invalid draft point identity or edge references",
        )
        mark.at.exact()
    }
}

internal data class DraftRectangle(val x0: Long, val y0: Long, val x1: Long, val y1: Long) {
    fun contains(inner: DraftRectangle): Boolean =
        inner.x0 >= x0 && inner.y0 >= y0 && inner.x1 <= x1 && inner.y1 <= y1

    fun contains(point: PointUm) = point.x.value in x0..x1 && point.y.value in y0..y1

    private fun ring() = PolygonUm(
        listOf(
            PointUm(Um(x0), Um(y0)), PointUm(Um(x1), Um(y0)), PointUm(Um(x1), Um(y1)), PointUm(Um(x0), Um(y1)),
        ),
    )

    fun inDraftFrame(): Polygon = Polygon(ring().vertices.map { it.inDraftFrame() })

    // The model's zero turn maps positive drafted y (warp) onto positive solver x.
    fun inSolverFrame(): PolygonUm =
        (TransformUm(Turn.DEG_270).apply(ring()) as TransformResult.Success).value

    companion object {
        fun of(polygon: Polygon): DraftRectangle {
            requireSolver(polygon.vertices.size == 4, "Only exact rectangular join drafts are supported")
            val points = PolygonUm(polygon.vertices.map { it.exact() })
            val box = DraftRectangle(
                points.vertices.minOf { it.x.value }, points.vertices.minOf { it.y.value },
                points.vertices.maxOf { it.x.value }, points.vertices.maxOf { it.y.value },
            )
            requireSolver(box.x0 < box.x1 && box.y0 < box.y1 && points.sameRectangle(box.ring()), "Invalid rectangle")
            return box
        }
    }
}

private fun PolygonUm.sameRectangle(expected: PolygonUm): Boolean =
    vertices.size == 4 && vertices.toSet() == expected.vertices.toSet() &&
        segments().all { (from, to) -> (from.x == to.x) xor (from.y == to.y) }

internal fun PointMm.exact() = PointUm(x.exact(), y.exact())

internal fun PointUm.inDraftFrame() = PointMm(Mm(x.value / 1000.0), Mm(y.value / 1000.0))

private fun Mm.exact(): Um {
    requireSolver(value.isFinite() && value in -COORDINATE_CAP / 1000.0..COORDINATE_CAP / 1000.0, "Draft range")
    val um = (value * 1000).roundToLong()
    requireSolver(um / 1000.0 == value, "Draft is not on whole micrometre coordinates")
    return Um(um)
}
