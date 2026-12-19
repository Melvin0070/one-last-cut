package com.onelastcut.core.solver

import com.onelastcut.core.model.Band
import com.onelastcut.core.model.BorderEdge
import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.ClothEdgeId
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.Layout
import com.onelastcut.core.model.LineUm
import com.onelastcut.core.model.Placement
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.runBlocking

/** Authored geometry with interval proofs, not executed P6 paper cases or a measured key. */
class AuthoredRuleRegressionTest {
    private val solver = BitLayoutSolver()
    private val bandId = ClothEdgeId("hem-border")

    private fun hemProblem(guard: Long): Problem {
        val base =
            problem(rect(0, 0, 45_000, 35_000), listOf(rect(1_000, 6_000, 9_000, 14_000)), grid = 5_000, guard = guard)
        val hem = BorderEdge(LineUm(point(1_000, 6_000), point(9_000, 6_000)), bandId, Um(6_000))
        // Depth fixes dy=0. The band spans exactly the hem width, so both ends force dx=10,000.
        return base.copy(
            bands = listOf(Band(bandId, rect(11_000, 0, 19_000, 16_000))),
            pieces = listOf(base.pieces.single().copy(borderEdges = listOf(hem))),
        )
    }

    @Test
    fun `the named hem can pass five mm guard but not ten mm`() = runBlocking<Unit> {
        val five = hemProblem(5_000)
        // The fixed panel occupies closed cells in [10,000,20,000] x [5,000,15,000].
        // The bottom row meets the 5 mm guard at equality; the actual hem is only 6 mm in.
        assertHemFit(five, solver.decide(five, budget), clearance = 1_000)
        val ten = hemProblem(10_000)
        // Without a border constraint, (10,000,5,000) keeps every occupied cell at least 10 mm in.
        val plain = ten.copy(pieces = listOf(ten.pieces.single().copy(borderEdges = emptyList())))
        assertEquals(Proof.SAFE_LAYOUT, assertIs<Verdict.Fits>(solver.decide(plain, budget)).basis.proof)
        assertEquals(GridOutcome.Exhausted, exactGrid(ten, budget))
        assertTight(solver.decide(ten, budget), guard = 10_000)
    }

    @Test
    fun `pre grown flaw distinguishes a clear cell a touching cell and true overlap`() = runBlocking<Unit> {
        val base = hemProblem(5_000)
        fun withFlaw(left: Long) = base.copy(flaws = listOf(rect(left, 11_000, 24_000, 15_000)))

        // With 1 µm outside the occupied cells, the flaw is already clear; do not grow it again.
        val clear = withFlaw(20_001)
        assertHemFit(clear, solver.decide(clear, budget), clearance = 0)

        // Actual panel ends at x=19,000. A cell ends at x=20,000 and strict cell contact blocks it.
        val cellContact = withFlaw(20_000)
        assertEquals(GridOutcome.Found, exactGrid(cellContact, budget))
        assertTight(solver.decide(cellContact, budget), guard = 5_000)

        // The exact rule permits shared boundaries, not positive-area overlap even by 1 µm.
        val cutContact = withFlaw(19_000)
        assertEquals(GridOutcome.Found, exactGrid(cutContact, budget))
        assertTight(solver.decide(cutContact, budget), guard = 5_000)
        val overlap = withFlaw(18_999)
        assertEquals(GridOutcome.Exhausted, exactGrid(overlap, budget))
        assertTight(solver.decide(overlap, budget), guard = 5_000)
    }

    @Test
    fun `a central grown flaw proves no fit even between grid anchors`() = runBlocking<Unit> {
        val base =
            problem(rect(0, 0, 45_000, 45_000), listOf(rect(6_000, 6_000, 39_000, 39_000)), grid = 5_000, guard = 5_000)
        val fit = assertIs<Verdict.Fits>(solver.decide(base, budget))
        assertEquals(Proof.SAFE_LAYOUT, fit.basis.proof)
        assertEquals(point(0, 0), fit.layout.placements.single().at)
        // Containment alone forces both translations into [-6,000,6,000], so every placement
        // covers [12,000,33,000] on both axes, including the flaw below.
        val blocked = base.copy(flaws = listOf(rect(20_000, 20_000, 25_000, 25_000)))
        val miss = assertIs<Verdict.NoFit>(solver.decide(blocked, budget))
        assertEquals(Proof.NONE_ANYWHERE, miss.basis.proof)
    }

    @Test
    fun `unknown band and exhausted budgets remain incomplete rather than a grid miss`() = runBlocking<Unit> {
        val ten = hemProblem(10_000)
        val unknown = hemProblem(5_000).copy(bands = emptyList())
        val refused = assertIs<Verdict.Unresolved>(solver.decide(unknown, budget))
        assertEquals(Proof.INCOMPLETE, refused.basis.proof)
        assertContains(refused.reason, "Unknown border band")

        val timedOut = assertIs<Verdict.Unresolved>(solver.decide(ten, Budget(0, budget.nodes)))
        assertEquals(Proof.INCOMPLETE, timedOut.basis.proof)
        assertContains(timedOut.reason, "Time budget exhausted")

        // One node lets the empty cautious search finish, but cannot pay for the generous search.
        val capped = assertIs<Verdict.Unresolved>(solver.decide(ten, Budget(budget.millis, 1)))
        assertEquals(Proof.INCOMPLETE, capped.basis.proof)
        assertContains(capped.reason, "Node budget exhausted")
        assertEquals(1L, capped.basis.nodes)
        assertTight(solver.decide(ten, budget), guard = 10_000)
    }

    private fun assertHemFit(input: Problem, verdict: Verdict, clearance: Long) {
        val fit = assertIs<Verdict.Fits>(verdict)
        assertEquals(Proof.SAFE_LAYOUT, fit.basis.proof)
        assertEquals(Um(5_000), fit.basis.guard)
        assertEquals(FoldScheme.FLAT, fit.scheme)
        assertEquals(Um(clearance), fit.minClearance)
        val placement = Placement(input.pieces.single().id, Turn.DEG_0, false, point(10_000, 0), 1)
        assertEquals(Layout(listOf(placement), emptyList(), null), fit.layout)
    }

    private fun assertTight(verdict: Verdict, guard: Long) {
        val tight = assertIs<Verdict.Tight>(verdict)
        assertEquals(Proof.NONE_ON_GRID, tight.basis.proof)
        assertEquals(Um(guard), tight.basis.guard)
    }
}
