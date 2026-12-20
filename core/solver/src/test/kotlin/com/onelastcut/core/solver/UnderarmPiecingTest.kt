package com.onelastcut.core.solver

import com.onelastcut.core.model.Axis
import com.onelastcut.core.model.DraftPoint
import com.onelastcut.core.model.JoinId
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Piece
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.Polygon
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class UnderarmPiecingTest {
    private val solver = IntactFirstJoinSolver()
    private val join = JoinId("underarm_piecing")

    // Draft: stitch 30..70 x 4..52 mm, cut 0..72 x 3..53 mm, so a 30 mm left side inlay and 2 mm on the right.
    // In the solver frame draft x becomes -y, so the panel needs 72 mm of cloth height.
    private val base = problem(
        rect(0, 0, 130_000, 60_000), listOf(rect(3_000, -72_000, 53_000, 0)),
        grid = 1_000, gap = 1_000, guard = 1_000,
    )
    private val parent = Piece(
        base.pieces.single().id, "back", mmRect(30, 4, 70, 52), mmRect(0, 3, 72, 53),
        null, null, Axis.Y, setOf(Turn.DEG_0), emptySet(), null, sideMarks(30, "side_l"),
    )
    private val piecing = ApprovedUnderarmPiecing(
        parent, "side_l", Um(10_000), Um(20_000), Um(2_000), PieceId("side-strip"), PieceId("main-back"),
    )

    @Test
    fun `intact fails and the first join position fits with allowance on both sides of the seam`() =
        runBlocking<Unit> {
            val run = solver.decide(base, budget, emptyList(), setOf(join), underarm = piecing)
            val intact = assertIs<Verdict.NoFit>(run.intact)
            assertEquals(Proof.NONE_ANYWHERE, intact.basis.proof)
            val fit = assertIs<Verdict.FitsWithJoin>(run.verdict, run.verdict.toString())
            assertEquals(Proof.SAFE_LAYOUT, fit.basis.proof)
            assertEquals(1, fit.basis.joinsTried)
            assertEquals(join, fit.join.join)
            assertEquals("join.worn.side_inlay", fit.join.wornKey)
            assertEquals(Um(20_000), fit.join.splitAt)
            val byId = fit.join.pieces.associateBy { it.id }
            val main = byId.getValue(piecing.mainId)
            val strip = byId.getValue(piecing.stripId)
            // The stitch rectangle is untouched; only inlay moves to the strip.
            assertEquals(parent.seamLine, main.seamLine)
            assertEquals(mmRect(18, 3, 72, 53), main.cutLine)
            assertEquals(mmRect(0, 3, 22, 53), strip.cutLine)
            assertTrue(main.draftPoints.containsAll(parent.draftPoints))
            assertEquals(setOf(mmPoint(20, 4), mmPoint(20, 52)), strip.draftPoints.map { it.at }.toSet())
            assertEquals(setOf(piecing.stripId, piecing.mainId), fit.layout.placements.map { it.pieceId }.toSet())
        }

    @Test
    fun `right side piecing mirrors the split`() = runBlocking<Unit> {
        val mirrored = parent.copy(seamLine = mmRect(2, 4, 42, 52), draftPoints = sideMarks(42, "side_r"))
        val right = piecing.copy(parent = mirrored, sideEdge = "side_r")
        val run = solver.decide(base, budget, emptyList(), setOf(join), underarm = right)
        val fit = assertIs<Verdict.FitsWithJoin>(run.verdict, run.verdict.toString())
        assertEquals(Um(52_000), fit.join.splitAt)
        val byId = fit.join.pieces.associateBy { it.id }
        assertEquals(mmRect(0, 3, 54, 53), byId.getValue(right.mainId).cutLine)
        assertEquals(mmRect(50, 3, 72, 53), byId.getValue(right.stripId).cutLine)
    }

    @Test
    fun `intact fit never returns a join`() = runBlocking<Unit> {
        val roomy = base.copy(cloth = rect(0, 0, 130_000, 80_000))
        val run = solver.decide(roomy, budget, emptyList(), setOf(join), underarm = piecing)
        assertIs<Verdict.Fits>(run.verdict)
        assertEquals(0, run.verdict.basis.joinsTried)
    }

    @Test
    fun `every position failing is unresolved, never a global no fit`() = runBlocking<Unit> {
        val narrow = base.copy(cloth = rect(0, 0, 130_000, 50_000))
        val run = solver.decide(narrow, budget, emptyList(), setOf(join), underarm = piecing)
        assertIs<Verdict.NoFit>(run.intact)
        val unresolved = assertIs<Verdict.Unresolved>(run.verdict)
        assertEquals(2, unresolved.basis.joinsTried)
        assertEquals(Proof.INCOMPLETE, unresolved.basis.proof)
    }

    @Test
    fun `unapproved family, wrong edge, bad ranges and identities are refused before search`() = runBlocking<Unit> {
        val disallowed = solver.decide(base, budget, emptyList(), emptySet(), underarm = piecing)
        assertEquals(0, assertIs<Verdict.Unresolved>(disallowed.verdict).basis.joinsTried)
        val invalid = listOf(
            piecing.copy(sideEdge = "side_r"),
            piecing.copy(sideEdge = "under_l"),
            piecing.copy(parent = parent.copy(draftPoints = sideMarks(31, "side_l"))),
            piecing.copy(allowance = Um(0)),
            piecing.copy(firstOffset = Um(1_000)),
            piecing.copy(lastOffset = Um(30_000)),
            piecing.copy(lastOffset = Um(15_000)),
            piecing.copy(mainId = piecing.stripId),
            piecing.copy(mainId = parent.id),
            piecing.copy(parent = parent.copy(matchGroup = "print")),
        )
        for (candidate in invalid) {
            val run = solver.decide(base, budget, emptyList(), setOf(join), underarm = candidate)
            assertIs<Verdict.NoFit>(run.intact)
            assertEquals(0, assertIs<Verdict.Unresolved>(run.verdict, candidate.toString()).basis.joinsTried)
        }
    }

    private fun sideMarks(x: Int, edge: String) = listOf(
        DraftPoint("side-hem", mmPoint(x, 4), setOf(edge), "draft.side.hem"),
        DraftPoint("side-top", mmPoint(x, 52), setOf(edge), "draft.side.top"),
    )

    private fun mmRect(x0: Int, y0: Int, x1: Int, y1: Int) = Polygon(
        listOf(mmPoint(x0, y0), mmPoint(x1, y0), mmPoint(x1, y1), mmPoint(x0, y1)),
    )

    private fun mmPoint(x: Int, y: Int) = PointMm(Mm(x.toDouble()), Mm(y.toDouble()))
}
