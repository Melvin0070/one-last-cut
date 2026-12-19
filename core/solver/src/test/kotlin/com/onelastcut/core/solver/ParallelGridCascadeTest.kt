package com.onelastcut.core.solver

import com.onelastcut.core.model.Band
import com.onelastcut.core.model.BorderEdge
import com.onelastcut.core.model.ClothEdgeId
import com.onelastcut.core.model.LineUm
import com.onelastcut.core.model.Link
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlinx.coroutines.runBlocking

class ParallelGridCascadeTest {
    private val cascade = BoundedGridCascade(parallelStages = true)

    @Test
    fun `real kernel returns a verified fit or continuous no fit at 10 mm`() = runBlocking<Unit> {
        val exactOnly = exactOnlyFixture()
        val fit = cascade.decide(exactOnly.copy(cloth = rect(-5_000, -5_000, 25_000, 25_000)), budget)
        assertEquals(Proof.SAFE_LAYOUT, assertIs<Verdict.Fits>(fit.stages.single()).basis.proof)
        val miss = cascade.decide(
            problem(rect(0, 0, 60_000, 60_000), List(2) { rect(0, 0, 55_000, 55_000) }, 10_000),
            budget,
        )
        assertEquals(Proof.NONE_ANYWHERE, assertIs<Verdict.NoFit>(miss.stages.single()).basis.proof)
    }

    @Test
    fun `parallel foreground keeps exact lattice refinement and border verification`() = runBlocking<Unit> {
        val exactOnly = exactOnlyFixture()
        val id = ClothEdgeId("corner")
        val vertices = exactOnly.cloth.vertices
        val reference = BandReferenceSegment(id, LineUm(vertices[0], vertices[1]))
        val rule = BorderEdge(LineUm(point(0, 0), point(9_000, 0)), id, Um(500))
        val input = exactOnly.copy(
            bands = listOf(Band(id, rect(2_000, 2_000, 12_000, 4_000))),
            pieces = listOf(exactOnly.pieces.single().copy(borderEdges = listOf(rule))),
        )
        var published: GridCascadeResult? = null
        val result = cascade.decideWithBackgroundRefinement(input, budget, listOf(reference)) { published = it }
        assertSame(published, result.foreground)
        assertEquals(listOf(Um(10_000), Um(5_000)), result.foreground.stages.map { it.basis.grid })
        assertEquals(listOf(Proof.NONE_ON_GRID, Proof.NONE_ON_GRID), result.foreground.stages.map { it.basis.proof })
        val fit = assertIs<Verdict.Fits>(result.refinement)
        assertEquals(point(2_500, 2_500), fit.layout.placements.single().at)
        assertEquals(Um(2_500), fit.basis.grid)
        assertEquals(result.foreground.verdict.basis.nodes + 2, fit.basis.nodes)
        assertIs<Verdict.Unresolved>(cascade.decide(input, budget, listOf(reference, reference)).verdict)
    }

    @Test
    fun `unsupported repeat and malformed or off-spec input do not trigger refinement`() = runBlocking<Unit> {
        val exactOnly = exactOnlyFixture()
        for (input in listOf(
            exactOnly.copy(repeat = PrintRepeat.Irregular),
            exactOnly.copy(links = listOf(Link.RigidGroup(setOf(exactOnly.pieces.single().id)))),
            exactOnly.copy(edgeGuard = emptyList()),
            exactOnly.copy(grid = Um(5_000)),
        )) {
            val result = cascade.decideWithBackgroundRefinement(input, budget) {}
            assertEquals(Proof.INCOMPLETE, assertIs<Verdict.Unresolved>(result.verdict).basis.proof)
            assertNull(result.refinement)
        }
    }
}
