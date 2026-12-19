package com.onelastcut.core.planning

import com.onelastcut.core.model.Band
import com.onelastcut.core.model.BorderEdge
import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.Change
import com.onelastcut.core.model.ClothEdgeId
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
import com.onelastcut.core.solver.BitLayoutSolver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking

class FlatRelaxationTest {
    private val budget = Budget(10_000, 100_000)
    private val solver = BitLayoutSolver()
    private val panel = PieceId("one-way-panel")
    private val tab = PieceId("tab")
    private val left = ClothEdgeId("left")
    private val requiredBorder = BorderEdge(LineUm(point(2, 8), point(38, 8)), left, Um(13))
    private val input = Problem(
        cloth = rect(-21, -1, 11, 71),
        holes = listOf(rect(1, 51, 9, 59)),
        edgeGuard = listOf(Um(1), Um(2), Um(0), Um(1), Um(0), Um(1), Um(0), Um(1)),
        flaws = listOf(rect(-19, 51, -11, 59)),
        bands = listOf(Band(left, rect(-21, 1, -5, 49))),
        repeat = PrintRepeat.Irregular,
        pieces = listOf(
            SolvePiece(panel, rect(2, 2, 38, 8), setOf(Turn.DEG_0), listOf(requiredBorder), null, null),
            SolvePiece(tab, rect(2, 2, 8, 8), setOf(Turn.DEG_0, Turn.DEG_180), emptyList(), null, null),
        ),
        pieceGap = Um(3),
        grid = Um(10),
        links = emptyList(),
    )
    private val permission = CrossGrainPermission(Change.AllowCrossGrain(panel), Turn.DEG_90)

    @Test
    fun `exact baseline and a real witness use only the specifically permitted turn`() = runBlocking<Unit> {
        // The unchanged 36 µm grainwise panel is wider than the 32 µm cloth. At 90 degrees its
        // named edge lies at x = -8, exactly the specified depth; the tab can sit at (0,0).
        val result = assertIs<FlatRelaxation.Checked>(checkFlatRelaxation(input, permission, budget))
        assertEquals(input, result.baseline.problem)
        assertEquals(Proof.NONE_ANYWHERE, assertIs<Verdict.NoFit>(result.baseline.verdict).basis.proof)
        val probe = requireNotNull(result.probe)
        val rotated = input.pieces.first().copy(turns = setOf(Turn.DEG_0, Turn.DEG_90))
        val expected = input.copy(pieces = listOf(rotated, input.pieces.last()))
        assertEquals(expected, probe.problem)
        val found = assertIs<RelaxationSelection.Found>(result.selection).relaxation
        assertEquals(permission.change, found.change)
        assertEquals(probe.verdict, found.verdict)
        val fit = assertIs<Verdict.Fits>(found.verdict)
        assertEquals(Proof.SAFE_LAYOUT, fit.basis.proof)
        assertEquals(Um(2), fit.basis.guard)
        assertEquals(input.pieceGap, fit.basis.pieceGap)
        assertEquals(Turn.DEG_90, fit.layout.placements.single { it.pieceId == panel }.turn)
        assertEquals(assertIs<Verdict.Fits>(solver.decide(expected, budget)).layout, fit.layout)
    }

    @Test
    fun `opposite quarter turn does not get the fitting sense or drop the named border`() = runBlocking<Unit> {
        val opposite = permission.copy(turn = Turn.DEG_270)
        val result = assertIs<FlatRelaxation.Checked>(checkFlatRelaxation(input, opposite, budget))
        val probe = requireNotNull(result.probe)
        assertEquals(setOf(Turn.DEG_0, Turn.DEG_270), probe.problem.pieces.first().turns)
        assertEquals(listOf(requiredBorder), probe.problem.pieces.first().borderEdges)
        assertEquals(RelaxationSelection.Inconclusive, result.selection)
        assertIs<Verdict.Tight>(probe.verdict)
    }

