package com.onelastcut.core.planning

import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.RectUm
import com.onelastcut.core.model.SolvePiece
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking

class FlatRankingTest {
    @Test
    fun `real flat witness carries a reusable conservative grid rectangle`() = runBlocking<Unit> {
        val result = assertIs<RankedFlat.Checked>(rankFlat(input(), Budget(10_000, 100_000)))
        assertIs<Verdict.Fits>(result.baseline.verdict)
        val ranked = assertIs<LayoutRanking.Best>(result.ranking)
        val fit = assertIs<Verdict.Fits>(ranked.candidate.verdict)
        assertEquals(RectUm(Um(10), Um(20), Um(60), Um(20)), fit.remnant)
        assertNull(ranked.candidate.distinctTapeOffsets)
    }

    @Test
    fun `no fit sentinel never contributes a candidate`() = runBlocking<Unit> {
        val problem = input().copy(cloth = rect(0, 0, 5, 5), holes = emptyList(), edgeGuard = List(4) { Um(0) })
        val result = assertIs<RankedFlat.Checked>(rankFlat(problem, Budget(10_000, 100_000)))
        assertEquals(LayoutRanking.NoVerifiedFit, result.ranking)
        assertEquals(emptyList(), result.candidates)
    }

    private fun input() = Problem(
        cloth = rect(0, 0, 80, 50), holes = listOf(rect(41, 11, 69, 19)),
        edgeGuard = List(8) { Um(0) }, flaws = emptyList(), bands = emptyList(), repeat = PrintRepeat.None,
        pieces = listOf(SolvePiece(PieceId("panel"), rect(2, 2, 18, 8), setOf(Turn.DEG_0), emptyList(), null, null)),
        pieceGap = Um(0), grid = Um(10), links = emptyList(),
    )

    private fun rect(x0: Long, y0: Long, x1: Long, y1: Long) = PolygonUm(
        listOf(x0 to y0, x1 to y0, x1 to y1, x0 to y1).map { (x, y) -> PointUm(Um(x), Um(y)) },
    )
}
