package com.onelastcut.core.solver

import com.onelastcut.core.geometry.TransformUm
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.Placement
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VecUm
import com.onelastcut.core.model.Verdict
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class MotifRuleTest {
    private val solver = BitLayoutSolver()
    private val row = VecUm(Um(1_000), Um(0))

    // A 400 x 200 panel whose centre (200, 100) is the chosen point, on a 2000 x 600 cloth, grid 10.
    private val panel = problem(rect(0, 0, 2_000, 600), listOf(rect(0, 0, 400, 200)))

    private fun centreOn(x: Long, y: Long, tolerance: Long = 0, piece: String = "p0", v2: VecUm? = null) =
        MotifRule(PieceId(piece), point(200, 100), point(x, y), row, v2, tolerance)

    private fun MotifRule.holds(placement: Placement) =
        accepts(TransformUm(placement.turn, VecUm(placement.at.x, placement.at.y)))

    @Test
    fun `the chosen point lands on a motif centre`() = runBlocking<Unit> {
        val rule = centreOn(800, 300)
        val free = assertIs<Verdict.Fits>(solver.decide(panel, budget)).layout.placements.single()
        assertFalse(rule.holds(free))
        val ruled = assertIs<Verdict.Fits>(solver.decideWithMotifs(panel, budget, listOf(rule)))
        val placed = ruled.layout.placements.single()
        assertTrue(rule.holds(placed))
        assertEquals(200, placed.at.y.value)
        assertEquals(600, Math.floorMod(placed.at.x.value, 1_000))
    }

    @Test
    fun `moving the motif re-runs to a new placement`() = runBlocking<Unit> {
        val first = assertIs<Verdict.Fits>(solver.decideWithMotifs(panel, budget, listOf(centreOn(800, 300))))
        val moved = centreOn(1_000, 350)
        val second = assertIs<Verdict.Fits>(solver.decideWithMotifs(panel, budget, listOf(moved)))
        assertNotEquals(first.layout, second.layout)
        assertTrue(moved.holds(second.layout.placements.single()))
    }

    @Test
    fun `tolerance widens the allowed places`() = runBlocking<Unit> {
        // (805, 305) is off the 10 um lattice; (800, 300) is 7.07 um away.
        assertIs<Verdict.Tight>(solver.decideWithMotifs(panel, budget, listOf(centreOn(805, 305))))
        assertIs<Verdict.Tight>(solver.decideWithMotifs(panel, budget, listOf(centreOn(805, 305, tolerance = 7))))
        assertIs<Verdict.Fits>(solver.decideWithMotifs(panel, budget, listOf(centreOn(805, 305, tolerance = 8))))
    }

    @Test
    fun `an unreachable motif is never reported as proven no fit`() = runBlocking<Unit> {
        val verdict = solver.decideWithMotifs(panel, budget, listOf(centreOn(800, 5_000)))
        assertIs<Verdict.Tight>(verdict)
        assertEquals(Proof.NONE_ON_GRID, verdict.basis.proof)
    }

    @Test
    fun `a ruled piece keeps its rule beside an identical unruled twin`() = runBlocking<Unit> {
        val twins = problem(rect(0, 0, 2_000, 600), listOf(rect(0, 0, 400, 200), rect(0, 0, 400, 200)))
        val rule = centreOn(1_600, 300, piece = "p1")
        val fit = assertIs<Verdict.Fits>(solver.decideWithMotifs(twins, budget, listOf(rule)))
        assertTrue(rule.holds(fit.layout.placements.single { it.pieceId == PieceId("p1") }))
    }

    @Test
    fun `a two dimensional repeat is honoured`() = runBlocking<Unit> {
        val rule = centreOn(700, 300, v2 = VecUm(Um(500), Um(250)))
        val fit = assertIs<Verdict.Fits>(solver.decideWithMotifs(panel, budget, listOf(rule)))
        assertTrue(rule.holds(fit.layout.placements.single()))
    }

    @Test
    fun `invalid rules are refused, not ignored`() = runBlocking<Unit> {
        val bad = listOf(
            centreOn(800, 300, piece = "missing"),
            centreOn(800, 300, tolerance = -1),
            MotifRule(PieceId("p0"), point(200, 100), point(800, 300), VecUm(Um(0), Um(0)), null, 0),
            centreOn(800, 300, v2 = VecUm(Um(2_000), Um(0))),
        )
        for (rule in bad) assertIs<Verdict.Unresolved>(solver.decideWithMotifs(panel, budget, listOf(rule)))
        val twice = listOf(centreOn(800, 300), centreOn(900, 300))
        assertIs<Verdict.Unresolved>(solver.decideWithMotifs(panel, budget, twice))
    }
}
