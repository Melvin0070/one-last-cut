package com.onelastcut.core.solver

import com.onelastcut.core.model.Band
import com.onelastcut.core.model.BorderEdge
import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.ClothEdgeId
import com.onelastcut.core.model.LineUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking

internal fun exactOnlyFixture(shift: Long = 0) = problem(
    rect(2_000 + shift, 2_000 + shift, 12_000 + shift, 12_000 + shift),
    listOf(rect(0, 0, 9_000, 9_000)),
    grid = 10_000,
    guard = 500,
)

class BackgroundGridRefinementTest {
    private val cascade = BoundedGridCascade()
    private val exactOnly = exactOnlyFixture()

    @Test
    fun `opt in publishes foreground Tight before upgrading with an exact witness`() = runBlocking<Unit> {
        val published = mutableListOf<GridCascadeResult>()
        val result = cascade.decideWithBackgroundRefinement(exactOnly, budget, onForeground = published::add)
        assertSame(result.foreground, published.single())
        assertEquals(listOf(Um(10_000), Um(5_000)), result.foreground.stages.map { it.basis.grid })
        val fine = assertIs<Verdict.Tight>(result.foreground.verdict)
        assertEquals(Proof.NONE_ON_GRID, fine.basis.proof)
        val fit = assertIs<Verdict.Fits>(result.refinement)
        assertSame(fit, result.verdict)
        assertEquals(Um(2_500), fit.basis.grid)
        assertEquals(Proof.SAFE_LAYOUT, fit.basis.proof)
        assertEquals(point(2_500, 2_500), fit.layout.placements.single().at)
        assertEquals(Um(500), fit.basis.guard)
        assertEquals(fine.basis.nodes + 2, fit.basis.nodes)
        assertIs<Verdict.Tight>(BitLayoutSolver().decide(exactOnly.copy(grid = Um(2_500)), budget))
    }

    @Test
    fun `exact exhaustion stays a finite statement and keeps the foreground claim`() = runBlocking<Unit> {
        val offLattice = exactOnlyFixture(shift = 1)
        val result = cascade.decideWithBackgroundRefinement(offLattice, budget) {}
        val miss = assertIs<Verdict.Tight>(result.refinement)
        assertEquals(Proof.NONE_ON_GRID, miss.basis.proof)
        assertEquals(Um(2_500), miss.basis.grid)
        assertSame(assertIs<Verdict.Tight>(result.foreground.verdict), result.verdict)
    }

    @Test
    fun `foreground terminal verdicts do not start background work`() = runBlocking<Unit> {
        val coarseFit = exactOnly.copy(cloth = rect(-5_000, -5_000, 25_000, 25_000))
        val fineFit = problem(rect(4_999, 4_999, 15_001, 15_001), listOf(rect(1_000, 1_000, 9_000, 9_000)), 10_000)
        val coarseMiss = problem(rect(0, 0, 60_000, 60_000), List(2) { rect(0, 0, 55_000, 55_000) }, 10_000)
        for ((input, expected) in listOf(
            coarseFit to Proof.SAFE_LAYOUT, fineFit to Proof.SAFE_LAYOUT, coarseMiss to Proof.NONE_ANYWHERE,
            exactOnly.copy(edgeGuard = emptyList()) to Proof.INCOMPLETE,
        )) {
            val result = cascade.decideWithBackgroundRefinement(input, budget) {}
            assertNull(result.refinement)
            assertEquals(expected, result.verdict.basis.proof)
            assertSame(result.foreground.verdict, result.verdict)
        }
    }

    @Test
    fun `node budget is shared but exact witness may finish on the final node`() = runBlocking<Unit> {
        val foreground = assertIs<Verdict.Tight>(cascade.decide(exactOnly, budget).verdict)
        for (remaining in 0L..2L) {
            val cap = foreground.basis.nodes + remaining
            val result = cascade.decideWithBackgroundRefinement(exactOnly, Budget(10_000, cap)) {}
            assertEquals(cap, result.refinement?.basis?.nodes)
            if (remaining < 2) {
                val interrupted = assertIs<Verdict.Unresolved>(result.refinement)
                assertEquals("Node budget exhausted", interrupted.reason)
                assertSame(result.foreground.verdict, result.verdict)
            } else {
                assertIs<Verdict.Fits>(result.verdict)
            }
        }
    }

    @Test
    fun `background uses the snapshot even if the caller changes the original during publication`() = runBlocking<Unit> {
        val vertices = exactOnly.cloth.vertices.toMutableList()
        val id = ClothEdgeId("corner")
        val rule = BorderEdge(LineUm(point(0, 0), point(9_000, 0)), id, Um(500))
        val references = mutableListOf(BandReferenceSegment(id, LineUm(vertices[0], vertices[1])))
        val input = exactOnly.copy(
            cloth = PolygonUm(vertices),
            bands = listOf(Band(id, rect(2_000, 2_000, 12_000, 4_000))),
            pieces = listOf(exactOnly.pieces.single().copy(borderEdges = listOf(rule))),
        )
        val result = cascade.decideWithBackgroundRefinement(input, budget, references) {
            vertices.clear()
            references.clear()
        }
        assertTrue(vertices.isEmpty() && references.isEmpty())
        assertEquals(point(2_500, 2_500), assertIs<Verdict.Fits>(result.verdict).layout.placements.single().at)
    }

    @Test
    fun `caller cancellation between foreground and background publishes no upgrade`() = runBlocking<Unit> {
        var foreground: GridCascadeResult? = null
        val pending = async {
            val job = currentCoroutineContext().job
            cascade.decideWithBackgroundRefinement(exactOnly, budget) {
                foreground = it
                job.cancel()
            }
            error("Cancelled refinement returned")
        }
        assertFailsWith<CancellationException> { pending.await() }
        assertIs<Verdict.Tight>(foreground?.verdict)
        assertTrue(pending.isCancelled)
    }

    @Test
    fun `cancellation during exact search or witness verification never certifies a fit`() {
        for (cutoff in 1L..2L) {
            lateinit var limit: Limit
            limit = Limit(budget) { limit.nodes == cutoff }
            val result = BitLayoutSolver().refineOnExactGrid(exactOnly.copy(grid = Um(2_500)), limit, emptyList())
            val cancelled = assertIs<Verdict.Unresolved>(result)
            assertEquals("Search cancelled", cancelled.reason)
            assertEquals(cutoff, cancelled.basis.nodes)
            assertEquals(Proof.INCOMPLETE, cancelled.basis.proof)
        }
    }

    @Test
    fun `elapsed time before background dispatch consumes the same deadline`() = runBlocking<Unit> {
        val result = cascade.decideWithBackgroundRefinement(exactOnly, Budget(1_000, budget.nodes)) {
            Thread.sleep(1_000)
        }
        val foreground = assertIs<Verdict.Tight>(result.foreground.verdict)
        val expired = assertIs<Verdict.Unresolved>(result.refinement)
        assertEquals("Time budget exhausted", expired.reason)
        assertEquals(foreground.basis.nodes, expired.basis.nodes)
        assertSame(foreground, result.verdict)
    }
}
