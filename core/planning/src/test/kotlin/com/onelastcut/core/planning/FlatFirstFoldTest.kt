package com.onelastcut.core.planning

import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.coversWithClearance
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
import com.onelastcut.core.model.Proof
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

    fun `fine grid proof and exact flat fallback survive the planner handoff`() = runBlocking<Unit> {
        val panel = SolvePiece(
            PieceId("panel"), rect(1, 1, 9, 9), setOf(Turn.DEG_0), emptyList(), null, null,
        )
        val input = body().copy(
            cloth = PolygonUm(listOf(at(4_999, 4_999), at(15_001, 4_999), at(15_001, 15_001), at(4_999, 15_001))),
            edgeGuard = List(4) { Um(1) },
            pieces = listOf(panel),
        )
        // This synthetic pocket fits only at (5 mm, 5 mm) on either foreground lattice.
        val result = plan(input, setOf(FoldScheme.LENGTHWISE))
        assertEquals(2, result.flatStages.size)
        val (coarse, fine) = result.flatStages
        assertEquals(Proof.NONE_ON_GRID, assertIs<Verdict.Tight>(coarse).basis.proof)
        assertEquals(mm(10), coarse.basis.grid)
        val fit = assertIs<Verdict.Fits>(result.flat)
        val fineFit = assertIs<Verdict.Fits>(fine)
        assertEquals(fineFit.layout, fit.layout)
        assertEquals(fineFit.basis.copy(nodes = fit.basis.nodes, millis = fit.basis.millis), fit.basis)
        assertEquals(FoldScheme.FLAT, fit.scheme)
        assertEquals(Proof.SAFE_LAYOUT, fit.basis.proof)
        assertEquals(mm(5), fit.basis.grid)
        assertEquals(Um(1), fit.basis.guard)
        assertEquals(input.pieceGap, fit.basis.pieceGap)
        val pose = fit.layout.placements.single()
        assertEquals(panel.id, pose.pieceId)
        assertEquals(Turn.DEG_0, pose.turn)
        assertEquals(point(5, 5), pose.at)
        assertEquals(1, pose.layers)
        assertTrue(!pose.mirrored)
        val replayed = PolygonUm(
            panel.cutLine.vertices.map { at(it.x.value + pose.at.x.value, it.y.value + pose.at.y.value) },
        )
        assertEquals(rect(6, 6, 14, 14), replayed)
        assertTrue(PolygonRegionUm(input.cloth).coversWithClearance(PolygonRegionUm(replayed), Um(1)))
        assertNull(result.fold)
        assertEquals(listOf(FoldScheme.LENGTHWISE), result.attempts.map { it.scheme })
    }

    @Test
    fun `planner never starts a fold without a safe flat witness`() = runBlocking<Unit> {
        val panel = SolvePiece(
            PieceId("panel"), rect(1, 1, 9, 9), setOf(Turn.DEG_0), emptyList(), null, null,
        )
        val input = body().copy(pieces = listOf(panel))
        val allowed = setOf(FoldScheme.LENGTHWISE)
        // The 10 mm pocket has an off-lattice placement, which cannot be promoted to a verified fit.
        val tight = plan(input.copy(cloth = rect(2, 2, 12, 12)), allowed)
        assertEquals(Proof.NONE_ON_GRID, assertIs<Verdict.Tight>(tight.flat).basis.proof)
        assertEquals(listOf(mm(10), mm(5)), tight.flatStages.map { it.basis.grid })
        assertNull(tight.fold)
        assertTrue(tight.attempts.isEmpty())

        val miss = plan(input.copy(cloth = rect(0, 0, 1, 1)), allowed)
        assertEquals(Proof.NONE_ANYWHERE, assertIs<Verdict.NoFit>(miss.flat).basis.proof)
        assertEquals(Proof.NONE_ANYWHERE, miss.flatStages.single().basis.proof)
        assertNull(miss.fold)
        assertTrue(miss.attempts.isEmpty())
    }

    private fun at(x: Long, y: Long) = PointUm(Um(x), Um(y))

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
