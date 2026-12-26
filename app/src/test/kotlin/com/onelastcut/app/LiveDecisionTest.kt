package com.onelastcut.app

import com.onelastcut.core.model.Budget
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
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Test

class LiveDecisionTest {
    private val roomy = TapeInput("1800", "1300", sampleSizeM, "6")

    @Test
    fun `an order with too little area can still offer a separately verified short sleeve`() = runBlocking<Unit> {
        val input = TapeInput("720", "1200", sampleSizeM + (OrderField.SLEEVE_LENGTH to "24"), "6")
        val (long, short) = LivePlanning.solve(input)
        assertEquals(LiveDecision.AREA, long.decision)
        assertTrue(long.minimumMm > input.length.toLong())
        assertNull(long.fit)
        assertTrue(short.shorter)
        assertEquals("6", short.sleeve)
        assertNotNull(LivePlanning.replay(input, short))
        assertNull(LivePlanning.replay(input, short.copy(shorter = false)))
    }

    @Test
    fun `a short or narrow rectangle gives a measured lower bound without approving anything`() = runBlocking {
        for ((input, reason) in listOf(
            roomy.copy(width = "100") to LiveDecision.NARROW,
            roomy.copy(length = "100") to LiveDecision.SHORT,
        )) {
            val rows = LivePlanning.solve(input)
            assertEquals(listOf("8", "6"), rows.map { it.sleeve })
            rows.forEach {
                assertNull(it.fit)
                assertEquals(reason, it.decision)
                assertTrue(it.minimumMm > 100)
                assertNull(LivePlanning.replay(input, it))
            }
        }
    }

    @Test
    fun `exactly checked rows preserve spare cloth and handle rectangles beyond the raster cap`() = runBlocking {
        for (input in listOf(roomy, roomy.copy(length = "5000", width = "5000"))) {
            val rows = LivePlanning.solve(input)
            assertEquals(listOf(false, true), rows.map { it.shorter })
            rows.forEach {
                assertEquals(LiveDecision.ROWS, it.decision)
                val outlines = assertNotNull(LivePlanning.replay(input, it))
                val right = outlines.maxOf { shape -> shape.outline.vertices.maxOf { point -> point.x.value } }
                val used = (right + 10_000 + 999) / 1000
                assertEquals(input.length.toLong() - used, it.remainingMm)
                assertTrue(it.remainingMm > 0)
                assertEquals(it, Json.decodeFromString<LiveOption>(Json.encodeToString(it)))
            }
        }
    }

    @Test
    fun `an incomplete or cautious search cannot claim no fit`() = runBlocking {
        val basis = assertNotNull(LivePlanning.solve(roomy).first().fit).basis
        val incomplete = basis.copy(proof = Proof.INCOMPLETE)
        assertEquals(LiveDecision.UNKNOWN, gridDecision(Verdict.NoFit(incomplete, emptyList())))
        assertEquals(LiveDecision.UNKNOWN, gridDecision(Verdict.Unresolved(incomplete, "Time budget exhausted")))
        val grid = basis.copy(proof = Proof.NONE_ON_GRID)
        assertEquals(LiveDecision.TIGHT, gridDecision(Verdict.Tight(grid, emptyList())))
        assertEquals(LiveDecision.UNKNOWN, gridDecision(Verdict.NoFit(grid, emptyList())))
        val none = basis.copy(proof = Proof.NONE_ANYWHERE)
        assertEquals(LiveDecision.NO_FIT, gridDecision(Verdict.NoFit(none, emptyList())))
    }

    @Test
    fun `old undecided rows remain readable and unapprovable`() {
        val saved = """{"shorter":false,"sleeve":"8","fit":null,"message":"Undecided"}"""
        val option = Json.decodeFromString<LiveOption>(saved)
        assertEquals(LiveDecision.UNKNOWN, option.decision)
        assertNull(LivePlanning.replay(roomy, option))
    }

    @Test
    fun `area lower bound ignores gaps and a missed column layout alone cannot refuse an order`() {
        fun rectangle(length: Long, width: Long): PolygonUm {
            fun point(x: Long, y: Long) = PointUm(Um(x * 1000), Um(y * 1000))
            return PolygonUm(listOf(point(0, 0), point(length, 0), point(length, width), point(0, width)))
        }
        val pieces = List(4) {
            SolvePiece(PieceId("piece$it"), rectangle(100, 100), setOf(Turn.DEG_0), emptyList(), null, null)
        }
        val problem = Problem(
            rectangle(219, 220), emptyList(), List(4) { Um(10_000) }, emptyList(), emptyList(),
            PrintRepeat.None, pieces, Um(3000), Um(10_000), emptyList(),
        )
        assertEquals(LiveDecision.AREA to 220L, LiveRectangle(problem).shortfall())
        val justEnoughArea = LiveRectangle(problem.copy(cloth = rectangle(220, 220)))
        assertNull(justEnoughArea.shortfall())
        assertNull(justEnoughArea.columns())
        val blocked = LiveRectangle(problem.copy(cloth = rectangle(500, 250), flaws = listOf(rectangle(150, 250))))
        val layout = assertNotNull(blocked.columns()).layout
        assertTrue(layout.placements.all { it.at.x.value >= 150_000L })
    }

    @Test
    fun `size refusals are never above a size where the full search still finds a fit`() = runBlocking<Unit> {
        val turned = setOf(Turn.DEG_0, Turn.DEG_180)
        fun point(x: Long, y: Long) = PointUm(Um(x * 1000), Um(y * 1000))
        fun box(length: Long, width: Long) =
            PolygonUm(listOf(point(0, 0), point(length, 0), point(length, width), point(0, width)))
        // Two wedges make a rectangle only when one of them is turned, the tightest case for the area bound.
        val wedge = PolygonUm(listOf(point(0, 0), point(200, 0), point(0, 100)))
        val pieces = List(4) { SolvePiece(PieceId("piece$it"), wedge, turned, emptyList(), null, null) }
        var fits = 0
        for (length in 60L..500L step 40) {
            for (width in 60L..500L step 40) {
                val problem = Problem(
                    box(length, width), emptyList(), List(4) { Um(10_000) }, emptyList(), emptyList(),
                    PrintRepeat.None, pieces, Um(3000), Um(10_000), emptyList(),
                )
                val result = BitLayoutSolver().decide(problem, Budget(20_000, 200_000))
                if (result is Verdict.Fits) {
                    fits++
                    assertNull(LiveRectangle(problem).shortfall(), "$length x $width fits")
                }
            }
        }
        assertTrue(fits > 0)
    }
}
