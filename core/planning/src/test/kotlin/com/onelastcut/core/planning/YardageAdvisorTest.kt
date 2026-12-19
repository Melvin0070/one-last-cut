package com.onelastcut.core.planning

import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.LayoutSolver
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.SearchBasis
import com.onelastcut.core.model.SolvePiece
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.solver.BitLayoutSolver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class YardageAdvisorTest {
    private val budget = YardageBudget(20_000, Budget(5_000, 200_000))

    private fun rect(w: Long, h: Long) = PolygonUm(
        listOf(PointUm(Um(0), Um(0)), PointUm(Um(w), Um(0)), PointUm(Um(w), Um(h)), PointUm(Um(0), Um(h))),
    )

    private fun pieces(vararg sizes: Pair<Long, Long>) = Problem(
        rect(1, 1), emptyList(), List(4) { Um(0) }, emptyList(), emptyList(), PrintRepeat.None,
        sizes.mapIndexed { i, (w, h) ->
            SolvePiece(PieceId("p$i"), rect(w, h), setOf(Turn.DEG_0), emptyList(), null, null)
        },
        Um(0), Um(10), emptyList(),
    )

    private fun question(problem: Problem, width: Long, shortest: Long, longest: Long, step: Long = 10) =
        YardageQuestion(problem, Um(width), Um(0), Um(shortest), Um(longest), Um(step))

    @Test
    fun `real solver answer is the shortest step it shows fitting`() = runBlocking<Unit> {
        // Two 100 x 40 panels on a 100 wide cloth: no cloth under one panel length can hold them.
        val problem = pieces(100L to 40L, 100L to 40L)
        val advice = adviseYardage(question(problem, 100, 50, 400, step = 50), BitLayoutSolver(), budget)
        val shortest = assertIs<YardageAdvice.Shortest>(advice)
        assertTrue(shortest.length.value >= 100)
        assertIs<Verdict.Fits>(shortest.fit)
        val shorter = Um(shortest.length.value - 50)
        val below = BitLayoutSolver().decide(clothOf(problem, shorter.value, 100), budget.perSolve)
        assertTrue(below !is Verdict.Fits && below !is Verdict.FitsWithJoin)
        assertEquals(below is Verdict.NoFit, shortest.shorterRuledOut)
    }

    @Test
    fun `a layout the grid cannot settle at the longest length is not decided, never no fit`() = runBlocking<Unit> {
        // Two 40 wide panels exactly fill a 80 wide cloth: the cautious grid cannot show contact fits.
        val question = question(pieces(100L to 40L, 100L to 40L), 80, 100, 200, step = 100)
        val advice = adviseYardage(question, BitLayoutSolver(), budget)
        assertIs<YardageAdvice.Unresolved>(advice)
    }

    private fun clothOf(problem: Problem, length: Long, width: Long) = problem.copy(cloth = rect(length, width))

    @Test
    fun `a piece wider than the cloth is a proven miss at every length`() = runBlocking<Unit> {
        val advice = adviseYardage(question(pieces(50L to 90L), 80, 10, 400), BitLayoutSolver(), budget)
        assertIs<YardageAdvice.NoneUpTo>(advice)
    }

    @Test
    fun `fitting at the shortest asked length claims nothing about shorter cloth`() = runBlocking<Unit> {
        val advice = adviseYardage(question(pieces(50L to 40L), 80, 200, 400), BitLayoutSolver(), budget)
        val shortest = assertIs<YardageAdvice.Shortest>(advice)
        assertEquals(Um(200), shortest.length)
        assertFalse(shortest.shorterRuledOut)
    }

    @Test
    fun `a too tight probe moves the bound without claiming proof`() = runBlocking<Unit> {
        val solver = scripted { length -> if (length >= 150) fits() else tight() }
        val advice = adviseYardage(question(pieces(10L to 10L), 80, 10, 400), solver, budget)
        val shortest = assertIs<YardageAdvice.Shortest>(advice)
        assertEquals(Um(150), shortest.length)
        assertFalse(shortest.shorterRuledOut)
    }

    @Test
    fun `an undecided probe stops with the best known length and no guess`() = runBlocking<Unit> {
        val solver = scripted { length -> if (length >= 300) fits() else unresolved() }
        val advice = adviseYardage(question(pieces(10L to 10L), 80, 10, 400), solver, budget)
        val stopped = assertIs<YardageAdvice.Unresolved>(advice)
        assertEquals(Um(400), stopped.fitsAt)
    }

    @Test
    fun `undecided or tight at the longest length is never reported as no fit`() = runBlocking<Unit> {
        for (verdict in listOf(tight(), unresolved())) {
            val advice = adviseYardage(question(pieces(10L to 10L), 80, 10, 400), scripted { verdict }, budget)
            assertNull(assertIs<YardageAdvice.Unresolved>(advice).fitsAt)
        }
    }

    @Test
    fun `the solve budget is bounded`() = runBlocking<Unit> {
        var calls = 0
        val solver = scripted { length ->
            calls++
            if (length >= 3_000) fits() else Verdict.NoFit(basis(Proof.NONE_ANYWHERE), emptyList())
        }
        val advice = adviseYardage(
            question(pieces(10L to 10L), 80, 10, 100_000), solver, budget.copy(maxSolves = 3),
        )
        assertEquals(3, calls)
        assertIs<YardageAdvice.Unresolved>(advice)
    }

    @Test
    fun `invalid questions and real cloth obstructions are refused`() = runBlocking<Unit> {
        val p = pieces(10L to 10L)
        val bad = listOf(
            question(p, 0, 10, 100),
            question(p, 80, 100, 10),
            question(p, 80, 10, 100, step = 0),
            question(p.copy(flaws = listOf(rect(5, 5))), 80, 10, 100),
            question(p.copy(pieces = emptyList()), 80, 10, 100),
        )
        for (q in bad) assertIs<YardageAdvice.Unresolved>(adviseYardage(q, BitLayoutSolver(), budget))
    }

    private fun basis(proof: Proof) = SearchBasis(Um(10), setOf(Turn.DEG_0), Um(0), Um(0), proof, 0, 0, 0)
    private fun fits() = Verdict.Fits(
        com.onelastcut.core.model.Layout(emptyList(), emptyList(), null),
        com.onelastcut.core.model.FoldScheme.FLAT, Um(0), null, basis(Proof.SAFE_LAYOUT),
    )
    private fun tight() = Verdict.Tight(basis(Proof.NONE_ON_GRID), emptyList())
    private fun unresolved() = Verdict.Unresolved(basis(Proof.INCOMPLETE), "budget")

    private fun scripted(answer: (Long) -> Verdict) = object : LayoutSolver {
        override suspend fun decide(problem: Problem, budget: Budget): Verdict =
            answer(problem.cloth.vertices.maxOf { it.x.value })
    }
}
