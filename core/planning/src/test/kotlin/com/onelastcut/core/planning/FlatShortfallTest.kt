package com.onelastcut.core.planning

import com.onelastcut.core.model.Band
import com.onelastcut.core.model.BorderEdge
import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.ClothEdgeId
import com.onelastcut.core.model.FoldMark
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.LayoutSolver
import com.onelastcut.core.model.LineUm
import com.onelastcut.core.model.Link
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.SolvePiece
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.solver.BitLayoutSolver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking

class FlatShortfallTest {
    private val a = PieceId("a")
    private val b = PieceId("b")
    private val budget = Budget(10_000, 100_000)
    private val conflict = Problem(
        rect(-1, -1, 61, 61), emptyList(), listOf(Um(1), Um(0), Um(1), Um(0)),
        emptyList(), emptyList(), PrintRepeat.Irregular,
        listOf(panel(b), panel(a).copy(turns = setOf(Turn.DEG_0, Turn.DEG_180))),
        Um(1), Um(10), emptyList(),
    )

    @Test
    fun `real solver produces a scoped conflict and preserves exact deletion witnesses`() = runBlocking<Unit> {
        // The two 55-by-55 squares cannot be separated in this 62-by-62 cloth, even before applying guards.
        val result = assertIs<FlatShortfall.Checked>(checkFlatShortfall(conflict, budget, maxProbes = 2))
        assertEquals(conflict, result.baseline.problem)
        assertEquals(Proof.NONE_ANYWHERE, assertIs<Verdict.NoFit>(result.baseline.verdict).basis.proof)
        assertEquals(ShortfallDetection.IrreducibleConflict(setOf(a, b)), result.diagnosis)
        assertEquals(listOf(a, b), result.probes.map { it.problem.pieces.single().id })
        for (probe in result.probes) {
            val id = probe.problem.pieces.single().id
            assertEquals(conflict.copy(pieces = conflict.pieces.filter { it.id == id }), probe.problem)
            val fit = assertIs<Verdict.Fits>(probe.verdict)
            assertEquals(Proof.SAFE_LAYOUT, fit.basis.proof)
            assertEquals(FoldScheme.FLAT, fit.scheme)
            assertEquals(id, fit.layout.placements.single().pieceId)
            val direct = assertIs<Verdict.Fits>(BitLayoutSolver().decide(probe.problem, budget))
            assertEquals(direct.layout, fit.layout)
        }
    }

    @Test
    fun `a real singleton impossibility wins without probing other pieces`() = runBlocking<Unit> {
        val input = conflict.copy(pieces = listOf(panel(b), panel(a).copy(cutLine = rect(0, 0, 85, 85))))
        val result = assertIs<FlatShortfall.Checked>(checkFlatShortfall(input, budget, maxProbes = 1))
        assertEquals(ShortfallDetection.SinglePiece(a), result.diagnosis)
        val probe = result.probes.single()
        assertEquals(listOf(input.pieces.last()), probe.problem.pieces)
        assertIs<Verdict.NoFit>(probe.verdict)
    }

    @Test
    fun `a real off-grid singleton is unknown for the conflict certificate`() = runBlocking<Unit> {
        val input = conflict.copy(pieces = listOf(panel(a).copy(cutLine = rect(7, 7, 62, 62)), panel(b)))
        val result = assertIs<FlatShortfall.Checked>(checkFlatShortfall(input, budget, maxProbes = 2))
        assertIs<Verdict.NoFit>(result.baseline.verdict)
        assertIs<Verdict.Tight>(result.probes.first().verdict)
        assertIs<Verdict.Fits>(result.probes.last().verdict)
        assertEquals(ShortfallDetection.Inconclusive, result.diagnosis)
    }

    @Test
    fun `a real flat fit keeps its witness and spends no probe budget`() = runBlocking<Unit> {
        val input = conflict.copy(pieces = listOf(panel(b)))
        val solver = BitLayoutSolver()
        var actual: Verdict? = null
        val recorder = object : LayoutSolver {
            override suspend fun decide(problem: Problem, budget: Budget): Verdict =
                solver.decide(problem, budget).also { actual = it }
        }
        val result = assertIs<FlatShortfall.Checked>(checkFlatShortfall(input, budget, 0, recorder, TestTimeSource()))
        assertEquals(assertNotNull(actual), result.baseline.verdict)
        assertEquals(b, assertIs<Verdict.Fits>(result.baseline.verdict).layout.placements.single().pieceId)
        assertNull(result.diagnosis)
        assertTrue(result.probes.isEmpty())
    }

