package com.onelastcut.vision.rectify

import com.onelastcut.core.model.Axis
import com.onelastcut.core.model.CaptureMode
import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.StaleResult
import com.onelastcut.core.model.UncertainPolygon
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class RigidStalePlanCheckTest {
    private val check = RigidStalePlanCheck()
    private val guard = Mm(10.0)

    // An irregular leftover, 1200 x 800 mm, with no rotational symmetry, so its alignment is unique.
    private val shape = listOf(
        0.0 to 0.0, 1200.0 to 0.0, 1200.0 to 450.0, 900.0 to 520.0, 850.0 to 800.0, 0.0 to 800.0,
    )
    private val hole = listOf(300.0 to 300.0, 380.0 to 300.0, 380.0 to 360.0, 300.0 to 360.0)
    private val planned = record(ring(shape), listOf(ring(hole)))

    @Test
    fun `an identical cloth is the same`() {
        val result = assertIs<StaleResult.Same>(check.compare(planned, planned, guard))
        assertTrue(result.residualMm < 0.5, "residual ${result.residualMm}")
    }

    @Test
    fun `a nudge within half the guard is the same`() {
        val now = record(ring(moved(shape, 0.0, 2.0, -1.5)), listOf(ring(moved(hole, 0.0, 2.0, -1.5))))
        assertIs<StaleResult.Same>(check.compare(planned, now, guard))
    }

    @Test
    fun `a slid and turned cloth passes as slid with the move recovered`() {
        val now = record(ring(moved(shape, 7.0, 150.0, -80.0)), listOf(ring(moved(hole, 7.0, 150.0, -80.0))))
        val result = assertIs<StaleResult.Slid>(check.compare(planned, now, guard))
        assertEquals(7.0, result.move.rotationDeg, 0.05)
        assertEquals(150.0, result.move.translation.dx.value, 0.5)
        assertEquals(-80.0, result.move.translation.dy.value, 0.5)
        assertEquals(false, result.move.reflected)
        assertTrue(result.residualMm < 1.0, "residual ${result.residualMm}")
    }

    @Test
    fun `a cloth turned end for end is slid, not changed`() {
        val now = record(ring(moved(shape, 180.0, 1500.0, 900.0)), listOf(ring(moved(hole, 180.0, 1500.0, 900.0))))
        val result = assertIs<StaleResult.Slid>(check.compare(planned, now, guard))
        assertEquals(180.0, kotlin.math.abs(result.move.rotationDeg), 0.05)
        assertEquals(1500.0, result.move.translation.dx.value, 0.5)
        assertEquals(900.0, result.move.translation.dy.value, 0.5)
    }

    @Test
    fun `a symmetric cloth that did not move is the same, not turned`() {
        val rect = listOf(0.0 to 0.0, 1000.0 to 0.0, 1000.0 to 600.0, 0.0 to 600.0)
        val cloth = record(ring(rect), emptyList())
        assertIs<StaleResult.Same>(check.compare(cloth, cloth, guard))
    }

    @Test
    fun `a square turned by 45 degrees is found as slid`() {
        val square = listOf(0.0 to 0.0, 700.0 to 0.0, 700.0 to 700.0, 0.0 to 700.0)
        val now = record(ring(moved(square, 45.0, 400.0, 100.0)), emptyList())
        val result = assertIs<StaleResult.Slid>(check.compare(record(ring(square), emptyList()), now, guard))
        assertTrue(result.residualMm < 1.0, "residual ${result.residualMm}")
    }

    @Test
    fun `an edge read with 2 mm of ripple on a slid cloth still passes as slid`() {
        // Ripple beyond the 0.5 mm read bands but inside half the guard, as a wavy real edge would give.
        val dense = densify(shape, 20.0).mapIndexed { i, (x, y) -> x + 2.0 * sin(i * 1.7) to y + 2.0 * cos(i * 2.3) }
        val now = record(ring(moved(dense, -4.0, 90.0, 60.0)), listOf(ring(moved(hole, -4.0, 90.0, 60.0))))
        val result = assertIs<StaleResult.Slid>(check.compare(planned, now, guard))
        assertEquals(-4.0, result.move.rotationDeg, 0.2)
        assertTrue(result.residualMm <= guard.value / 2, "residual ${result.residualMm}")
    }

    @Test
    fun `a folded corner is refused where it folded`() {
        // The 1200,0 corner folded under along a 150 mm diagonal.
        val folded = listOf(
            0.0 to 0.0, 1050.0 to 0.0, 1200.0 to 150.0, 1200.0 to 450.0, 900.0 to 520.0, 850.0 to 800.0, 0.0 to 800.0,
        )
        val result =
            assertIs<StaleResult.Changed>(check.compare(planned, record(ring(folded), listOf(ring(hole))), guard))
        assertTrue(result.residualMm > guard.value / 2)
        assertTrue(distance(result.where, 1200.0, 0.0) < 150.0, "where ${result.where}")
    }

    @Test
    fun `a small folded corner is refused even though most of the outline still matches`() {
        val folded = listOf(
            0.0 to 0.0, 1160.0 to 0.0, 1200.0 to 40.0, 1200.0 to 450.0, 900.0 to 520.0, 850.0 to 800.0, 0.0 to 800.0,
        )
        assertIs<StaleResult.Changed>(check.compare(planned, record(ring(folded), listOf(ring(hole))), guard))
    }

    @Test
    fun `a folded corner on a slid cloth is refused`() {
        val folded = listOf(
            0.0 to 0.0, 1050.0 to 0.0, 1200.0 to 150.0, 1200.0 to 450.0, 900.0 to 520.0, 850.0 to 800.0, 0.0 to 800.0,
        )
        val now = record(ring(moved(folded, -12.0, -60.0, 200.0)), listOf(ring(moved(hole, -12.0, -60.0, 200.0))))
        val result = assertIs<StaleResult.Changed>(check.compare(planned, now, guard))
        val corner = moved(listOf(1200.0 to 0.0), -12.0, -60.0, 200.0).single()
        assertTrue(distance(result.where, corner.first, corner.second) < 150.0, "where ${result.where}")
    }

    @Test
    fun `a new hole is refused where it appeared`() {
        val cut = listOf(700.0 to 200.0, 730.0 to 200.0, 730.0 to 230.0, 700.0 to 230.0)
        val now = record(ring(shape), listOf(ring(hole), ring(cut)))
        val result = assertIs<StaleResult.Changed>(check.compare(planned, now, guard))
        assertTrue(distance(result.where, 715.0, 215.0) < 30.0, "where ${result.where}")
    }

    @Test
    fun `a stretched cloth is refused`() {
        val stretched = shape.map { (x, y) -> x * 1.02 to y }
        assertIs<StaleResult.Changed>(check.compare(planned, record(ring(stretched), listOf(ring(hole))), guard))
    }

    @Test
    fun `a cloth turned face down is refused, a mirror is not a slide`() {
        val flipped = shape.map { (x, y) -> x to -y }
        val holeFlipped = hole.map { (x, y) -> x to -y }
        assertIs<StaleResult.Changed>(check.compare(planned, record(ring(flipped), listOf(ring(holeFlipped))), guard))
    }

    @Test
    fun `degenerate, partial and non-finite inputs are refused, never passed`() {
        val nan = record(ring(shape.mapIndexed { i, p -> if (i == 2) Double.NaN to p.second else p }), emptyList())
        val line = record(ring(listOf(0.0 to 0.0, 100.0 to 0.0)), emptyList())
        val flat = record(ring(listOf(0.0 to 0.0, 100.0 to 0.0, 200.0 to 0.0)), emptyList())
        val badBands = record(UncertainPolygon(ring(shape).vertices, List(2) { Mm(0.5) }), emptyList())
        val endlessBand =
            record(UncertainPolygon(ring(shape).vertices, List(6) { Mm(Double.POSITIVE_INFINITY) }), emptyList())
        val badHole = record(ring(shape), listOf(ring(listOf(1.0 to 1.0, 2.0 to 2.0))))
        val partial = planned.copy(partial = true)
        val cases = listOf(
            planned to partial, partial to planned, planned to nan, nan to planned, planned to line,
            planned to flat, planned to badBands, planned to endlessBand, planned to badHole,
        )
        for ((a, b) in cases) assertIs<StaleResult.Changed>(check.compare(a, b, guard))
        for (g in listOf(Mm(0.0), Mm(-1.0), Mm(Double.NaN), Mm(Double.POSITIVE_INFINITY))) {
            assertIs<StaleResult.Changed>(check.compare(planned, planned, g))
        }
    }

    @Test
    fun `refusals carry a finite residual so the run log can serialise them`() {
        val result = assertIs<StaleResult.Changed>(check.compare(planned, planned.copy(partial = true), guard))
        assertTrue(result.residualMm.isFinite())
        assertTrue(result.where.x.value.isFinite() && result.where.y.value.isFinite())
    }

    @Test
    fun `the same inputs give the same answer`() {
        val now = record(ring(moved(shape, 3.0, 20.0, 30.0)), listOf(ring(moved(hole, 3.0, 20.0, 30.0))))
        assertEquals(check.compare(planned, now, guard), check.compare(planned, now, guard))
    }

    /** The shape with a dent [depth] mm deep in its first side, read with the real segmenter's 2.5 mm bands. */
    private fun dented(depth: Double) = record(
        ring(
            listOf(0.0 to 0.0, 500.0 to 0.0, 500.0 to depth, 540.0 to depth, 540.0 to 0.0) + shape.drop(1),
            band = 2.5,
        ),
        listOf(ring(hole, band = 2.5)),
    )

    @Test
    fun `the uncertainty of the two reads never excuses a local change past half the guard`() {
        val flat = dented(0.001)
        for (depth in listOf(7.0, 10.0, 15.0)) {
            val result = assertIs<StaleResult.Changed>(check.compare(flat, dented(depth), guard), "$depth mm")
            assertEquals(depth, result.residualMm, 1.0)
            assertTrue(distance(result.where, 520.0, depth) < 30.0, "where ${result.where}")
        }
        assertIs<StaleResult.Same>(check.compare(flat, dented(3.0), guard))
    }

    private val rect = listOf(0.0 to 0.0, 1300.0 to 0.0, 1300.0 to 1000.0, 0.0 to 1000.0)

    @Test
    fun `a moved cloth is registered even where the cut went wrong`() {
        val right = listOf(100.0 to 100.0, 500.0 to 100.0, 500.0 to 400.0, 100.0 to 400.0)
        val wrong = right.map { (x, y) -> x + 60 to y + 30 }
        val expected = record(ring(rect), listOf(ring(right)))
        for (cut in listOf(right, wrong)) {
            val now = record(ring(moved(rect, 4.0, 35.0, -20.0)), listOf(ring(moved(cut, 4.0, 35.0, -20.0))))
            val found = assertIs<ClothRegistration.Registered>(check.register(expected, now, guard))
            assertEquals(4.0, found.move.rotationDeg, 0.05)
            assertEquals(35.0, found.move.translation.dx.value, 0.5)
            assertEquals(-20.0, found.move.translation.dy.value, 0.5)
            assertTrue(found.doubt.value < 1.0)
        }
    }

    @Test
    fun `a cloth turned round, cut shorter or unreadable is not registered`() {
        val cut = listOf(100.0 to 100.0, 500.0 to 100.0, 500.0 to 400.0, 100.0 to 400.0)
        val expected = record(ring(rect), listOf(ring(cut)))
        fun reason(now: ClothRecord) = assertIs<ClothRegistration.Refused>(check.register(expected, now, guard)).reason
        val round = record(ring(moved(rect, 180.0, 1300.0, 1000.0)), listOf(ring(moved(cut, 180.0, 1300.0, 1000.0))))
        assertEquals(ClothRegistration.Reason.TURNED, reason(round))
        // Cut 15 mm wide of its line as well, so it fits neither way within half the guard.
        val wide = listOf(85.0 to 85.0, 515.0 to 85.0, 515.0 to 415.0, 85.0 to 415.0)
        val badly = record(ring(moved(rect, 180.0, 1300.0, 1000.0)), listOf(ring(moved(wide, 180.0, 1300.0, 1000.0))))
        assertEquals(ClothRegistration.Reason.TURNED, reason(badly))
        val shorter = rect.map { (x, y) -> minOf(x, 1100.0) to y }
        assertEquals(ClothRegistration.Reason.NO_MATCH, reason(record(ring(shorter), listOf(ring(cut)))))
        assertEquals(ClothRegistration.Reason.UNREADABLE, reason(expected.copy(partial = true)))
    }

    @Test
    fun `the doubt covers how far a trimmed side pulls the cloth out of place`() {
        val expected = record(ring(rect), emptyList())
        for (trim in listOf(2.5, 4.0)) {
            val now = record(ring(rect.map { (x, y) -> minOf(x, 1300.0 - trim) to y }), emptyList())
            val found = assertIs<ClothRegistration.Registered>(check.register(expected, now, guard), "$trim mm")
            val off = kotlin.math.abs(found.move.translation.dx.value)
            assertTrue(off > trim / 4, "The trim is meant to pull it, by $off")
            assertTrue(found.doubt.value >= off - 0.1, "$trim mm: ${found.doubt} for $off")
        }
    }

    private fun moved(points: List<Pair<Double, Double>>, deg: Double, dx: Double, dy: Double) =
        Math.toRadians(deg).let { r ->
            points.map { (x, y) ->
                x * cos(r) - y * sin(r) + dx to
                    x * sin(r) + y * cos(r) + dy
            }
        }

    private fun densify(points: List<Pair<Double, Double>>, step: Double) = points.indices.flatMap { i ->
        val (ax, ay) = points[i]
        val (bx, by) = points[(i + 1) % points.size]
        val n = kotlin.math.max(1, kotlin.math.ceil(hypot(bx - ax, by - ay) / step).toInt())
        List(n) { k -> ax + (bx - ax) * k / n to ay + (by - ay) * k / n }
    }

    private fun ring(points: List<Pair<Double, Double>>, band: Double = 0.5) =
        UncertainPolygon(points.map { (x, y) -> PointMm(Mm(x), Mm(y)) }, List(points.size) { Mm(band) })

    private fun record(outline: UncertainPolygon, holes: List<UncertainPolygon>) = ClothRecord(
        outline, holes, emptyList(), emptyList(), PrintRepeat.None, Axis.X, false, null, CaptureMode.MANUAL, 0, false,
    )

    private fun distance(p: PointMm, x: Double, y: Double) = hypot(p.x.value - x, p.y.value - y)
}
