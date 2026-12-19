package com.onelastcut.core.planning

import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.TransformUm
import com.onelastcut.core.geometry.coversWithClearance
import com.onelastcut.core.geometry.isSeparatedFrom
import com.onelastcut.core.model.BorderEdge
import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.ClothEdgeId
import com.onelastcut.core.model.FoldMark
import com.onelastcut.core.model.LineUm
import com.onelastcut.core.model.Link
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.SolvePiece
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VecUm
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class LengthwiseFoldSearchTest {
    @Test
    fun `backtracks to fit both pieces around a reflected flaw`() = runBlocking<Unit> {
        val short = half("a-short", 6)
        val long = half("b-long", 8)
        val flaw = rect(8, 9, 10, 11)
        // Fitting the first piece at x=0 leaves no slot for the second.
        val p = input(short, long).copy(flaws = listOf(flaw))
        val result = assertIs<LengthwiseFoldLayout.Verified>(search(p))
        val byId = result.placements.associateBy { it.pieceId }
        assertEquals(point(10, 8), byId.getValue(short.id).at)
        assertEquals(point(0, 8), byId.getValue(long.id).at)
        assertEquals(result, search(p.copy(pieces = p.pieces.reversed())))
        val whole = result.placements.map { witness ->
            val piece = p.pieces.single { it.id == witness.pieceId }
            val place = TransformUm(witness.turn, VecUm(witness.at.x, witness.at.y))
            assertEquals(place.apply(piece.cutLine).valueOrNull(), witness.cut.placedHalf)
            val reflection = TransformUm(translation = VecUm(Um(0), mm(16)), reflected = true)
            assertEquals(reflection.apply(witness.cut.placedHalf).valueOrNull(), witness.cut.reflectedHalf)
            val unfolded = PolygonRegionUm(witness.cut.unfoldedCutLine)
            for (layer in listOf(witness.cut.placedHalf, witness.cut.reflectedHalf)) {
                assertTrue(unfolded.coversWithClearance(PolygonRegionUm(layer)))
            }
            assertTrue(PolygonRegionUm(p.cloth).coversWithClearance(unfolded))
            assertTrue(PolygonRegionUm(flaw).isSeparatedFrom(unfolded))
            unfolded
        }
        assertTrue(whole[0].isSeparatedFrom(whole[1]))
    }

    @Test
    fun `finds exact piece contacts even when they are off the search grid`() = runBlocking<Unit> {
        val p = input(half("a", 5), half("b", 5), half("c", 5)).copy(grid = mm(16), pieceGap = Um(500))
        val result = assertIs<LengthwiseFoldLayout.Verified>(search(p))
        assertEquals(listOf(Um(0), Um(5_500), Um(11_000)), result.placements.map { it.at.x })
    }

    @Test
    fun `never mixes fold faces or relaxes the unfolded gap`() = runBlocking<Unit> {
        val a = half("a", 8)
        val b = half("b", 8)
        assertIs<LengthwiseFoldLayout.Verified>(search(input(a, b)))
        assertWarning(LengthwiseFoldLayout.Reason.NO_WITNESS, input(a, b).copy(pieceGap = Um(1)))
        assertWarning(LengthwiseFoldLayout.Reason.NO_WITNESS, input(a, b.copy(turns = setOf(Turn.DEG_180))))
        val flexible = b.copy(turns = setOf(Turn.DEG_180, Turn.DEG_0))
        val result = assertIs<LengthwiseFoldLayout.Verified>(search(input(a, flexible)))
        assertTrue(result.placements.all { it.turn == Turn.DEG_0 })
    }

    @Test
    fun `reflected hole and conservative guard constrain both pieces`() = runBlocking<Unit> {
        val p = input(half("a", 6), half("b", 6)).copy(
            holes = listOf(rect(6, 9, 10, 11)), edgeGuard = List(8) { Um(0) },
        )
        assertIs<LengthwiseFoldLayout.Verified>(search(p))
        assertEquals(LengthwiseFoldLayout.Warning(LengthwiseFoldLayout.Reason.NO_WITNESS), search(p, slipGuard = Um(1)))
        assertWarning(LengthwiseFoldLayout.Reason.NO_WITNESS, p.copy(edgeGuard = List(7) { Um(0) } + Um(1)))
    }

    @Test
    fun `declared relationships are refused rather than dropped`() = runBlocking<Unit> {
        val a = half("a", 6)
        val b = half("b", 6)
        val border = BorderEdge(LineUm(point(0, -4), point(6, -4)), ClothEdgeId("selvedge"), Um(0))
        for (p in listOf(
            input(a.copy(borderEdges = listOf(border)), b),
            input(a.copy(pairOf = b.id), b.copy(pairOf = a.id)),
            input(a, b.copy(fold = null)),
            input(a, b.copy(id = a.id)),
            input(a, b).copy(links = listOf(Link.SameTurn(a.id, b.id))),
        )) {
            assertWarning(LengthwiseFoldLayout.Reason.UNSUPPORTED_INPUT, p)
        }
    }

    @Test
    fun `a bounded run never returns a partial witness`() = runBlocking<Unit> {
        val p = input(half("a", 6), half("b", 6))
        assertEquals(
            LengthwiseFoldLayout.Warning(LengthwiseFoldLayout.Reason.BUDGET_EXHAUSTED),
            search(p, budget = Budget(10_000, 1)),
        )
    }

    private suspend fun assertWarning(reason: LengthwiseFoldLayout.Reason, p: Problem) {
        assertEquals(LengthwiseFoldLayout.Warning(reason), search(p))
    }

    private suspend fun search(p: Problem, slipGuard: Um = Um(0), budget: Budget = Budget(10_000, 200)) =
        searchLengthwiseFold(p, crease, slipGuard, budget)

    private val crease = LineUm(point(0, 8), point(16, 8))
    private fun half(id: String, length: Int) = SolvePiece(
        PieceId(id), rect(0, -4, length, 0), setOf(Turn.DEG_0), emptyList(),
        FoldMark(LineUm(point(0, 0), point(length, 0)), listOf(crease)), null,
    )

    private fun input(vararg pieces: SolvePiece) = Problem(
        rect(0, 0, 16, 16), emptyList(), List(4) { Um(0) }, emptyList(), emptyList(),
        PrintRepeat.None, pieces.toList(), Um(0), mm(2), emptyList(),
    )

    private fun rect(x0: Int, y0: Int, x1: Int, y1: Int) =
        PolygonUm(listOf(point(x0, y0), point(x1, y0), point(x1, y1), point(x0, y1)))

    private fun point(x: Int, y: Int) = PointUm(mm(x), mm(y))
    private fun mm(value: Int) = Um(value * 1_000L)
}
