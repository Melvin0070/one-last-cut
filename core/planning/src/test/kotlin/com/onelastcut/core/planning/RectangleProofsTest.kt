package com.onelastcut.core.planning

import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Shortfall
import com.onelastcut.core.model.SolvePiece
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.solver.BitLayoutSolver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class RectangleProofsTest {
    private fun problem(cloth: PolygonUm, piece: PolygonUm, turns: Set<Turn> = setOf(Turn.DEG_0)) = Problem(
        cloth, emptyList(), List(4) { Um(10_000) }, emptyList(), emptyList(), PrintRepeat.None,
        List(4) { SolvePiece(PieceId("piece$it"), piece, turns, emptyList(), null, null) },
        Um(3_000), Um(10_000), emptyList(),
    )

    @Test
    fun `area lower bound ignores gaps and a missed column layout alone cannot refuse an order`() {
        val square = mmBox(0, 0, 100, 100)
        val short = problem(mmBox(0, 0, 219, 220), square)
        assertEquals(Shortfall.Area(220, Um(1_000)), short.sizeShortfall())
        assertEquals(Um(220_000), short.minimumLength())
        val justEnoughArea = problem(mmBox(0, 0, 220, 220), square)
        assertNull(justEnoughArea.sizeShortfall())
        assertTrue(justEnoughArea.rowLayouts().shortestFirst.isEmpty())
        val blocked = problem(mmBox(0, 0, 500, 250), square).copy(flaws = listOf(mmBox(0, 0, 150, 250)))
        val layouts = blocked.rowLayouts().shortestFirst
        assertTrue(layouts.isNotEmpty())
        assertTrue(layouts.all { layout -> layout.placements.all { it.at.x.value >= 150_000L } })
        assertTrue(layouts.all { blocked.placedCutLines(it) != null })
    }

    @Test
    fun `area is short only past the exact micrometre`() {
        // Four 100 mm squares fill 200 mm of a cloth with a 0.5 mm guard, so 201 mm is the exact bound.
        fun stock(length: Long) = problem(mmBox(0, 0, 1, 1), mmBox(0, 0, 100, 100)).copy(
            cloth = PolygonUm(
                listOf(0L to 0L, length to 0L, length to 201_000L, 0L to 201_000L)
                    .map { (x, y) -> PointUm(Um(x), Um(y)) },
            ),
            edgeGuard = List(4) { Um(500) },
        )
        assertEquals(Um(1), assertIs<Shortfall.Area>(stock(200_999).sizeShortfall()).shortLength)
        assertNull(stock(201_000).sizeShortfall())
    }

    @Test
    fun `size refusals are never above a size where the full search still finds a fit`() = runBlocking<Unit> {
        // Two wedges make a rectangle only when one of them is turned, the tightest case for the area bound.
        val wedge = PolygonUm(mmBox(0, 0, 200, 100).vertices.filterIndexed { i, _ -> i != 2 })
        var fits = 0
        for (length in 60L..500L step 40) {
            for (width in 60L..500L step 40) {
                val problem = problem(mmBox(0, 0, length, width), wedge, setOf(Turn.DEG_0, Turn.DEG_180))
                if (BitLayoutSolver().decide(problem, Budget(20_000, 200_000)) is Verdict.Fits) {
                    fits++
                    assertNull(problem.sizeShortfall(), "$length x $width fits")
                    assertTrue(assertNotNull(problem.minimumLength()).value <= length * 1_000)
                }
            }
        }
        assertTrue(fits > 0)
    }

    @Test
    fun `pieces with a quarter turn are left to the search`() {
        val problem = problem(mmBox(0, 0, 300, 60), mmBox(0, 0, 30, 100), setOf(Turn.DEG_0, Turn.DEG_90))
        assertNull(problem.sizeShortfall())
        assertNull(problem.minimumLength())
    }
}
