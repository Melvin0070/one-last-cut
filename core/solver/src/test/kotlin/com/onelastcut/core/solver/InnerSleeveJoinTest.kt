package com.onelastcut.core.solver

import com.onelastcut.core.model.Axis
import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.DraftPoint
import com.onelastcut.core.model.JoinId
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Piece
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.Polygon
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class InnerSleeveJoinTest {
    private val solver = IntactFirstJoinSolver()
    private val join = JoinId("inner_sleeve_piecing")
    private val turns = setOf(Turn.DEG_0, Turn.DEG_180)
    private val base = problem(
        rect(0, 0, 130_000, 30_000), listOf(rect(3_000, -48_000, 53_000, -4_000)),
        grid = 1_000, gap = 1_000, guard = 1_000,
    ).let { it.copy(pieces = listOf(it.pieces.single().copy(turns = turns))) }
    private val parent = Piece(
        base.pieces.single().id, "sleeve", mmRect(7, 4, 47, 52), mmRect(4, 3, 48, 53),
        null, null, Axis.Y, turns, emptySet(), null, underMarks(7, "under_l"),
    )
    private val sweep = ApprovedInnerSleeveSweep(
        parent, "under_l", Um(10_000), Um(20_000), Um(2_000), PieceId("under-strip"), PieceId("main-sleeve"),
    )

    @Test
    fun `the first position cannot fit but the next fits with exact stitch and cut rectangles`() = runBlocking<Unit> {
        // At +10 the main cut is 33 mm wide. At +20 the cuts are 25 and 23 mm wide.
        val run = solver.decide(base, budget, emptyList(), setOf(join), innerSleeve = sweep)
        val intact = assertIs<Verdict.NoFit>(run.intact)
        assertEquals(Proof.NONE_ANYWHERE, intact.basis.proof)
        val fit = assertIs<Verdict.FitsWithJoin>(run.verdict, run.verdict.toString())
        assertEquals(Proof.SAFE_LAYOUT, fit.basis.proof)
        assertEquals(2, fit.basis.joinsTried)
        assertTrue(fit.basis.nodes > intact.basis.nodes)
        assertEquals(join, fit.join.join)
        assertEquals(Um(27_000), fit.join.splitAt)
        assertEquals("join.worn.under_sleeve", fit.join.wornKey)
        val byId = fit.join.pieces.associateBy { it.id }
        val strip = byId.getValue(sweep.stripId)
        val main = byId.getValue(sweep.mainId)
        assertEquals(mmRect(7, 4, 27, 52), strip.seamLine)
        assertEquals(mmRect(27, 4, 47, 52), main.seamLine)
        assertEquals(mmRect(4, 3, 29, 53), strip.cutLine)
        assertEquals(mmRect(25, 3, 48, 53), main.cutLine)
        assertTrue(strip.draftPoints.containsAll(parent.draftPoints))
        assertEquals(setOf(mmPoint(27, 4), mmPoint(27, 52)), main.draftPoints.map { it.at }.toSet())
        val placements = fit.layout.placements
        assertEquals(setOf(sweep.stripId, sweep.mainId), placements.map { it.pieceId }.toSet())
        assertEquals(listOf(Turn.DEG_0), placements.map { it.turn }.distinct())
        // Validate the returned physical witness directly from hand-derived cut bounds in solver coordinates.
        val boxes = placements.map {
            assertTrue(!it.mirrored && it.layers == 1)
            val x = it.at.x.value
            val y = it.at.y.value
            val (lo, hi) = if (it.pieceId == sweep.stripId) -29_000L to -4_000L else -48_000L to -25_000L
            assertTrue(x + 3_000 >= 1_000 && x + 53_000 <= 129_000)
            assertTrue(y + lo >= 1_000 && y + hi <= 29_000)
            (x + 3_000)..(x + 53_000)
        }.sortedBy { it.first }
        assertTrue(boxes[1].first - boxes[0].last >= 1_000)
    }

    @Test
    fun `sweep detaches inherited marks and turn sets from the original draft`() = runBlocking<Unit> {
        val marks = parent.draftPoints.toMutableList()
        val edges = marks.first().edges.toMutableSet()
        marks[0] = marks.first().copy(edges = edges)
        val mutableTurns = turns.toMutableSet()
        val input = sweep.copy(parent = parent.copy(turns = mutableTurns, draftPoints = marks))
        val run = solver.decide(base, budget, emptyList(), setOf(join), innerSleeve = input)
        val fit = assertIs<Verdict.FitsWithJoin>(run.verdict)
        mutableTurns.clear()
        edges.clear()
        marks.clear()
        val strip = fit.join.pieces.single { it.id == sweep.stripId }
        assertEquals(turns, strip.turns)
        assertTrue(strip.draftPoints.containsAll(parent.draftPoints))
        assertFailsWith<UnsupportedOperationException> { (strip.draftPoints.first().edges as MutableSet).clear() }
        assertFailsWith<UnsupportedOperationException> { (fit.layout.placements as MutableList).clear() }
    }

    @Test
    fun `the right under edge measures inward with independently preserved outer allowances`() = runBlocking<Unit> {
        val right = sweep.copy(parent = parent.copy(draftPoints = underMarks(47, "under_r")), underEdge = "under_r")
        val run = solver.decide(base, budget, emptyList(), setOf(join), innerSleeve = right)
        val fit = assertIs<Verdict.FitsWithJoin>(run.verdict, run.verdict.toString())
        assertEquals(2, fit.basis.joinsTried)
        assertEquals(Um(27_000), fit.join.splitAt)
        val pieces = fit.join.pieces.associateBy { it.id }
        assertEquals(mmRect(25, 3, 48, 53), pieces.getValue(right.stripId).cutLine)
        assertEquals(mmRect(4, 3, 29, 53), pieces.getValue(right.mainId).cutLine)
    }

    @Test
    fun `intact fits win even with malformed ranges and exhaustion is not global no fit`() = runBlocking<Unit> {
        val roomy = base.copy(cloth = rect(0, 0, 130_000, 60_000))
        val intact = solver.decide(roomy, budget, emptyList(), setOf(join), innerSleeve = sweep.copy(allowance = Um(0)))
        assertIs<Verdict.Fits>(intact.verdict)
        assertEquals(0, intact.verdict.basis.joinsTried)
        val firstOnly = sweep.copy(lastOffset = Um(10_000))
        val one = solver.decide(base, budget, emptyList(), setOf(join), innerSleeve = firstOnly)
        assertIs<Verdict.NoFit>(one.intact)
        assertEquals(1, assertIs<Verdict.Unresolved>(one.verdict).basis.joinsTried)
        assertTrue(one.verdict.reason.contains("catalogue"))
    }

    @Test
    fun `detached geometry wrong edge invalid ranges and identities are refused`() = runBlocking<Unit> {
        val invalid = listOf(
            sweep.copy(parent = parent.copy(cutLine = mmRect(5, 3, 48, 53))),
            sweep.copy(underEdge = "under_r"),
            sweep.copy(parent = parent.copy(draftPoints = underMarks(8, "under_l"))),
            sweep.copy(parent = parent.copy(seamLine = Polygon(parent.seamLine.vertices.dropLast(1)))),
            sweep.copy(parent = parent.copy(draftPoints = parent.draftPoints + underMarks(47, "under_r").first())),
            sweep.copy(parent = parent.copy(matchGroup = "print")),
            sweep.copy(parent = parent.copy(mirrorOf = PieceId("other"))),
            sweep.copy(lastOffset = Um(21_000)),
            sweep.copy(firstOffset = Um(-10_000)),
            sweep.copy(lastOffset = Um(Long.MAX_VALUE)),
            sweep.copy(lastOffset = Um(40_000)),
            sweep.copy(allowance = Um(11_000)),
            sweep.copy(mainId = sweep.stripId),
            sweep.copy(mainId = parent.id),
        )
        for (candidate in invalid) {
            val run = solver.decide(base, budget, emptyList(), setOf(join), innerSleeve = candidate)
            assertIs<Verdict.NoFit>(run.intact)
            assertEquals(0, assertIs<Verdict.Unresolved>(run.verdict, candidate.toString()).basis.joinsTried)
        }
    }

    @Test
    fun `a representable range with more than 32 positions is rejected before search`() = runBlocking<Unit> {
        val wide = parent.copy(seamLine = mmRect(7, 4, 407, 52), cutLine = mmRect(4, 3, 408, 53))
        val panel = base.pieces.single().copy(cutLine = rect(3_000, -408_000, 53_000, -4_000))
        val input = base.copy(pieces = listOf(panel))
        val run = solver.decide(
            input, budget, emptyList(), setOf(join), innerSleeve = sweep.copy(parent = wide, lastOffset = Um(330_000)),
        )
        assertIs<Verdict.NoFit>(run.intact)
        val refusal = assertIs<Verdict.Unresolved>(run.verdict)
        assertEquals(0, refusal.basis.joinsTried)
        assertTrue(refusal.reason.contains("candidate count exceeds cap"))
    }

    @Test
    fun `unsupported constraints refuse and all positions share one budget`() = runBlocking<Unit> {
        val paired = base.copy(pieces = listOf(base.pieces.single().copy(pairOf = PieceId("other"))))
        for (input in listOf(base.copy(repeat = PrintRepeat.Irregular), paired)) {
            val run = solver.decide(input, budget, emptyList(), setOf(join), innerSleeve = sweep)
            assertEquals(0, assertIs<Verdict.Unresolved>(run.verdict).basis.joinsTried)
        }
        val disallowed = solver.decide(base, budget, emptyList(), emptySet(), innerSleeve = sweep)
        assertEquals(0, assertIs<Verdict.Unresolved>(disallowed.verdict).basis.joinsTried)
        val complete = solver.decide(base, budget, emptyList(), setOf(join), innerSleeve = sweep)
        val fit = assertIs<Verdict.FitsWithJoin>(complete.verdict)
        val cap = fit.basis.nodes - 1
        val capped = solver.decide(base, Budget(budget.millis, cap), emptyList(), setOf(join), innerSleeve = sweep)
        assertIs<Verdict.NoFit>(capped.intact)
        assertEquals(cap, assertIs<Verdict.Unresolved>(capped.verdict).basis.nodes)
    }

    private fun underMarks(x: Int, edge: String) = listOf(
        DraftPoint("under-hem", mmPoint(x, 4), setOf(edge), "draft.under.hem"),
        DraftPoint("under-top", mmPoint(x, 52), setOf(edge), "draft.under.top"),
    )

    private fun mmRect(x0: Int, y0: Int, x1: Int, y1: Int) = Polygon(
        listOf(mmPoint(x0, y0), mmPoint(x1, y0), mmPoint(x1, y1), mmPoint(x0, y1)),
    )

    private fun mmPoint(x: Int, y: Int) = PointMm(Mm(x.toDouble()), Mm(y.toDouble()))
}
