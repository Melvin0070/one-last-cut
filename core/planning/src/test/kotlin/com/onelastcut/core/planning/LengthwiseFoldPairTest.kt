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
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

class LengthwiseFoldPairTest {
    @Test
    fun `fold input snapshot detaches nested caller collections`() {
        val turns = mutableSetOf(Turn.DEG_0)
        val creases = mutableListOf(crease)
        val vertices = source.cutLine.vertices.toMutableList()
        val obstacle = rect(12, 10, 14, 12).vertices.toMutableList()
        val boundary = rect(0, 0, 16, 16).vertices.toMutableList()
        val p = input(
            source.copy(cutLine = PolygonUm(vertices), turns = turns), twin,
            half.copy(fold = half.fold!!.copy(onto = creases)),
        ).copy(cloth = PolygonUm(boundary), holes = listOf(PolygonUm(obstacle)))
        val snapshot = requireNotNull(p.foldSnapshot())
        listOf(vertices, obstacle, boundary).forEach { it.clear() }
        turns.clear()
        creases.clear()
        assertEquals(source.cutLine, snapshot.pieces.first().cutLine)
        assertEquals(setOf(Turn.DEG_0), snapshot.pieces.first().turns)
        assertEquals(listOf(crease), snapshot.pieces.last().fold?.onto)
        assertEquals(rect(0, 0, 16, 16), snapshot.cloth)
        assertEquals(rect(12, 10, 14, 12), snapshot.holes.single())
    }

    @Test
    fun `verified pair and half evidence cannot be changed through collection casts`() = runBlocking<Unit> {
        val vertices = source.cutLine.vertices.toMutableList()
        val p = input(source.copy(cutLine = PolygonUm(vertices)), twin, half)
        val witness = assertIs<LengthwiseFoldLayout.Verified>(search(p))
        vertices.clear()
        val pair = witness.pairs.single()
        val cut = witness.placements.single().cut
        for (ring in listOf(pair.front.cut, pair.back.cut, cut.placedHalf, cut.reflectedHalf, cut.unfoldedCutLine)) {
            assertTrue(ring.vertices.isNotEmpty())
            assertFailsWith<UnsupportedOperationException> { (ring.vertices as MutableList).clear() }
        }
        assertFailsWith<UnsupportedOperationException> { (witness.placements as MutableList).clear() }
        assertFailsWith<UnsupportedOperationException> { (witness.pairs as MutableList).clear() }
    }

    @Test
    fun `fold halves and a shifted asymmetric twin pair replay exactly on original layers`() = runBlocking<Unit> {
        val problem = input(source, twin, half).copy(links = listOf(Link.SameTurn(twin.id, source.id)))
        val result = assertIs<LengthwiseFoldLayout.Verified>(search(problem))
        val pair = result.pairs.single()
        assertEquals(setOf(source.id, twin.id), setOf(pair.front.pieceId, pair.back.pieceId))
        assertEquals(Turn.DEG_0, pair.front.turn)
        assertEquals(pair.front.turn, pair.back.turn)
        assertTrue(pair.front.cut.vertices.all { it.y.value <= crease.from.y.value })
        assertTrue(pair.back.cut.vertices.all { it.y.value >= crease.from.y.value })
        val reflection = TransformUm(translation = VecUm(Um(0), mm(16)), reflected = true)
        val foldedBack = reflection.apply(pair.back.cut).valueOrNull()!!
        assertEquals(pair.front.cut.vertices.toSet(), foldedBack.vertices.toSet())
        for (layer in listOf(pair.front, pair.back)) {
            val exactPiece = problem.pieces.single { it.id == layer.pieceId }
            val transform = TransformUm(layer.turn, VecUm(layer.at.x, layer.at.y))
            assertEquals(transform.apply(exactPiece.cutLine).valueOrNull(), layer.cut)
        }
        val cuts = listOf(pair.front.cut, pair.back.cut, result.placements.single().cut.unfoldedCutLine)
            .map(::PolygonRegionUm)
        for ((i, cut) in cuts.withIndex()) {
            assertTrue(PolygonRegionUm(problem.cloth).coversWithClearance(cut))
            assertTrue(cuts.take(i).all { it.isSeparatedFrom(cut, problem.pieceGap) })
        }
        assertEquals(result, search(problem.copy(pieces = problem.pieces.reversed())))
    }

    @Test
    fun `a flaw or a hole on either original layer blocks a paired cut`() = runBlocking<Unit> {
        val p = input(source, twin)
        for (obstacle in listOf(rect(0, 0, 16, 8), rect(0, 8, 16, 16))) {
            warning(LengthwiseFoldLayout.Reason.NO_WITNESS, search(p.copy(flaws = listOf(obstacle))))
        }
        val lowerHole = rect(1, 9, 15, 15)
        warning(
            LengthwiseFoldLayout.Reason.NO_WITNESS,
            search(p.copy(holes = listOf(lowerHole), edgeGuard = List(8) { Um(0) })),
        )
        warning(LengthwiseFoldLayout.Reason.NO_WITNESS, search(p, slip = mm(5)))
    }

