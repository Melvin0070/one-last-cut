package com.onelastcut.core.solver

import com.onelastcut.core.model.Link
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.RepeatSource
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VecMm
import com.onelastcut.core.model.VecUm
import com.onelastcut.core.model.Verdict
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** Synthetic test prints: a 2-D repeat, a half-drop and a stripe, all with hand-worked expected phases. */
class PrintRepeatTest {
    private fun regular(v1: VecMm, v2: VecMm?) =
        PrintRepeat.Regular(v1, v2, VecMm(Mm(0.0), Mm(0.0)), 1.0, RepeatSource.values().first())

    private val grid40 = regular(VecMm(Mm(0.04), Mm(0.0)), VecMm(Mm(0.0), Mm(0.04)))

    private fun linked(
        p: Problem,
        offset: VecUm,
        tolerance: Long = 0,
        repeat: PrintRepeat = grid40,
    ) = p.copy(
        repeat = repeat,
        links = listOf(Link.PrintPhase(p.pieces[0].id, p.pieces[1].id, offset, Um(tolerance))),
    )

    private fun residual(repeat: PrintRepeat.Regular, fit: Verdict.Fits, offset: VecUm): Long {
        val (a, b) = fit.layout.placements
        return Lattice(repeat).residualUm(
            b.at.x.value - a.at.x.value - offset.dx.value,
            b.at.y.value - a.at.y.value - offset.dy.value,
        )
    }

    @Test
    fun `mating edges land at the same phase of a square repeat`() = runBlocking<Unit> {
        // Two 26 um pieces on a 30 um pitch, side by side. Repeat 40 um, drafted offset 10 um.
        val base = problem(rect(-1, -1, 121, 31), List(2) { rect(2, 2, 28, 28) })
        val offset = VecUm(Um(10), Um(0))
        val p = linked(base, offset)
        val fit = assertIs<Verdict.Fits>(BitLayoutSolver().decide(p, budget))
        assertEquals(0, residual(grid40, fit, offset))
        // Without the link the first layout packs at x = 30, which is off phase by 20 um.
        val free = assertIs<Verdict.Fits>(BitLayoutSolver().decide(base, budget))
        assertEquals(20, residual(grid40, free, offset))
    }

    @Test
    fun `phase is matched within tolerance on a half-drop print`() = runBlocking<Unit> {
        // Half-drop: v1 = (40, 0), v2 = (20, 40) um. Offset (0, 40) is matched by moving 20 um in x.
        val halfDrop = regular(VecMm(Mm(0.04), Mm(0.0)), VecMm(Mm(0.02), Mm(0.04)))
        val base = problem(rect(-1, -1, 61, 81), List(2) { rect(2, 2, 28, 28) })
        val offset = VecUm(Um(0), Um(40))
        val fit = assertIs<Verdict.Fits>(BitLayoutSolver().decide(linked(base, offset, repeat = halfDrop), budget))
        assertTrue(residual(halfDrop, fit, offset) <= 5)
    }

    @Test
    fun `stripes constrain only the phase across the stripe`() {
        val stripe = Lattice(regular(VecMm(Mm(0.04), Mm(0.0)), null))
        assertEquals(0, stripe.residualUm(80, 12_345))
        assertEquals(10, stripe.residualUm(50, 0))
        assertEquals(10, stripe.residualUm(-50, 7))
        assertEquals(20, stripe.residualUm(20, 0))
    }

    @Test
    fun `no phase-matched layout is NO FIT only after a complete search`() = runBlocking<Unit> {
        // 62 um: two 26 um pieces on a 30 um pitch sit at most 32 um apart on the cloth, at least 30, so their phase error to a
        // 40 um repeat is 8 to 10 um.
        val base = problem(rect(-1, -1, 61, 31), List(2) { rect(2, 2, 28, 28) })
        val offset = VecUm(Um(0), Um(0))
        assertIs<Verdict.Fits>(BitLayoutSolver().decide(base, budget))
        val miss = BitLayoutSolver().decide(linked(base, offset, tolerance = 5), budget)
        // The relaxed grid may not rule out every continuous placement, so Tight is also honest. Never Fits.
        assertTrue(miss is Verdict.NoFit || miss is Verdict.Tight, "got $miss")
        if (miss is Verdict.NoFit) assertEquals(Proof.NONE_ANYWHERE, miss.basis.proof)
        // Inside tolerance it fits.
        assertIs<Verdict.Fits>(BitLayoutSolver().decide(linked(base, offset, tolerance = 10), budget))
    }

    @Test
    fun `matched pairs share a turn`() = runBlocking<Unit> {
        val base = problem(rect(0, 0, 100, 100), List(2) { rect(0, 0, 40, 20) })
        val a = base.pieces[0].copy(turns = setOf(Turn.DEG_0, Turn.DEG_90), pairOf = base.pieces[1].id)
        val b = base.pieces[1].copy(turns = setOf(Turn.DEG_90), pairOf = base.pieces[0].id)
        val fit = assertIs<Verdict.Fits>(BitLayoutSolver().decide(base.copy(pieces = listOf(a, b)), budget))
        assertEquals(setOf(Turn.DEG_90), fit.layout.placements.map { it.turn }.toSet())
        val sameTurn = base.copy(
            pieces = listOf(a.copy(pairOf = null), b.copy(pairOf = null)),
            links = listOf(Link.SameTurn(a.id, b.id)),
        )
        val viaLink = assertIs<Verdict.Fits>(BitLayoutSolver().decide(sameTurn, budget))
        assertEquals(setOf(Turn.DEG_90), viaLink.layout.placements.map { it.turn }.toSet())
    }

    @Test
    fun `print links without a regular repeat or with a one-sided pair are unresolved`() = runBlocking<Unit> {
        val base = problem(rect(0, 0, 120, 30), List(2) { rect(2, 2, 28, 28) })
        val offset = VecUm(Um(0), Um(0))
        for (repeat in listOf(PrintRepeat.None, PrintRepeat.Irregular)) {
            val verdict = BitLayoutSolver().decide(linked(base, offset, repeat = repeat), budget)
            assertEquals(Proof.INCOMPLETE, assertIs<Verdict.Unresolved>(verdict).basis.proof)
        }
        val oneSided = base.copy(pieces = listOf(base.pieces[0].copy(pairOf = base.pieces[1].id), base.pieces[1]))
        assertIs<Verdict.Unresolved>(BitLayoutSolver().decide(oneSided, budget))
    }

    @Test
    fun `skewed repeat finds the closest row even far from rounded basis coefficients`() {
        val skewed = Lattice(regular(VecMm(Mm(10.0), Mm(0.0)), VecMm(Mm(100.0), Mm(1.0))))
        assertEquals(490, skewed.residualUm(0, 490))
        assertEquals(20, skewed.residualUm(20_000, -3_020))
    }

    @Test
    fun `lattice residual finds the nearest equivalent displacement`() {
        val square = Lattice(grid40)
        assertEquals(0, square.residualUm(400_000, -80_000))
        assertEquals(10, square.residualUm(30, 0))
        assertTrue(abs(square.residualUm(20, 20) - 29) <= 1)
    }
}