    @Test
    fun `retained pieces keep named border constraints and the cloth safety inputs`() = runBlocking<Unit> {
        val edge = ClothEdgeId("bottom")
        val input = conflict.copy(
            bands = listOf(Band(edge, rect(0, -1, 59, 18))),
            pieces = listOf(
                panel(b),
                panel(a).copy(borderEdges = listOf(BorderEdge(LineUm(point(2, 2), point(57, 2)), edge, Um(3)))),
            ),
        )
        val result = assertIs<FlatShortfall.Checked>(checkFlatShortfall(input, budget, 2))
        assertEquals(ShortfallDetection.IrreducibleConflict(setOf(a, b)), result.diagnosis)
        val constrained = result.probes.first()
        assertEquals(input.copy(pieces = listOf(input.pieces.last())), constrained.problem)
        assertEquals(point(0, 0), assertIs<Verdict.Fits>(constrained.verdict).layout.placements.single().at)
    }

    @Test
    fun `caller mutations cannot rewrite the scope of existing proofs`() = runBlocking<Unit> {
        val clothVertices = conflict.cloth.vertices.toMutableList()
        val guards = conflict.edgeGuard.toMutableList()
        val vertices = conflict.pieces.last().cutLine.vertices.toMutableList()
        val turns = conflict.pieces.last().turns.toMutableSet()
        val pieces = conflict.pieces.toMutableList()
        pieces[1] = pieces[1].copy(cutLine = PolygonUm(vertices), turns = turns)
        val input = conflict.copy(cloth = PolygonUm(clothVertices), edgeGuard = guards, pieces = pieces)
        val result = assertIs<FlatShortfall.Checked>(checkFlatShortfall(input, budget, 2))

        clothVertices.clear()
        guards.clear()
        vertices.clear()
        turns.clear()
        pieces.clear()

        assertEquals(conflict, result.baseline.problem)
        assertEquals(conflict.copy(pieces = listOf(conflict.pieces.last())), result.probes.first().problem)
        assertFailsWith<UnsupportedOperationException> { (result.baseline.problem.pieces as MutableList).clear() }
        assertFailsWith<UnsupportedOperationException> { (result.probes as MutableList).clear() }
        val fit = assertIs<Verdict.Fits>(result.probes.first().verdict)
        assertFailsWith<UnsupportedOperationException> { (fit.layout.placements as MutableList).clear() }
    }

    @Test
    fun `scope rejects relations before invoking any solver`() = runBlocking<Unit> {
        val line = LineUm(point(2, 2), point(57, 2))
        val unsupported = listOf(
            conflict.copy(pieces = listOf(panel(a).copy(fold = FoldMark(line, listOf(line))), panel(b))),
            conflict.copy(pieces = listOf(panel(a).copy(pairOf = b), panel(b))),
            conflict.copy(links = listOf(Link.SameTurn(a, b))),
            conflict.copy(pieces = listOf(panel(a), panel(a))),
            conflict.copy(pieces = emptyList()),
        )
        val forbidden = object : LayoutSolver {
            override suspend fun decide(
                problem: Problem,
                budget: Budget,
            ): Verdict = error("Unsupported scope was solved")
        }
        for (input in unsupported) {
            assertIs<FlatShortfall.Unsupported>(checkFlatShortfall(input, budget, 2, forbidden, TestTimeSource()))
        }
    }

