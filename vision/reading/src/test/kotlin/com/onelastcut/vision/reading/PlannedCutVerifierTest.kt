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
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PlannedCutVerifierTest {
    private val back = PieceId("back")
    private val guard = Mm(3.0)

    // Cut line 100 x 60 mm in the piece's own solver frame.
    private val cutLine = PolygonUm(
        listOf(um(0, 0), um(100_000, 0), um(100_000, 60_000), um(0, 60_000)),
    )
    private val layout = Layout(listOf(Placement(back, Turn.DEG_0, false, um(200_000, 100_000), 1)), emptyList(), null)
    private val identity = Rigid2D(0.0, VecMm(Mm(0.0), Mm(0.0)))
    private val outline = box(0.0, 0.0, 1000.0, 500.0, 0.5)
    private val before = record(outline, emptyList(), identity)
    private val verifier = PlannedCutVerifier(mapOf(back to cutLine), guard)

    @Test
    fun `a deliberate 10 mm inward deviation is reported with where and the guard used`() {
        // The right side of the hole sits 10 mm inside the planned 300 mm edge.
        val after = record(outline, listOf(box(200.0, 100.0, 290.0, 160.0, 0.5)), identity)
        val result = assertIs<CutOutcome.Measured>(verifier.verify(layout, before, after).single())
        assertEquals(10.0, result.check.maxInward.value, 1e-6)
        assertEquals(0.0, result.check.maxOutward.value, 1e-6)
        assertFalse(result.check.withinGuard)
        assertEquals(guard, result.guard)
        assertEquals(Mm(0.5), result.readUncertainty)
        // Segment 1 of the placed cut line is the right edge, x = 300 mm.
        assertEquals("cut_1", result.check.where.edgeId)
    }

    @Test
    fun `a deliberate 10 mm outward deviation is reported as outward`() {
        val after = record(outline, listOf(box(200.0, 100.0, 300.0, 170.0, 0.5)), identity)
        val result = assertIs<CutOutcome.Measured>(verifier.verify(layout, before, after).single())
        assertEquals(10.0, result.check.maxOutward.value, 1e-6)
        assertEquals(0.0, result.check.maxInward.value, 1e-6)
        assertFalse(result.check.withinGuard)
        assertEquals("cut_2", result.check.where.edgeId)
    }

    @Test
    fun `a cut within the guard passes with its measured deviation`() {
        val after = record(outline, listOf(box(201.0, 100.0, 300.0, 160.0, 0.5)), identity)
        val result = assertIs<CutOutcome.Measured>(verifier.verify(layout, before, after).single())
        assertEquals(1.0, result.check.maxInward.value, 1e-6)
        assertTrue(result.check.withinGuard)
    }

    @Test
    fun `the table to cloth frame is applied to the read hole`() {
        val shifted = Rigid2D(90.0, VecMm(Mm(400.0), Mm(0.0)))
        // Table point (y, 400 - x) maps to cloth (x, y) under a quarter turn then +400 in x.
        val hole = UncertainPolygon(
            listOf(pt(100.0, 200.0), pt(100.0, 100.0), pt(160.0, 100.0), pt(160.0, 200.0)),
            List(4) { Mm(0.5) },
        )
        val from = record(outline, emptyList(), shifted)
        val result = verifier.verify(layout, from, record(outline, listOf(hole), shifted))
        val measured = assertIs<CutOutcome.Measured>(result.single())
        assertEquals(0.0, maxOf(measured.check.maxInward.value, measured.check.maxOutward.value), 1e-6)
    }

    @Test
    fun `uncertain, moved, partial and missing reads are refused, never passed`() {
        val good = box(200.0, 100.0, 300.0, 160.0, 0.5)
        fun reason(after: ClothRecord, from: ClothRecord = before) =
            assertIs<CutOutcome.Refused>(verifier.verify(layout, from, after).single()).reason

        val blurred = box(200.0, 100.0, 300.0, 160.0, 3.0)
        assertEquals(CutRefusal.READ_TOO_UNCERTAIN, reason(record(outline, listOf(blurred), identity)))
        assertEquals(CutRefusal.NO_CLOTH_FRAME, reason(record(outline, listOf(good), null)))
        val moved = Rigid2D(0.0, VecMm(Mm(5.0), Mm(0.0)))
        assertEquals(CutRefusal.CLOTH_MOVED, reason(record(outline, listOf(good), moved)))
        assertEquals(CutRefusal.PARTIAL_READ, reason(record(outline, listOf(good), identity).copy(partial = true)))
        assertEquals(CutRefusal.NO_NEW_HOLE, reason(record(outline, emptyList(), identity)))
        // A hole that was already there before the cut is not evidence of this cut.
        val holed = record(outline, listOf(good), identity)
        assertEquals(CutRefusal.NO_NEW_HOLE, reason(holed, holed))
        val split = listOf(box(200.0, 100.0, 250.0, 160.0, 0.5), box(240.0, 120.0, 300.0, 140.0, 0.5))
        assertEquals(CutRefusal.AMBIGUOUS_HOLE, reason(record(outline, split, identity)))
        val unknown = PlannedCutVerifier(emptyMap(), guard)
        assertEquals(
            CutRefusal.UNKNOWN_PIECE,
            assertIs<CutOutcome.Refused>(unknown.verify(layout, before, holed).single()).reason,
        )
    }

    private fun record(outline: UncertainPolygon, holes: List<UncertainPolygon>, frame: Rigid2D?) = ClothRecord(
        outline, holes, emptyList(), emptyList(), PrintRepeat.None, Axis.X, false, frame, CaptureMode.MANUAL, 0, false,
    )

    private fun box(x0: Double, y0: Double, x1: Double, y1: Double, band: Double) = UncertainPolygon(
        listOf(pt(x0, y0), pt(x1, y0), pt(x1, y1), pt(x0, y1)),
        List(4) { Mm(band) },
    )

    private fun pt(x: Double, y: Double) = PointMm(Mm(x), Mm(y))

    private fun um(x: Long, y: Long) = PointUm(Um(x), Um(y))
}
