package com.onelastcut.core.planning

import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.Layout
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.Placement
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.SolvePiece
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class FlatReplayTest {
    private val turns = setOf(Turn.DEG_0, Turn.DEG_180)
    private val problem = Problem(
        mmBox(0, 0, 300, 200), emptyList(), List(4) { Um(10_000) }, emptyList(), emptyList(), PrintRepeat.None,
        listOf("a", "b").map { SolvePiece(PieceId(it), mmBox(0, 0, 50, 50), turns, emptyList(), null, null) },
        Um(3_000), Um(1_000), emptyList(),
    )

    private fun at(id: String, x: Long, y: Long, turn: Turn = Turn.DEG_0) =
        Placement(PieceId(id), turn, false, PointUm(Um(x * 1_000), Um(y * 1_000)), 1)

    private fun layout(vararg poses: Placement) = Layout(poses.toList(), emptyList(), null)

    private fun Problem.clearance(layout: Layout) = placedCutLines(layout)?.let { residualClearance(it) }

    @Test
    fun `each distance loses only its own margin`() {
        // 7 mm between neighbours is 4 mm past the piece gap, although it is less than the 10 mm edge guard.
        assertEquals(Um(4_000), problem.clearance(layout(at("a", 100, 100), at("b", 157, 100))))
        assertEquals(Um(0), problem.clearance(layout(at("a", 100, 100), at("b", 153, 100))))
        assertEquals(Um(2_000), problem.clearance(layout(at("a", 12, 100), at("b", 200, 100))))
        val stained = problem.copy(flaws = listOf(mmBox(100, 156, 150, 190)))
        assertEquals(Um(6_000), stained.clearance(layout(at("a", 100, 100), at("b", 200, 100))))
    }

    @Test
    fun `an unsafe or altered layout does not replay`() {
        assertNotNull(problem.placedCutLines(layout(at("a", 10, 10), at("b", 63, 10))))
        val bad = listOf(
            layout(at("a", 9, 10), at("b", 63, 10)), layout(at("a", 10, 10), at("b", 62, 10)),
            layout(at("a", 10, 10), at("b", 20, 20)), layout(at("a", 10, 10)),
            layout(at("a", 10, 10), at("a", 63, 10)),
            layout(at("a", 10, 10), at("b", 63, 10).copy(mirrored = true)),
            layout(at("a", 10, 10), at("b", 63, 10).copy(layers = 2)),
            layout(at("a", 10, 10), at("b", 150, 60, Turn.DEG_90)),
            layout(at("a", 10, 10), at("b", 63, 10)).copy(stripDepth = Um(1)),
        )
        for (layout in bad) assertNull(problem.placedCutLines(layout), layout.toString())
        val stained = problem.copy(flaws = listOf(mmBox(50, 50, 70, 70)))
        assertNull(stained.placedCutLines(layout(at("a", 10, 10), at("b", 63, 10))))
        assertNull(problem.copy(grid = Um(20_000)).placedCutLines(layout(at("a", 10, 10), at("b", 80, 20))))
    }

    @Test
    fun `a doubtful edge or hole asks for its own margin only along itself`() {
        val doubtful = problem.copy(edgeGuard = listOf(10, 10, 30, 10).map { Um(it * 1_000L) })
        assertNotNull(doubtful.placedCutLines(layout(at("a", 10, 10), at("b", 10, 120))))
        assertNull(doubtful.placedCutLines(layout(at("a", 10, 10), at("b", 10, 121))))
        assertEquals(Um(0), doubtful.clearance(layout(at("a", 100, 60), at("b", 200, 120))))
        val holed = problem.copy(
            holes = listOf(mmBox(100, 100, 120, 120)),
            edgeGuard =
            List(4) { Um(10_000) } + List(4) { Um(20_000) },
        )
        assertEquals(Um(5_000), holed.clearance(layout(at("a", 25, 100), at("b", 200, 100))))
        assertNull(holed.placedCutLines(layout(at("a", 31, 100), at("b", 200, 100))))
    }

    @Test
    fun `a pair on different turns does not replay`() {
        val pair = problem.copy(
            pieces = problem.pieces.mapIndexed { i, it -> it.copy(pairOf = PieceId(if (i == 0) "b" else "a")) },
        )
        assertNotNull(pair.placedCutLines(layout(at("a", 10, 10), at("b", 63, 10))))
        assertNull(pair.placedCutLines(layout(at("a", 10, 10), at("b", 150, 60, Turn.DEG_180))))
        assertNotNull(problem.placedCutLines(layout(at("a", 10, 10), at("b", 150, 60, Turn.DEG_180))))
    }

    @Test
    fun `ranking reads neighbour clearance past the gap, not past the edge guard`() = runBlocking<Unit> {
        // On a 7 mm grid these pieces sit 9 mm apart, 6 mm past the piece gap.
        val tight = problem.copy(
            grid = Um(7_000), pieces = problem.pieces.map { it.copy(cutLine = mmBox(0, 0, 54, 54)) },
        )
        val ranked = assertIs<RankedFlat.Checked>(rankFlat(tight, Budget(10_000, 200_000)))
        val solver = assertIs<Verdict.Fits>(ranked.baseline.verdict)
        assertEquals(Um(0), solver.minClearance)
        assertTrue(ranked.candidates.all { it.verdict is Verdict.Fits })
        for (candidate in ranked.candidates) {
            val fit = assertIs<Verdict.Fits>(candidate.verdict)
            assertEquals(ranked.baseline.problem.clearance(fit.layout), fit.minClearance)
        }
        assertEquals(Um(6_000), assertIs<Verdict.Fits>(ranked.candidates.first().verdict).minClearance)
    }
}