    @Test
    fun `elapsed time and consumed nodes are debited from the baseline and every probe`() = runBlocking<Unit> {
        val clock = TestTimeSource()
        val solver = BitLayoutSolver()
        val budgets = mutableListOf<Budget>()
        val verdicts = mutableListOf<Verdict>()
        val recorder = object : LayoutSolver {
            override suspend fun decide(problem: Problem, budget: Budget): Verdict {
                budgets += budget
                val verdict = solver.decide(problem, budget)
                verdicts += verdict
                clock += 10.milliseconds + 1.nanoseconds
                return verdict
            }
        }
        val result = assertIs<FlatShortfall.Checked>(checkFlatShortfall(conflict, budget, 2, recorder, clock))
        assertEquals(ShortfallDetection.IrreducibleConflict(setOf(a, b)), result.diagnosis)
        assertEquals(listOf(10_000L, 9_989L, 9_979L), budgets.map(Budget::millis))
        assertTrue(verdicts.first().basis.nodes > 0)
        assertEquals(
            listOf(
                budget.nodes, budget.nodes - verdicts[0].basis.nodes,
                budget.nodes - verdicts[0].basis.nodes - verdicts[1].basis.nodes,
            ),
            budgets.map(Budget::nodes),
        )
    }

    @Test
    fun `when the baseline spends the node cap no deletion search starts`() = runBlocking<Unit> {
        val solver = BitLayoutSolver()
        val miss = assertIs<Verdict.NoFit>(solver.decide(conflict, budget))
        assertTrue(miss.basis.nodes > 0)
        val result =
            assertIs<FlatShortfall.Checked>(checkFlatShortfall(conflict, budget.copy(nodes = miss.basis.nodes), 2))
        assertEquals(Proof.NONE_ANYWHERE, result.baseline.verdict.basis.proof)
        assertEquals(ShortfallDetection.BudgetExhausted, result.diagnosis)
        assertTrue(result.probes.isEmpty())
    }

    @Test
    fun `a proof at the deadline is not accepted even if the real solver produced it`() = runBlocking<Unit> {
        val clock = TestTimeSource()
        val solver = BitLayoutSolver()
        var calls = 0
        val delayed = object : LayoutSolver {
            override suspend fun decide(problem: Problem, budget: Budget): Verdict {
                val verdict = solver.decide(problem, budget)
                if (++calls == 2) clock += budget.millis.milliseconds
                return verdict
            }
        }
        val result = assertIs<FlatShortfall.Checked>(checkFlatShortfall(conflict, budget, 2, delayed, clock))
        assertEquals(ShortfallDetection.BudgetExhausted, result.diagnosis)
        assertEquals(2, calls)
        assertTrue(result.probes.isEmpty())
    }

    @Test
    fun `unfinished and late baselines do not authorize deletion searches`() = runBlocking<Unit> {
        val countLimited = assertIs<FlatShortfall.Checked>(checkFlatShortfall(conflict, budget.copy(nodes = 1), 2))
        assertIs<Verdict.Unresolved>(countLimited.baseline.verdict)
        assertNull(countLimited.diagnosis)
        assertTrue(countLimited.probes.isEmpty())

        val clock = TestTimeSource()
        val solver = BitLayoutSolver()
        val late = object : LayoutSolver {
            override suspend fun decide(problem: Problem, budget: Budget): Verdict {
                val verdict = assertIs<Verdict.NoFit>(solver.decide(problem, budget))
                clock += budget.millis.milliseconds
                return verdict
            }
        }
        assertEquals(FlatShortfall.BudgetExhausted, checkFlatShortfall(conflict, budget, 2, late, clock))
    }

    @Test
    fun `solver cancellation is propagated, not converted into a diagnosis`() = runBlocking<Unit> {
        val cancelled = object : LayoutSolver {
            override suspend fun decide(problem: Problem, budget: Budget): Verdict = throw CancellationException()
        }
        assertFailsWith<CancellationException> { checkFlatShortfall(conflict, budget, 2, cancelled, TestTimeSource()) }
    }

    private fun panel(id: PieceId) = SolvePiece(id, rect(2, 2, 57, 57), setOf(Turn.DEG_0), emptyList(), null, null)
    private fun point(x: Long, y: Long) = PointUm(Um(x), Um(y))
    private fun rect(x0: Long, y0: Long, x1: Long, y1: Long) = PolygonUm(
        listOf(point(x0, y0), point(x1, y0), point(x1, y1), point(x0, y1)),
    )
}
