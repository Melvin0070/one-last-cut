package com.onelastcut.core.planning

import com.onelastcut.core.model.Band
import com.onelastcut.core.model.BorderEdge
import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.Change
import com.onelastcut.core.model.ClothEdgeId
import com.onelastcut.core.model.LineUm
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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking

class FlatDiagnosticsTest {
    private val budget = Budget(10_000, 100_000)
    private val sleeve = PieceId("sleeve")
    private val original = Problem(
        rect(-1, -1, 31, 71), emptyList(), List(4) { Um(0) }, emptyList(), emptyList(), PrintRepeat.None,
        listOf(SolvePiece(sleeve, rect(2, 2, 68, 8), setOf(Turn.DEG_0), emptyList(), null, null)),
        Um(0), Um(10), emptyList(),
    )

    @Test
    fun `actual negative of the first redraft permits the next safe redraft to be offered`() = runBlocking<Unit> {
        val result = assertIs<FlatDiagnostics.Checked>(
            diagnoseFlat(original, budget, 8, listOf(redraft(55), redraft(25))),
        )
        assertEquals(Proof.NONE_ANYWHERE, result.baseline.verdict.basis.proof)
        assertEquals(ShortfallDetection.SinglePiece(sleeve), result.conflict)
        val dimensions = assertNotNull(result.singlePieceDimensions)
        assertEquals(Um(66), dimensions.cutLineBounds.width)
        assertEquals(Um(30), assertNotNull(dimensions.largestClearGridRectangle).width)
        assertEquals(
            listOf(Proof.NONE_ANYWHERE, Proof.SAFE_LAYOUT),
            result.relaxationProbes.map {
                it.solve.verdict.basis.proof
            },
        )
        val found = assertIs<RelaxationSelection.Found>(result.selection)
        assertEquals(Change.ShortenSleeve(Um(25)), found.relaxation.change)
        assertEquals(result.relaxationProbes.last().solve.verdict, found.relaxation.verdict)
    }

    @Test
    fun `a tight earlier step blocks any later minimum claim`() = runBlocking<Unit> {
        val result = assertIs<FlatDiagnostics.Checked>(
            diagnoseFlat(original, budget, 8, listOf(redraft(31), redraft(25))),
        )
        assertIs<Verdict.Tight>(result.relaxationProbes.single().solve.verdict)
        assertEquals(RelaxationSelection.Inconclusive, result.selection)
    }

    @Test
    fun `border-only obstruction never authorizes any relaxation`() = runBlocking<Unit> {
        val edge = ClothEdgeId("left")
        val piece = original.pieces.single().copy(
            cutLine = rect(2, 2, 8, 8),
            borderEdges = listOf(BorderEdge(LineUm(point(2, 2), point(2, 8)), edge, Um(100))),
        )
        val constrained = original.copy(
            pieces = listOf(piece), bands = listOf(Band(edge, rect(-1, 2, 8, 58))),
        )
        val result = assertIs<FlatDiagnostics.Checked>(diagnoseFlat(constrained, budget, 8, emptyList()))
        assertIs<Verdict.Tight>(result.baseline.verdict)
        assertNull(result.conflict)
        assertEquals(emptyList(), result.relaxationProbes)
    }

    @Test
    fun `isolated area lower bound and conflict are separate evidence`() = runBlocking<Unit> {
        val cloth = original.copy(
            cloth = rect(0, 0, 20_000, 20_000),
            holes = listOf(rect(5_000, 5_000, 15_000, 15_000)),
            edgeGuard = List(8) { Um(0) },
            pieces = listOf(original.pieces.single().copy(cutLine = rect(0, 0, 25_000, 16_000))),
            grid = Um(2_000),
        )
        val result = assertIs<FlatDiagnostics.Checked>(diagnoseFlat(cloth, budget, 8, emptyList()))
        assertEquals(100L, assertNotNull(result.area).shortMm2)
        assertEquals(Um(5_000), assertNotNull(result.area).shortLength)
        assertEquals(ShortfallDetection.SinglePiece(sleeve), result.conflict)
    }

    @Test
    fun `the shared probe cap prevents continuing from a proven earlier miss`() = runBlocking<Unit> {
        val result = assertIs<FlatDiagnostics.Checked>(
            diagnoseFlat(original, budget, 1, listOf(redraft(55), redraft(25))),
        )
        assertEquals(Proof.NONE_ANYWHERE, result.relaxationProbes.single().solve.verdict.basis.proof)
        assertEquals(RelaxationSelection.Inconclusive, result.selection)
    }

    @Test
    fun `a redraft with altered safety is refused rather than compared`() = runBlocking<Unit> {
        val approved = redraft(25)
        val invalid = approved.copy(problem = approved.problem.copy(pieceGap = Um(1)))
        assertIs<FlatDiagnostics.Unsupported>(diagnoseFlat(original, budget, 8, listOf(invalid)))
    }

    @Test
    fun `named cross grain probe preserves all existing turns and needs a verified witness`() = runBlocking<Unit> {
        val change = Change.AllowCrossGrain(sleeve)
        val result = assertIs<FlatDiagnostics.Checked>(
            diagnoseFlat(
                original, budget, 8,
                listOf(redraft(55), FlatDiagnosticStep.CrossGrain(CrossGrainPermission(change, Turn.DEG_90))),
            ),
        )
        val found = assertIs<RelaxationSelection.Found>(result.selection).relaxation
        assertEquals(change, found.change)
        val probe = result.relaxationProbes.last().solve
        assertEquals(setOf(Turn.DEG_0, Turn.DEG_90), probe.problem.pieces.single().turns)
        assertEquals(Turn.DEG_90, assertIs<Verdict.Fits>(probe.verdict).layout.placements.single().turn)
    }

    private fun redraft(width: Long) = FlatDiagnosticStep.Redraft(
        Change.ShortenSleeve(Um(width)), setOf(sleeve),
        original.copy(pieces = listOf(original.pieces.single().copy(cutLine = rect(2, 2, width + 2, 8)))),
    )

    private fun point(x: Long, y: Long) = PointUm(Um(x), Um(y))
    private fun rect(x0: Long, y0: Long, x1: Long, y1: Long) = PolygonUm(
        listOf(point(x0, y0), point(x1, y0), point(x1, y1), point(x0, y1)),
    )
}
