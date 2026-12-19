package com.onelastcut.core.planning

import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.FoldMark
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.LineUm
import com.onelastcut.core.model.Link
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.SolvePiece
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.solver.BoundedGridCascade
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class FlatFirstFoldTest {
    @Test
    fun `flat proof precedes folds and is retained when a fold misses`() = runBlocking<Unit> {
        val p = body()
        val preferred = plan(p, setOf(FoldScheme.LENGTHWISE))
        assertIs<Verdict.Fits>(preferred.flat)
        assertEquals(FoldScheme.LENGTHWISE, preferred.fold?.scheme)
        val noCreases = p.pieces.map { it.copy(fold = it.fold!!.copy(onto = emptyList())) }
        val fallback = plan(p.copy(pieces = noCreases), setOf(FoldScheme.LENGTHWISE))
        assertIs<Verdict.Fits>(fallback.flat)
        assertNull(fallback.fold)
        assertEquals(listOf(FoldScheme.LENGTHWISE), fallback.attempts.map { it.scheme })
        val noFit = plan(p.copy(cloth = rect(0, 0, 10, 10)), setOf(FoldScheme.LENGTHWISE))
        assertIs<Verdict.NoFit>(noFit.flat)
        assertTrue(noFit.attempts.isEmpty())
    }

    @Test
    fun `flat projection preserves twin names and equal proper turns`() = runBlocking<Unit> {
        val a = SolvePiece(
            PieceId("a"), rect(0, 0, 10, 10), setOf(Turn.DEG_0, Turn.DEG_180), emptyList(), null, PieceId("b"),
        )
        val b = SolvePiece(PieceId("b"), rect(0, -10, 10, 0), setOf(Turn.DEG_180), emptyList(), null, a.id)
        val p = body().copy(pieces = listOf(a, b), links = listOf(Link.SameTurn(a.id, b.id)))
        val result = plan(p, setOf(FoldScheme.LENGTHWISE))
        val flat = assertIs<Verdict.Fits>(result.flat)
        assertEquals(setOf(a.id, b.id), flat.layout.placements.map { it.pieceId }.toSet())
        assertTrue(flat.layout.placements.all { it.turn == Turn.DEG_180 && !it.mirrored })
        assertEquals(FoldScheme.LENGTHWISE, result.fold?.scheme)
        val reversedOnly = p.copy(pieces = listOf(a.copy(turns = setOf(Turn.DEG_0)), b))
        val incompatible = plan(reversedOnly, setOf(FoldScheme.LENGTHWISE))
        assertIs<Verdict.Unresolved>(incompatible.flat)
        assertTrue(incompatible.attempts.isEmpty())
    }

    @Test
    fun `later same-turn witness survives an incomplete earlier partition`() = runBlocking<Unit> {
        val result = planAfterIncompletePartition(pairProblem())
        val fit = assertIs<Verdict.Fits>(result.flat)
        assertEquals(2, fit.layout.placements.size)
        assertTrue(fit.layout.placements.all { it.turn == Turn.DEG_180 })
        assertIs<Verdict.Unresolved>(result.flatStages.first())
        assertIs<Verdict.Fits>(result.flatStages.last())
    }

    @Test
    fun `later continuous miss cannot decide an incomplete partition union`() = runBlocking<Unit> {
        val result = planAfterIncompletePartition(pairProblem().copy(cloth = rect(0, 0, 5, 5)))
        assertIs<Verdict.Unresolved>(result.flat)
        assertIs<Verdict.Unresolved>(result.flatStages.first())
        assertIs<Verdict.NoFit>(result.flatStages.last())
        assertTrue(result.attempts.isEmpty())
    }

    private suspend fun planAfterIncompletePartition(problem: Problem): FlatFirstFoldPlan {
        val cascade = BoundedGridCascade()
        return planFlatFirstFold(
            problem, setOf(FoldScheme.LENGTHWISE), Um(0), Budget(10_000, 100_000), Budget(10_000, 100_000), null,
        ) { candidate, limit ->
            if (candidate.pieces.all { it.turns == setOf(Turn.DEG_0) }) {
                // Exercise an actual inconclusive cascade without depending on wall-clock timing.
                cascade.decide(candidate, limit.copy(nodes = 0)).let { run ->
                    run.verdict to listOf(run.verdict)
                }
            } else {
                cascade.decide(candidate, limit).let { it.verdict to it.stages }
            }
        }
    }

    private fun pairProblem(): Problem {
        val a = SolvePiece(
            PieceId("a"), rect(0, 0, 10, 10), setOf(Turn.DEG_0, Turn.DEG_180), emptyList(), null, PieceId("b"),
        )
        val b = SolvePiece(a.pairOf!!, rect(0, -10, 10, 0), a.turns, emptyList(), null, a.id)
        return body().copy(pieces = listOf(a, b), links = listOf(Link.SameTurn(a.id, b.id)))
    }

    private suspend fun plan(p: Problem, schemes: Set<FoldScheme>) = planFlatFirstFold(
        p, schemes, Um(0), Budget(10_000, 100_000), Budget(10_000, 100_000),
    )

    private fun body(): Problem {
        val crease = LineUm(point(0, 30), point(100, 30))
        val piece = SolvePiece(
            PieceId("body"), rect(0, -10, 20, 0), setOf(Turn.DEG_0), emptyList(),
            FoldMark(LineUm(point(0, 0), point(20, 0)), listOf(crease)), null,
        )
        return Problem(
            rect(0, 0, 100, 60), emptyList(), List(4) { Um(0) }, emptyList(), emptyList(), PrintRepeat.None,
            listOf(piece), Um(0), mm(10), emptyList(),
        )
    }

    private fun rect(x0: Int, y0: Int, x1: Int, y1: Int) =
        PolygonUm(listOf(point(x0, y0), point(x1, y0), point(x1, y1), point(x0, y1)))

    private fun point(x: Int, y: Int) = PointUm(mm(x), mm(y))
    private fun mm(value: Int) = Um(value * 1_000L)
}
