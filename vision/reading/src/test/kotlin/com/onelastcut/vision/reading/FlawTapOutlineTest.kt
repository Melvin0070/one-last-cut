package com.onelastcut.vision.reading

import com.onelastcut.core.model.FlawSource
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Synthetic decoder outputs only; no real-photo accuracy is claimed. */
class FlawTapOutlineTest {
    private val size = 200 // 100 x 100 mm crop at 0.5 mm per pixel
    private val origin = PointMm(Mm(0.0), Mm(100.0))

    @Test
    fun `stain disc is outlined around the tap, grown, and marked as a model proposal`() {
        val result =
            assertIs<FlawTapResult.Proposed>(outlineFlawFromTap(disc(50.0, 50.0, 10.0), PointMm(Mm(50.0), Mm(50.0))))
        val p = result.proposal
        assertEquals(FlawSource.MODEL, p.source)
        assertTrue(p.areaMm2 in 280.0..350.0, "area ${p.areaMm2}")
        assertTrue(p.grownBy.value > 0)
        // Covers the true stain: every true boundary point lies inside the grown outline.
        val covers = (0 until 72).all { k ->
            val a = k * Math.PI / 36
            inside(50 + 10 * kotlin.math.cos(a), 50 + 10 * kotlin.math.sin(a), p.outline.vertices)
        }
        assertTrue(covers)
        val far = p.outline.vertices.maxOf { hypot(it.x.value - 50, it.y.value - 50) }
        assertTrue(far < 10 + p.grownBy.value + 2.0, "outline reaches $far")
    }

    @Test
    fun `tap off the mask is refused`() {
        assertEquals(
            FlawTapResult.Refused(FlawTapRefusal.TAP_NOT_ON_MASK),
            outlineFlawFromTap(disc(50.0, 50.0, 10.0), PointMm(Mm(80.0), Mm(80.0))),
        )
    }

    @Test
    fun `mask touching the crop border is refused`() {
        assertEquals(
            FlawTapResult.Refused(FlawTapRefusal.TOUCHES_CROP_BORDER),
            outlineFlawFromTap(disc(5.0, 50.0, 10.0), PointMm(Mm(5.0), Mm(50.0))),
        )
    }

    @Test
    fun `mask of 0_04 square metres or more is refused`() {
        val big = 600 // 300 x 300 mm crop, 220 mm square mask = 0.0484 m2
        val p = FloatArray(big * big) { i ->
            val x = i % big
            val y = i / big
            if (x in 80 until 520 && y in 80 until 520) 0.9f else 0.1f
        }
        val crop = EdgeRefineRaster(big, big, PointMm(Mm(0.0), Mm(300.0)), FloatArray(big * big) { 50f }, p)
        assertEquals(
            FlawTapResult.Refused(FlawTapRefusal.TOO_LARGE),
            outlineFlawFromTap(crop, PointMm(Mm(150.0), Mm(150.0))),
        )
    }

    @Test
    fun `a separate blob is not merged into the tapped flaw and a ring hole is filled`() {
        val p = FloatArray(size * size) { i ->
            val x = (i % size + 0.5) * 0.5
            val y = 100 - (i / size + 0.5) * 0.5
            val r = hypot(x - 40, y - 50)
            val ring = r in 4.0..10.0
            val other = hypot(x - 75, y - 50) < 6
            if (ring || other) 0.9f else 0.1f
        }
        val crop = EdgeRefineRaster(size, size, origin, FloatArray(size * size) { 50f }, p)
        val proposal = assertIs<FlawTapResult.Proposed>(outlineFlawFromTap(crop, PointMm(Mm(46.0), Mm(50.0)))).proposal
        assertTrue(proposal.outline.vertices.all { it.x.value < 60 }, "other blob excluded")
        assertTrue(inside(40.0, 50.0, proposal.raw.vertices), "hole filled")
    }

    @Test
    fun `tap outside the crop is refused`() {
        assertEquals(
            FlawTapResult.Refused(FlawTapRefusal.TAP_OUTSIDE_CROP),
            outlineFlawFromTap(disc(50.0, 50.0, 10.0), PointMm(Mm(150.0), Mm(50.0))),
        )
    }

    private fun disc(cx: Double, cy: Double, r: Double): EdgeRefineRaster {
        fun x(i: Int) = (i % size + 0.5) * 0.5
        fun y(i: Int) = 100 - (i / size + 0.5) * 0.5
        val l = FloatArray(size * size) { if (hypot(x(it) - cx, y(it) - cy) <= r) 25f else 75f }
        val p = FloatArray(size * size) {
            (0.5 + 0.4 * (r - hypot(x(it) - cx, y(it) - cy)) / 1.5).coerceIn(0.0, 1.0).toFloat()
        }
        return EdgeRefineRaster(size, size, origin, l, p)
    }

    private fun inside(px: Double, py: Double, ring: List<PointMm>): Boolean {
        var c = false
        for (i in ring.indices) {
            val a = ring[i]
            val b = ring[(i + 1) % ring.size]
            if ((a.y.value > py) != (b.y.value > py)) {
                val x = a.x.value + (py - a.y.value) * (b.x.value - a.x.value) / (b.y.value - a.y.value)
                if (px < x) c = !c
            }
        }
        return c
    }
}