    @Test
    fun `permissions must name a grainwise piece and add exactly a crosswise turn`() = runBlocking<Unit> {
        val rotated = input.pieces.first().copy(turns = setOf(Turn.DEG_0, Turn.DEG_270))
        val alreadyCrosswise = input.copy(pieces = listOf(rotated, input.pieces.last()))
        assertIs<FlatRelaxation.Unsupported>(checkFlatRelaxation(alreadyCrosswise, permission, budget))
        assertIs<FlatRelaxation.Unsupported>(checkFlatRelaxation(input, permission.copy(turn = Turn.DEG_180), budget))
        val unknown = permission.copy(change = Change.AllowCrossGrain(PieceId("unknown")))
        assertIs<FlatRelaxation.Unsupported>(checkFlatRelaxation(input, unknown, budget))
        val linked = input.copy(links = listOf(Link.SameTurn(panel, tab)))
        assertIs<FlatRelaxation.Unsupported>(checkFlatRelaxation(linked, permission, budget))
    }

    @Test
    fun `real proof the added orientation cannot fit does not offer a relaxation`() = runBlocking<Unit> {
        val square = input.pieces.first().copy(cutLine = rect(2, 2, 38, 38), borderEdges = emptyList())
        val tooWideEitherWay = input.copy(pieces = listOf(square, input.pieces.last()))
        val result = assertIs<FlatRelaxation.Checked>(checkFlatRelaxation(tooWideEitherWay, permission, budget))
        assertEquals(Proof.NONE_ANYWHERE, assertIs<Verdict.NoFit>(requireNotNull(result.probe).verdict).basis.proof)
        assertEquals(RelaxationSelection.NoFitInFamily, result.selection)
    }

    @Test
    fun `tight or fitting unchanged layout does not start a probe`() = runBlocking<Unit> {
        val pocket = input.copy(
            cloth = rect(0, 0, 42, 42),
            holes = emptyList(),
            edgeGuard = List(4) { Um(1) },
            flaws = emptyList(),
            bands = emptyList(),
            pieces = listOf(input.pieces.first().copy(cutLine = rect(0, 0, 40, 40), borderEdges = emptyList())),
        )
        val roomy = pocket.copy(cloth = rect(-1, -1, 81, 81))
        for ((baseline, expected) in listOf(pocket to Proof.NONE_ON_GRID, roomy to Proof.SAFE_LAYOUT)) {
            val result = assertIs<FlatRelaxation.Checked>(checkFlatRelaxation(baseline, permission, budget))
            assertEquals(expected, result.baseline.verdict.basis.proof)
            assertEquals(RelaxationSelection.Inconclusive, result.selection)
            assertNull(result.probe)
        }
    }

    @Test
    fun `node cap does not restart after actual baseline`() = runBlocking<Unit> {
        val miss = assertIs<Verdict.NoFit>(solver.decide(input, budget))
        assertTrue(miss.basis.nodes > 0)
        val cap = budget.copy(nodes = miss.basis.nodes)
        val result = assertIs<FlatRelaxation.Checked>(checkFlatRelaxation(input, permission, cap))
        assertEquals(Proof.NONE_ANYWHERE, result.baseline.verdict.basis.proof)
        assertEquals(RelaxationSelection.Inconclusive, result.selection)
        assertNull(result.probe)
    }

    @Test
    fun `unfinished actual probe never becomes evidence of a miss`() = runBlocking<Unit> {
        val miss = assertIs<Verdict.NoFit>(solver.decide(input, budget))
        val cap = budget.copy(nodes = miss.basis.nodes + 1)
        val result = assertIs<FlatRelaxation.Checked>(checkFlatRelaxation(input, permission, cap))
        assertIs<Verdict.Unresolved>(requireNotNull(result.probe).verdict)
        assertEquals(RelaxationSelection.Inconclusive, result.selection)
    }

    @Test
    fun `preexisting interruption is not accepted as checked evidence`() = runBlocking<Unit> {
        Thread.currentThread().interrupt()
        try {
            assertFailsWith<CancellationException> { checkFlatRelaxation(input, permission, budget) }
        } finally {
            Thread.interrupted()
        }
    }

    private fun point(x: Long, y: Long) = PointUm(Um(x), Um(y))
    private fun rect(x0: Long, y0: Long, x1: Long, y1: Long) = PolygonUm(
        listOf(point(x0, y0), point(x1, y0), point(x1, y1), point(x0, y1)),
    )
}
