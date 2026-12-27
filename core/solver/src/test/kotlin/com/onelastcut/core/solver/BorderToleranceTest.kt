package com.onelastcut.core.solver

import com.onelastcut.core.geometry.TransformUm
import com.onelastcut.core.model.Band
import com.onelastcut.core.model.BorderEdge
import com.onelastcut.core.model.ClothEdgeId
import com.onelastcut.core.model.LineUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VecUm
import com.onelastcut.core.model.Verdict
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** One 200 mm square whose lower edge must sit 20 mm in from the border side of a 600 mm wide cloth, on a 5 mm grid. */
class BorderToleranceTest {
    private val solver = BitLayoutSolver()
    private val border = ClothEdgeId("border")

    private fun hemOn(cloth: PolygonUm, band: PolygonUm): Problem {
        val base = problem(cloth, listOf(rect(0, 0, 200_000, 200_000)), grid = 5_000, guard = 5_000)
        val hem = BorderEdge(LineUm(point(0, 0), point(200_000, 0)), border, Um(20_000))
        return base.copy(
            bands = listOf(Band(border, band)),
            pieces = listOf(base.pieces.single().copy(borderEdges = listOf(hem))),
        )
    }

    private fun straight(edgeY: Long, bandDepth: Long = 60_000) =
        hemOn(rect(0, edgeY, 600_000, 400_000), rect(0, edgeY, 600_000, edgeY + bandDepth))

    private suspend fun decide(input: Problem, tolerance: Long): Verdict {
        val side = LineUm(input.cloth.vertices[0], input.cloth.vertices[1])
        return solver.decide(input, budget, listOf(BandReferenceSegment(border, side, Um(tolerance))))
    }

    private fun depthOf(input: Problem, verdict: Verdict): Long =
        assertIs<Verdict.Fits>(verdict).layout.placements.single().at.y.value - input.cloth.vertices[0].y.value

    @Test
    fun `a border side one millimetre off the lattice fits within one millimetre of edge doubt`() = runBlocking<Unit> {
        assertEquals(20_000, depthOf(straight(0), decide(straight(0), 0)))
        val shifted = straight(1_000)
        assertIs<Verdict.Tight>(decide(shifted, 0))
        assertIs<Verdict.Tight>(decide(shifted, 999))
        assertEquals(19_000, depthOf(shifted, decide(shifted, 1_000)))
    }

    @Test
    fun `a side slanting a tenth of a millimetre is measured instead of refused`() = runBlocking<Unit> {
        val slanted = PolygonUm(listOf(point(0, 0), point(600_000, 100), point(600_000, 400_000), point(0, 400_000)))
        val band = PolygonUm(listOf(point(0, 0), point(600_000, 100), point(600_000, 60_000), point(0, 60_000)))
        val input = hemOn(slanted, band)
        assertContains(assertIs<Verdict.Unresolved>(decide(input, 0)).reason, "does not span the band")
        assertEquals(20_000, depthOf(input, decide(input, 100)))
    }

    @Test
    fun `a band read a fraction off the cloth side still follows it`() = runBlocking<Unit> {
        val input = hemOn(rect(0, 0, 600_000, 400_000), rect(0, 80, 600_000, 60_000))
        assertContains(assertIs<Verdict.Unresolved>(decide(input, 79)).reason, "positive-length boundary")
        assertIs<Verdict.Fits>(decide(input, 80))
    }

    @Test
    fun `a genuinely misplaced border is still refused at the largest tolerance`() = runBlocking<Unit> {
        val largest = BORDER_TOLERANCE_CAP.value
        val side = LineUm(point(0, 0), point(600_000, 0))
        val geometry = BorderBandGeometry(rect(0, 0, 600_000, 400_000), rect(0, 0, 600_000, 60_000), side, largest)
        val rule = straight(0).pieces.single().borderEdges.single()
        fun hemAt(y: Long) = geometry.matches(rule, TransformUm(translation = VecUm(Um(5_000), Um(y))))
        assertTrue(hemAt(20_000 - largest) && hemAt(20_000 + largest))
        assertFalse(hemAt(20_000 - largest - 1) || hemAt(20_000 + largest + 1))
        val otherSide = straight(0).copy(bands = listOf(Band(border, rect(0, 340_000, 600_000, 400_000))))
        assertContains(assertIs<Verdict.Unresolved>(decide(otherSide, largest)).reason, "positive-length boundary")
        val farBand = straight(0).copy(bands = listOf(Band(border, rect(0, largest + 1, 600_000, 60_000))))
        assertContains(assertIs<Verdict.Unresolved>(decide(farBand, largest)).reason, "positive-length boundary")
    }

    @Test
    fun `the tolerance is taken off the band so the hem stays on border cloth`() = runBlocking<Unit> {
        // The hem sits 20 mm in. A band 22 mm deep leaves it 2 mm, which a 2 mm doubt uses up and 2.001 mm exceeds.
        val narrow = straight(0, bandDepth = 22_000)
        assertIs<Verdict.Fits>(decide(narrow, 0))
        assertIs<Verdict.Fits>(decide(narrow, 2_000))
        assertIs<Verdict.Tight>(decide(narrow, 2_001))
    }

    @Test
    fun `tolerance follows the edge doubt up to a cap the solver enforces`() = runBlocking<Unit> {
        assertEquals(Um(0), borderTolerance(Um(0)))
        assertEquals(Um(1_200), borderTolerance(Um(1_200)))
        assertEquals(BORDER_TOLERANCE_CAP, borderTolerance(Um(9_000)))
        for (tolerance in listOf(-1, BORDER_TOLERANCE_CAP.value + 1)) {
            assertContains(assertIs<Verdict.Unresolved>(decide(straight(0), tolerance)).reason, "border tolerance")
        }
    }
}
