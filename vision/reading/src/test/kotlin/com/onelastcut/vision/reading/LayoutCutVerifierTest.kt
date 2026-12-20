package com.onelastcut.vision.reading

import com.onelastcut.core.model.Axis
import com.onelastcut.core.model.CaptureMode
import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.Layout
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.Placement
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Rigid2D
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.UncertainPolygon
import com.onelastcut.core.model.VecMm
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LayoutCutVerifierTest {
    private val back = PieceId("back")
    private val front = PieceId("front")
    private val cutLine = PolygonUm(listOf(um(0, 0), um(100_000, 0), um(100_000, 60_000), um(0, 60_000)))
    private val layout = Layout(
        listOf(
            Placement(back, Turn.DEG_0, false, um(200_000, 100_000), 1),
            Placement(front, Turn.DEG_0, false, um(600_000, 100_000), 1),
        ),
        emptyList(),
        null,
    )
    private val identity = Rigid2D(0.0, VecMm(Mm(0.0), Mm(0.0)))
    private val outline = box(0.0, 0.0, 1000.0, 500.0)
    private val before = record(emptyList())

    // Only the back piece has been cut, 1 mm short on its left edge.
    private val after = record(listOf(box(201.0, 100.0, 300.0, 160.0)))

    @Test
    fun `a measured cut is passed through exactly as the planned verifier measured it`() {
        val lines = mapOf(back to cutLine, front to cutLine)
        val adapter = LayoutCutVerifier({ lines }, { Mm(3.0) })
        val expected = PlannedCutVerifier(lines, Mm(3.0)).verify(layout, before, after)
            .filterIsInstance<CutOutcome.Measured>().map { it.check }
        val checks = adapter.check(layout, before, after)
        assertEquals(expected, checks)
        assertEquals(back, checks.single().pieceId)
        assertEquals(1.0, checks.single().maxInward.value, 1e-6)
        assertTrue(checks.single().withinGuard)
    }

    @Test
    fun `a piece with no hole, no cut line or an unreadable cut is left out, never reported as within guard`() {
        val adapter = LayoutCutVerifier({ mapOf(back to cutLine, front to cutLine) }, { Mm(3.0) })
        assertTrue(adapter.check(layout, before, before).isEmpty())
        assertTrue(adapter.check(layout, before, after.copy(partial = true)).isEmpty())
        val onlyFront = LayoutCutVerifier({ mapOf(front to cutLine) }, { Mm(3.0) })
        assertTrue(onlyFront.check(layout, before, after).isEmpty())
    }

    @Test
    fun `cut lines and guard are read on every check, so the app can set them per order`() {
        var guard = Mm(3.0)
        var lines = emptyMap<PieceId, PolygonUm>()
        val adapter = LayoutCutVerifier({ lines }, { guard })
        assertTrue(adapter.check(layout, before, after).isEmpty())
        lines = mapOf(back to cutLine)
        assertTrue(adapter.check(layout, before, after).single().withinGuard)
        guard = Mm(0.9)
        assertFalse(adapter.check(layout, before, after).single().withinGuard)
    }

    @Test
    fun `an unusable guard verifies nothing instead of throwing`() {
        for (g in listOf(Mm(0.0), Mm(-1.0), Mm(Double.NaN), Mm(Double.POSITIVE_INFINITY))) {
            assertTrue(LayoutCutVerifier({ mapOf(back to cutLine) }, { g }).check(layout, before, after).isEmpty())
        }
    }

    private fun record(holes: List<UncertainPolygon>) = ClothRecord(
        outline, holes, emptyList(), emptyList(), PrintRepeat.None, Axis.X, false, identity, CaptureMode.MANUAL,
        0, false,
    )

    private fun box(x0: Double, y0: Double, x1: Double, y1: Double) = UncertainPolygon(
        listOf(pt(x0, y0), pt(x1, y0), pt(x1, y1), pt(x0, y1)),
        List(4) { Mm(0.5) },
    )

    private fun pt(x: Double, y: Double) = PointMm(Mm(x), Mm(y))

    private fun um(x: Long, y: Long) = PointUm(Um(x), Um(y))
}
