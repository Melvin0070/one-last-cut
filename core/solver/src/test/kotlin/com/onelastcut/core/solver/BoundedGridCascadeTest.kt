package com.onelastcut.core.solver

import com.onelastcut.core.model.Band
import com.onelastcut.core.model.BorderEdge
import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.ClothEdgeId
import com.onelastcut.core.model.LineUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class BoundedGridCascadeTest {
    private val solver = BoundedGridCascade()
    private val nearThreshold =
        problem(rect(4_999, 4_999, 15_001, 15_001), listOf(rect(1_000, 1_000, 9_000, 9_000)), 10_000)

    @Test
    fun `fine grid can certify a fit after a completed coarse tight`() = runBlocking<Unit> {
        val result = solver.decide(nearThreshold, budget)
        val (coarse, fine) = result.stages
        assertEquals(Proof.NONE_ON_GRID, assertIs<Verdict.Tight>(coarse).basis.proof)
        assertEquals(Um(10_000), coarse.basis.grid)
        val fit = assertIs<Verdict.Fits>(fine)
        assertEquals(fit, result.verdict)
        assertEquals(Proof.SAFE_LAYOUT, fit.basis.proof)
        assertEquals(Um(5_000), fit.basis.grid)
        assertEquals(point(5_000, 5_000), fit.layout.placements.single().at)
        val independentFine =
            assertIs<Verdict.Fits>(BitLayoutSolver().decide(nearThreshold.copy(grid = Um(5_000)), budget))
        assertEquals(coarse.basis.nodes + independentFine.basis.nodes, fit.basis.nodes)
    }

    @Test
    fun `coarse verified fit and proven continuous miss are terminal`() = runBlocking<Unit> {
        val fit = solver.decide(nearThreshold.copy(cloth = rect(-1, -1, 20_001, 20_001)), budget)
        assertEquals(Proof.SAFE_LAYOUT, assertIs<Verdict.Fits>(fit.verdict).basis.proof)
        assertEquals(listOf(fit.verdict), fit.stages)
        val miss = solver.decide(
            problem(rect(0, 0, 60_000, 60_000), List(2) { rect(0, 0, 55_000, 55_000) }, 10_000),
            budget,
        )
        assertEquals(Proof.NONE_ANYWHERE, assertIs<Verdict.NoFit>(miss.verdict).basis.proof)
        assertEquals(listOf(miss.verdict), miss.stages)
        assertEquals(Um(10_000), miss.verdict.basis.grid)
    }

    @Test
    fun `completed fine tight remains a finite grid statement`() = runBlocking<Unit> {
        val result = solver.decide(nearThreshold.copy(cloth = rect(2_000, 2_000, 12_000, 12_000)), budget)
        val tight = assertIs<Verdict.Tight>(result.verdict)
        assertEquals(Proof.NONE_ON_GRID, tight.basis.proof)
        assertEquals(Um(5_000), tight.basis.grid)
        assertEquals(2, result.stages.size)
    }

    @Test
    fun `unsupported and off-spec inputs are not retried`() = runBlocking<Unit> {
        for (candidate in listOf(
            nearThreshold.copy(grid = Um(5_000)),
            nearThreshold.copy(grid = Um(2_500)),
            nearThreshold.copy(repeat = PrintRepeat.Irregular),
            nearThreshold.copy(edgeGuard = emptyList()),
        )) {
            val result = solver.decide(candidate, budget)
            assertEquals(Proof.INCOMPLETE, assertIs<Verdict.Unresolved>(result.verdict).basis.proof)
            assertTrue(result.stages.size <= 1)
        }
    }

    @Test
    fun `coarse budget consumption prevents a fresh fine budget`() = runBlocking<Unit> {
        val coarse = assertIs<Verdict.Tight>(BitLayoutSolver().decide(nearThreshold, budget))
        val result = solver.decide(nearThreshold, Budget(10_000, coarse.basis.nodes + 1))
        val unresolved = assertIs<Verdict.Unresolved>(result.verdict)
        assertEquals(Um(5_000), unresolved.basis.grid)
        assertEquals(coarse.basis.nodes + 1, unresolved.basis.nodes)
        assertEquals(Proof.INCOMPLETE, unresolved.basis.proof)
        assertIs<Verdict.Tight>(result.stages.first())
        assertEquals(unresolved, result.stages.last())
        val noFineNodes = solver.decide(nearThreshold, Budget(10_000, coarse.basis.nodes))
        assertEquals(Um(5_000), assertIs<Verdict.Unresolved>(noFineNodes.verdict).basis.grid)
        assertIs<Verdict.Tight>(noFineNodes.stages.single())
        val noTime = solver.decide(nearThreshold, Budget(0, 100_000))
        assertIs<Verdict.Unresolved>(noTime.verdict)
        assertTrue(noTime.stages.isEmpty())
    }

    @Test
    fun `fine stage uses the same input and explicit border reference snapshots`() {
        val vertices = nearThreshold.cloth.vertices.toMutableList()
        val id = ClothEdgeId("corner")
        val band = Band(id, rect(4_999, 4_999, 15_001, 10_000))
        val edge = BorderEdge(LineUm(point(1_000, 1_000), point(9_000, 1_000)), id, Um(1_001))
        val references = mutableListOf(BandReferenceSegment(id, LineUm(vertices[0], vertices[1])))
        val input = nearThreshold.copy(
            cloth = PolygonUm(vertices),
            bands = listOf(band),
            pieces = listOf(nearThreshold.pieces.single().copy(borderEdges = mutableListOf(edge))),
        )
        lateinit var limit: Limit
        limit = Limit(budget) {
            // The original collections change only after the solver has begun searching the snapshot.
            if (limit.nodes > 0) {
                references.clear()
                vertices.clear()
            }
            false
        }
        val result = solver.decide(input, limit, references)
        assertTrue(references.isEmpty() && vertices.isEmpty())
        assertIs<Verdict.Tight>(result.stages.first())
        assertEquals(point(5_000, 5_000), assertIs<Verdict.Fits>(result.verdict).layout.placements.single().at)
    }

    @Test
    fun `cancellation in fine stage never returns coarse tight as the final answer`() = runBlocking<Unit> {
        val coarse = assertIs<Verdict.Tight>(BitLayoutSolver().decide(nearThreshold, budget))
        lateinit var limit: Limit
        limit = Limit(budget) { limit.nodes > coarse.basis.nodes }
        val result = solver.decide(nearThreshold, limit, emptyList())
        val unresolved = assertIs<Verdict.Unresolved>(result.verdict)
        assertEquals("Search cancelled", unresolved.reason)
        assertEquals(Um(5_000), unresolved.basis.grid)
        assertEquals(coarse.basis.nodes + 1, unresolved.basis.nodes)
        assertIs<Verdict.Tight>(result.stages.first())
        assertEquals(unresolved, result.stages.last())
    }

    @Test
    fun `already cancelled solve does not inspect geometry or start a stage`() {
        val result = solver.decide(nearThreshold, Limit(budget) { true }, emptyList())
        val unresolved = assertIs<Verdict.Unresolved>(result.verdict)
        assertEquals("Search cancelled", unresolved.reason)
        assertEquals(0L, unresolved.basis.nodes)
        assertTrue(result.stages.isEmpty())
    }

    @Test
    fun `cancellation after a verified stage prevents terminal verdict publication`() {
        val kernel = BitLayoutSolver()
        for (terminalGrid in listOf(10_000L, 5_000L)) {
            var cancelled = false
            val input = if (terminalGrid == 10_000L) {
                nearThreshold.copy(cloth = rect(-1, -1, 20_001, 20_001))
            } else {
                nearThreshold
            }
            val result = solver.decide(input, Limit(budget) { cancelled }, emptyList()) { stage, limit, references ->
                kernel.decide(stage, limit, references).also {
                    if (stage.grid.value == terminalGrid) {
                        assertIs<Verdict.Fits>(it)
                        cancelled = true
                    }
                }
            }
            val verdict = assertIs<Verdict.Unresolved>(result.verdict)
            assertEquals("Search cancelled", verdict.reason)
            assertEquals(Um(terminalGrid), verdict.basis.grid)
            assertTrue(result.stages.none { it is Verdict.Fits })
        }
    }
}
