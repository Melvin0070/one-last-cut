package com.onelastcut.core.solver

import com.onelastcut.core.model.Band
import com.onelastcut.core.model.BorderEdge
import com.onelastcut.core.model.ClothEdgeId
import com.onelastcut.core.model.LineUm
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.runBlocking

class BandReferenceSegmentTest {
    private val solver = BitLayoutSolver()
    private val id = ClothEdgeId("opaque")
    private val corner = Band(id, rect(-1, -1, 25, 25))
    private val bottom = BandReferenceSegment(id, LineUm(point(-1, -1), point(61, -1)))
    private val left = BandReferenceSegment(id, LineUm(point(-1, -1), point(-1, 41)))

    private fun constrained(turn: Turn = Turn.DEG_0): Problem {
        val base = problem(rect(-1, -1, 61, 41), listOf(rect(2, 2, 8, 8)))
        val rule = BorderEdge(LineUm(point(2, 2), point(8, 2)), id, Um(13))
        return base.copy(
            bands = listOf(corner),
            pieces = listOf(base.pieces.single().copy(turns = setOf(turn), borderEdges = listOf(rule))),
        )
    }

    @Test
    fun `the same corner band fits only along the explicit reference for each allowed turn`() = runBlocking<Unit> {
        for ((turn, matches, other, expected) in listOf(
            Case(Turn.DEG_0, bottom, left, point(0, 10)),
            Case(Turn.DEG_270, left, bottom, point(10, 10)),
        )) {
            val input = constrained(turn)
            val fit = assertIs<Verdict.Fits>(solver.decide(input, budget, listOf(matches)))
            assertEquals(expected, fit.layout.placements.single().at)
            assertEquals(turn, fit.layout.placements.single().turn)
            val mismatch = assertIs<Verdict.Tight>(solver.decide(input, budget, listOf(other)))
            assertEquals(Proof.NONE_ON_GRID, mismatch.basis.proof)
        }
    }

    @Test
    fun `endpoint order and outer winding do not change the inward side`() = runBlocking<Unit> {
        val input = constrained()
        val reversedCloth = input.copy(cloth = PolygonUm(input.cloth.vertices.reversed()))
        val reversedReference = bottom.copy(segment = LineUm(bottom.segment.to, bottom.segment.from))
        val fit = assertIs<Verdict.Fits>(solver.decide(reversedCloth, budget, listOf(reversedReference)))
        assertEquals(point(0, 10), fit.layout.placements.single().at)
    }

    @Test
    fun `ambiguous band with no hint is refused by either entry point`() = runBlocking<Unit> {
        val input = constrained()
        for (verdict in listOf(solver.decide(input, budget), solver.decide(input, budget, emptyList()))) {
            assertRefused(verdict, "missing or ambiguous")
        }
    }

    @Test
    fun `invalid references are refused without inferring a substitute`() = runBlocking<Unit> {
        val input = constrained().copy(bands = listOf(corner.copy(polygon = rect(1, -1, 25, 25))))
        assertIs<Verdict.Fits>(solver.decide(input, budget))
        for (segment in listOf(
            LineUm(point(-1, -1), point(60, -1)),
            LineUm(point(1, -1), point(25, -1)),
            LineUm(point(-1, -1), point(61, 41)),
        )) {
            assertRefused(solver.decide(input, budget, listOf(bottom.copy(segment = segment))), "outer-ring segment")
        }
        val pointReference = bottom.copy(segment = LineUm(bottom.segment.from, bottom.segment.from))
        assertRefused(solver.decide(input, budget, listOf(pointReference)), "Invalid explicit border reference")
        assertRefused(solver.decide(input, budget, listOf(left)), "positive-length boundary")
    }

    @Test
    fun `corner point contact alone is not a shared segment`() = runBlocking<Unit> {
        val triangle = PolygonUm(listOf(point(-1, -1), point(25, -1), point(25, 25)))
        val input = constrained().copy(bands = listOf(corner.copy(polygon = triangle)))
        assertRefused(solver.decide(input, budget, listOf(left)), "positive-length boundary")
    }

    @Test
    fun `positive overlap is insufficient when the band extends past the selected segment`() = runBlocking<Unit> {
        val cloth = PolygonUm(listOf(point(0, 0), point(30, 0), point(50, 20), point(50, 50), point(0, 50)))
        val band = PolygonUm(listOf(point(10, 0), point(25, 0), point(40, 20), point(10, 20)))
        val input = constrained().copy(cloth = cloth, edgeGuard = List(5) { Um(0) }, bands = listOf(Band(id, band)))
        val reference = BandReferenceSegment(id, LineUm(point(0, 0), point(30, 0)))
        assertRefused(solver.decide(input, budget, listOf(reference)), "does not span the band")
    }

    @Test
    fun `selected reference does not override the guard on its boundary`() = runBlocking<Unit> {
        val input = constrained().copy(edgeGuard = listOf(Um(14), Um(0), Um(0), Um(0)))
        assertIs<Verdict.Tight>(solver.decide(input, budget, listOf(bottom)))
        assertRefused(solver.decide(input, budget), "missing or ambiguous")
    }

    @Test
    fun `duplicate and extraneous references are refused`() = runBlocking<Unit> {
        val input = constrained()
        assertRefused(solver.decide(input, budget, listOf(bottom, left)), "Duplicate explicit border reference")
        val otherId = ClothEdgeId("inactive")
        val unusedBand = input.copy(bands = input.bands + corner.copy(edge = otherId))
        for (candidate in listOf(input, unusedBand)) {
            assertRefused(
                solver.decide(candidate, budget, listOf(bottom, bottom.copy(band = otherId))),
                "Extraneous explicit border reference",
            )
        }
    }

    private fun assertRefused(verdict: Verdict, reason: String) {
        val refusal = assertIs<Verdict.Unresolved>(verdict)
        assertEquals(Proof.INCOMPLETE, refusal.basis.proof)
        assertContains(refusal.reason, reason)
    }

    private data class Case(
        val turn: Turn,
        val matches: BandReferenceSegment,
        val other: BandReferenceSegment,
        val expected: PointUm,
    )
}