    @Test
    fun `proper 180 degree placements of shifted twins still reflect across the cloth crease`() = runBlocking<Unit> {
        val p = input(source.copy(turns = setOf(Turn.DEG_180)), twin.copy(turns = setOf(Turn.DEG_180)))
        val pair = assertIs<LengthwiseFoldLayout.Verified>(search(p)).pairs.single()
        val reflection = TransformUm(translation = VecUm(Um(0), mm(16)), reflected = true)
        assertEquals(pair.front.cut.vertices.toSet(), reflection.apply(pair.back.cut).valueOrNull()!!.vertices.toSet())
        for (layer in listOf(pair.front, pair.back)) {
            assertEquals(Turn.DEG_180, layer.turn)
            val outline = p.pieces.single { it.id == layer.pieceId }.cutLine
            val proper = TransformUm(Turn.DEG_180, VecUm(layer.at.x, layer.at.y))
            assertEquals(proper.apply(outline).valueOrNull(), layer.cut)
        }
    }

    @Test
    fun `never drops a border rule or turns a one way twin upside down`() = runBlocking<Unit> {
        val border = BorderEdge(LineUm(point(0, 0), point(7, 0)), ClothEdgeId("selvedge"), Um(0))
        warning(
            LengthwiseFoldLayout.Reason.UNSUPPORTED_INPUT,
            search(input(source.copy(borderEdges = listOf(border)), twin)),
        )
        warning(
            LengthwiseFoldLayout.Reason.NO_WITNESS,
            search(input(source, twin.copy(turns = setOf(Turn.DEG_180)))),
        )
    }

    @Test
    fun `rejects same hand outlines and ambiguous relationships`() = runBlocking<Unit> {
        warning(
            LengthwiseFoldLayout.Reason.UNSUPPORTED_INPUT,
            search(input(source, twin.copy(cutLine = source.cutLine))),
        )
        warning(LengthwiseFoldLayout.Reason.UNSUPPORTED_INPUT, search(input(source, twin.copy(pairOf = null))))
        warning(
            LengthwiseFoldLayout.Reason.UNSUPPORTED_INPUT,
            search(input(source, twin, half.copy(pairOf = source.id))),
        )
        val p = input(source, twin, half)
        warning(
            LengthwiseFoldLayout.Reason.UNSUPPORTED_INPUT,
            search(p.copy(links = listOf(Link.SameTurn(half.id, source.id)))),
        )
    }

    @Test
    fun `cannot overlap a pair and whole half or ignore the gap between twins`() = runBlocking<Unit> {
        val crease = LineUm(point(0, 4), point(7, 4))
        val tight = input(source, twin).copy(cloth = rect(0, 0, 7, 8), pieceGap = Um(0))
        assertIs<LengthwiseFoldLayout.Verified>(search(tight, fold = crease))
        warning(LengthwiseFoldLayout.Reason.NO_WITNESS, search(tight.copy(pieceGap = Um(1)), fold = crease))
        val fullHalf = half.copy(fold = FoldMark(LineUm(point(0, 0), point(7, 0)), listOf(crease)))
        warning(
            LengthwiseFoldLayout.Reason.NO_WITNESS,
            search(tight.copy(pieces = listOf(source, twin, fullHalf)), fold = crease),
        )
    }

    @Test
    fun `mixed search shares nodes and honors cancellation`() = runBlocking<Unit> {
        val p = input(source, twin, half)
        warning(LengthwiseFoldLayout.Reason.BUDGET_EXHAUSTED, search(p, budget = Budget(10_000, 1)))
        warning(LengthwiseFoldLayout.Reason.BUDGET_EXHAUSTED, search(p, budget = Budget(0, 10_000)))
        val cancelled = Job().also { it.cancel() }
        assertFailsWith<CancellationException> { withContext(cancelled) { search(p) } }
    }

    private fun warning(reason: LengthwiseFoldLayout.Reason, result: LengthwiseFoldLayout) =
        assertEquals(LengthwiseFoldLayout.Warning(reason), result)

    private suspend fun search(
        problem: Problem,
        fold: LineUm = crease,
        slip: Um = Um(0),
        budget: Budget = Budget(10_000, 10_000),
    ) = searchLengthwiseFold(problem, fold, slip, budget)

    private val crease = LineUm(point(0, 8), point(16, 8))
    private val source = SolvePiece(
        PieceId("sleeve"), PolygonUm(listOf(point(0, 0), point(7, 0), point(7, 4), point(3, 4), point(0, 2))),
        setOf(Turn.DEG_0), emptyList(), null, PieceId("sleeve-twin"),
    )
    private val twin = SolvePiece(
        PieceId("sleeve-twin"), PolygonUm(listOf(point(3, 6), point(7, 6), point(7, 10), point(0, 10), point(0, 8))),
        setOf(Turn.DEG_0), emptyList(), null, PieceId("sleeve"),
    )
    private val half = SolvePiece(
        PieceId("front"), rect(0, -4, 7, 0), setOf(Turn.DEG_0), emptyList(),
        FoldMark(LineUm(point(0, 0), point(7, 0)), listOf(crease)), null,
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
