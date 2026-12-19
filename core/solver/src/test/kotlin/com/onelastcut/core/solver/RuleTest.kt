package com.onelastcut.core.solver

import com.onelastcut.core.model.Band
import com.onelastcut.core.model.BorderEdge
import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.ClothEdgeId
import com.onelastcut.core.model.LineUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.runBlocking

class RuleTest {
    private val solver = BitLayoutSolver()

    @Test
    fun `border endpoints inside do not excuse a hem crossing a notch`() = runBlocking<Unit> {
        val p = problem(rect(-1, -1, 31, 31), listOf(rect(2, 2, 28, 8)))
        val id = ClothEdgeId("bottom")
        val notched = PolygonUm(
            listOf(
                point(1, -1), point(29, -1), point(29, 20), point(16, 20),
                point(16, 5), point(14, 5), point(14, 20), point(1, 20),
            ),
        )
        val rule = BorderEdge(LineUm(point(2, 2), point(28, 2)), id, Um(13))
        val constrained = p.copy(
            bands = listOf(Band(id, notched)),
            pieces = listOf(p.pieces.single().copy(borderEdges = listOf(rule))),
        )
        assertIs<Verdict.Fits>(solver.decide(p, budget))
        assertEquals(GridOutcome.Exhausted, exactGrid(constrained, budget))
        assertIs<Verdict.Tight>(solver.decide(constrained, budget))
    }

    @Test
    fun `segment guard compares exact projected distance including equality`() {
        val sloped = LineUm(point(0, 0), point(12, 16))
        val parallel = LineUm(point(-1, 7), point(2, 11))
        assertEquals(true, sloped.clears(parallel, 5))
        assertEquals(false, sloped.clears(parallel, 6))
    }

    @Test
    fun `one way grain forbids cross grain even when a quarter turn would fit`() = runBlocking<Unit> {
        val p = problem(rect(-21, -1, 11, 41), listOf(rect(2, 2, 38, 8)))
        val piece = p.pieces.single()
        assertIs<Verdict.NoFit>(solver.decide(p, budget))
        val allowed = p.copy(pieces = listOf(piece.copy(turns = setOf(Turn.DEG_90))))
        val fit = assertIs<Verdict.Fits>(solver.decide(allowed, budget))
        assertEquals(Turn.DEG_90, fit.layout.placements.single().turn)
    }

    @Test
    fun `a hole or grown flaw independently blocks an otherwise fitting panel`() = runBlocking<Unit> {
        val p = problem(rect(-1, -1, 61, 61), listOf(rect(2, 2, 56, 56)))
        val obstacle = rect(20, 20, 40, 40)
        assertIs<Verdict.Fits>(solver.decide(p, budget))
        assertIs<Verdict.NoFit>(solver.decide(p.copy(flaws = listOf(obstacle)), budget))
        assertIs<Verdict.NoFit>(solver.decide(p.copy(holes = listOf(obstacle), edgeGuard = List(8) { Um(0) }), budget))
    }

    @Test
    fun `only the identified outer segment spends its uncertainty`() = runBlocking<Unit> {
        val p = problem(rect(-1, -1, 31, 31), listOf(rect(2, 2, 28, 28)))
        assertIs<Verdict.Fits>(solver.decide(p, budget))
        val equality = p.copy(edgeGuard = listOf(Um(1), Um(0), Um(0), Um(0)))
        assertIs<Verdict.Fits>(solver.decide(equality, budget))
        val impossible = p.copy(edgeGuard = listOf(Um(7), Um(0), Um(0), Um(0)))
        assertEquals(GridOutcome.Exhausted, exactGrid(impossible, budget))
        assertIs<Verdict.Tight>(solver.decide(impossible, budget))
    }

    @Test
    fun `guards follow the hole segments in the supplied vertex order`() = runBlocking<Unit> {
        val p = problem(rect(-1, -1, 31, 39), listOf(rect(2, 2, 28, 18)))
        val hole = rect(8, 21, 22, 38)
        val base = p.copy(holes = listOf(hole), edgeGuard = List(8) { Um(0) })
        assertIs<Verdict.Fits>(solver.decide(base, budget))
        assertIs<Verdict.Fits>(solver.decide(base.copy(edgeGuard = List(8) { Um(if (it == 6) 5 else 0) }), budget))
        val guarded = base.copy(edgeGuard = List(8) { Um(if (it == 4) 6 else 0) })
        assertEquals(GridOutcome.Exhausted, exactGrid(guarded, budget))
        assertIs<Verdict.Tight>(solver.decide(guarded, budget))
    }

    @Test
    fun `border must match the named band and exact depth without an off grid no fit`() = runBlocking<Unit> {
        val p = problem(rect(-1, -1, 61, 41), listOf(rect(2, 2, 8, 8)))
        val id = ClothEdgeId("not-an-index")
        val top = ClothEdgeId("other-side")
        val band = Band(id, rect(10, -1, 50, 15))
        val opposite = Band(top, rect(10, 30, 50, 41))
        val hem = LineUm(point(2, 2), point(8, 2))
        fun withRule(depth: Long, side: ClothEdgeId = id) = p.copy(
            bands = listOf(band, opposite),
            pieces = listOf(p.pieces.single().copy(borderEdges = listOf(BorderEdge(hem, side, Um(depth))))),
        )
        assertIs<Verdict.Fits>(solver.decide(p, budget))
        val fit = assertIs<Verdict.Fits>(solver.decide(withRule(13), budget))
        assertEquals(point(10, 10), fit.layout.placements.single().at)
        assertIs<Verdict.Tight>(solver.decide(withRule(14), budget))
        assertEquals(GridOutcome.Exhausted, exactGrid(withRule(23), budget))
        assertIs<Verdict.Tight>(solver.decide(withRule(23), budget))
        assertIs<Verdict.Tight>(solver.decide(withRule(13, top), budget))
        assertIs<Verdict.Unresolved>(solver.decide(withRule(13, ClothEdgeId("missing")), budget))
        val ambiguous = withRule(13).copy(bands = listOf(band.copy(polygon = rect(-1, -1, 50, 15))))
        assertIs<Verdict.Unresolved>(solver.decide(ambiguous, budget))
        val timedOut = solver.decide(withRule(13), Budget(10_000, 0))
        assertEquals(Proof.INCOMPLETE, assertIs<Verdict.Unresolved>(timedOut).basis.proof)
        Thread.currentThread().interrupt()
        try {
            assertIs<Verdict.Unresolved>(solver.decide(withRule(13), budget))
        } finally {
            Thread.interrupted()
        }
    }

    @Test
    fun `equal shapes with distinct border rules are not exchangeable`() = runBlocking<Unit> {
        val p = problem(rect(-1, -1, 61, 41), List(2) { rect(2, 2, 8, 8) })
        val id = ClothEdgeId("bottom")
        val hem = LineUm(point(2, 2), point(8, 2))
        val constrained = p.copy(
            bands = listOf(Band(id, rect(10, -1, 50, 25))),
            pieces = p.pieces.mapIndexed { i, piece ->
                piece.copy(
                    borderEdges = listOf(
                        BorderEdge(
                            hem, id,
                            Um(
                                if (i ==
                                    0
                                ) {
                                    23
                                } else {
                                    13
                                },
                            ),
                        ),
                    ),
                )
            },
        )
        for (push in listOf(false, true)) {
            val fit = assertIs<Verdict.Fits>(BitLayoutSolver(push).decide(constrained, budget))
            assertEquals(listOf(Um(20), Um(10)), fit.layout.placements.map { it.at.y })
        }
    }
}
