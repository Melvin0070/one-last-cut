package com.onelastcut.core.solver

import com.onelastcut.core.model.Budget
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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.runBlocking

class BitLayoutSolverTest {
    @Test
    fun `pair gap must not consume unary cloth at positive guard equality`() = runBlocking<Unit> {
        val p = problem(rect(0, 0, 42, 42), listOf(rect(0, 0, 40, 40)), gap = 30, guard = 1)
        // The only continuous placement is (1,1). No lattice anchor can meet the guard.
        assertEquals(GridOutcome.Exhausted, exactGrid(p, budget))
        assertIs<Verdict.Tight>(BitLayoutSolver().decide(p, budget))
        val onGrid = problem(rect(-1, -1, 41, 41), listOf(rect(0, 0, 40, 40)), gap = 30, guard = 1)
        assertEquals(GridOutcome.Found, exactGrid(onGrid, budget))
        assertIs<Verdict.Tight>(BitLayoutSolver().decide(onGrid, budget))
    }

    @Test
    fun `two guarded panels can meet the pair gap off grid without margin at outer edges`() = runBlocking<Unit> {
        val p = problem(rect(0, 0, 102, 42), List(2) { rect(0, 0, 40, 40) }, gap = 20, guard = 1)
        // The real cut lines at (1,1) and (61,1) meet the guard and exactly 20 µm pair clearance.
        assertEquals(GridOutcome.Exhausted, exactGrid(p, budget))
        assertIs<Verdict.Tight>(BitLayoutSolver().decide(p, budget))
        assertIs<Verdict.Tight>(BitLayoutSolver(push = false).decide(p, budget))
    }

    @Test
    fun `empty inner masks keep a finite off grid translation domain`() = runBlocking<Unit> {
        val p = problem(rect(103, -57, 105, -55), listOf(rect(-24, 32, -22, 34)), grid = 9)
        // Translation (127,-89) fits exactly, yet neither coordinate is on the lattice.
        assertEquals(GridOutcome.Exhausted, exactGrid(p, budget))
        assertIs<Verdict.Tight>(BitLayoutSolver().decide(p, budget))
    }

    @Test
    fun `cautious records only independently verified fits and is deterministic`() = runBlocking<Unit> {
        val p = problem(rect(-1, -1, 41, 21), List(2) { rect(2, 2, 8, 8) }, gap = 2, guard = 1)
        val solver = BitLayoutSolver()
        val fit = assertIs<Verdict.Fits>(solver.decide(p, budget))
        assertEquals(Proof.SAFE_LAYOUT, fit.basis.proof)
        assertEquals(listOf(point(0, 0), point(10, 0)), fit.layout.placements.map { it.at })
        assertEquals(fit.layout, assertIs<Verdict.Fits>(solver.decide(p, budget)).layout)
        assertEquals(GridOutcome.Found, exactGrid(p, budget))
        val tooClose = problem(rect(0, 0, 19, 9), List(2) { rect(0, 0, 9, 9) }, gap = 2)
        assertEquals(GridOutcome.Exhausted, exactGrid(tooClose, budget))
        assertIs<Verdict.Tight>(solver.decide(tooClose, budget))
    }

    @Test
    fun `generous mask collisions can prove impossibility with each piece feasible alone`() = runBlocking<Unit> {
        val p = problem(rect(0, 0, 60, 60), List(2) { rect(0, 0, 55, 55) })
        val miss = assertIs<Verdict.NoFit>(BitLayoutSolver().decide(p, budget))
        assertEquals(Proof.NONE_ANYWHERE, miss.basis.proof)
        assertEquals(GridOutcome.Exhausted, exactGrid(p, budget))
    }

    @Test
    fun `guard holes and already grown flaws are verified at exact grid anchors`() = runBlocking<Unit> {
        val base = problem(rect(-1, -1, 31, 11), listOf(rect(2, 2, 8, 8)), guard = 1)
        val p = base.copy(
            holes = listOf(rect(1, 1, 9, 9)),
            edgeGuard = List(8) { Um(1) },
            flaws = listOf(rect(11, 1, 19, 9)),
        )
        val fit = assertIs<Verdict.Fits>(BitLayoutSolver().decide(p, budget))
        assertEquals(point(20, 0), fit.layout.placements.single().at)
    }

    @Test
    fun `unsupported malformed capped or interrupted work never becomes a proof`() = runBlocking<Unit> {
        val solver = BitLayoutSolver()
        val p = problem(rect(0, 0, 60, 60), List(2) { rect(0, 0, 55, 55) })
        val a = p.pieces[0].id
        val b = p.pieces[1].id
        val invalid = listOf(
            p.copy(links = listOf(Link.RigidGroup(setOf(a, b)))),
            p.copy(edgeGuard = emptyList()),
            p.copy(edgeGuard = listOf(Um(1), Um(0), Um(-1), Um(0))),
            p.copy(grid = Um(0)),
            p.copy(pieceGap = Um(-1)),
            p.copy(pieces = listOf(p.pieces[0], p.pieces[1].copy(id = a))),
            p.copy(cloth = PolygonUm(listOf(point(0, 0), point(60, 60), point(0, 60), point(60, 0)))),
            p.copy(cloth = rect(0, 0, 100_000, 100_000)),
        )
        for (candidate in invalid) {
            assertEquals(Proof.INCOMPLETE, assertIs<Verdict.Unresolved>(solver.decide(candidate, budget)).basis.proof)
        }
        assertIs<Verdict.Unresolved>(solver.decide(p, Budget(10_000, 1)))
        assertIs<Verdict.Unresolved>(solver.decide(p, Budget(0, 10_000)))
    }
}

internal val budget = Budget(10_000, 100_000)
internal fun point(x: Long, y: Long) = PointUm(Um(x), Um(y))
internal fun rect(x0: Long, y0: Long, x1: Long, y1: Long) = PolygonUm(
    listOf(point(x0, y0), point(x1, y0), point(x1, y1), point(x0, y1)),
)

internal fun problem(cloth: PolygonUm, pieces: List<PolygonUm>, grid: Long = 10, gap: Long = 0, guard: Long = 0) =
    Problem(
        cloth, emptyList(), List(cloth.vertices.size) { Um(guard) }, emptyList(), emptyList(), PrintRepeat.None,
        pieces.mapIndexed { i, ring -> SolvePiece(PieceId("p$i"), ring, setOf(Turn.DEG_0), emptyList(), null, null) },
        Um(gap), Um(grid), emptyList(),
    )
