package com.onelastcut.vision.reading

import com.onelastcut.core.model.CaptureId
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.ReadEdit
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MaskTapPromptsTest {
    @Test
    fun `maps table Y up and subpixel taps through crop resize and model offset`() {
        val prompts = session()
        val first = append(prompts, tap(101.25, 198.25))
        val next = append(prompts, tap(101.375, 198.125, false))
        assertEquals(listOf(MaskTapPoint(5.0, 8.0, MaskTapSign.POSITIVE)), first.points)
        assertEquals(first.points + MaskTapPoint(5.5, 8.5, MaskTapSign.NEGATIVE), next.points)
        assertFalse(prompts.isCurrent(first))
        assertTrue(prompts.isCurrent(next))
    }

    @Test
    fun `quarter turns use crop geometry not camera orientation`() {
        val expected = mapOf(
            MaskTapRotation.NONE to (5.0 to 8.0),
            MaskTapRotation.CLOCKWISE to (11.0 to 8.0),
            MaskTapRotation.HALF_TURN to (15.0 to 14.0),
            MaskTapRotation.COUNTERCLOCKWISE to (5.0 to 18.0),
        )
        for ((rotation, xy) in expected) {
            assertEquals(
                MaskTapPoint(xy.first, xy.second, MaskTapSign.POSITIVE),
                append(session(rotation = rotation), tap(101.25, 198.25)).points.single(),
            )
        }
    }

    @Test
    fun `downscale preserves the continuous centre convention without rounding into padding`() {
        val resized = transform.copy(scale = 0.5, offsetX = 0.0, offsetY = 0.0, modelWidth = 4, modelHeight = 4)
        val prompts = checkNotNull(MaskTapPrompts.create(raster, resized, 2))
        val first = append(prompts, tap(101.5, 198.0))
        assertEquals(MaskTapPoint(0.5, 0.5, MaskTapSign.POSITIVE), first.points.single())
        val second = append(prompts, tap(103.75, 196.75, false))
        assertEquals(MaskTapPoint(2.75, 1.75, MaskTapSign.NEGATIVE), second.points.last())
    }

    @Test
    fun `rejects nonfinite table coordinates outside crop and rotated padding edge`() {
        val prompts = session()
        val initial = prompts.current()
        for (point in listOf(
            tap(Double.NaN, 199.0), tap(101.0, Double.POSITIVE_INFINITY),
            tap(100.999, 198.5), tap(104.0, 198.5), tap(101.5, 198.501), tap(101.5, 196.5),
            tap(99.0, 201.0),
        )) {
            assertIs<MaskTapUpdate.Rejected>(prompts.append(raster, initial, point))
            assertSame(initial, prompts.current())
        }
        assertEquals(MaskTapPoint(4.0, 7.0, MaskTapSign.POSITIVE), append(prompts, tap(101.0, 198.5)).points.single())
        val rotated = session(rotation = MaskTapRotation.CLOCKWISE)
        val start = rotated.current()
        // The top crop edge rotates to the exclusive right edge of the occupied model region.
        assertEquals(
            MaskTapUpdate.Rejected(MaskTapRefusal.OUTSIDE_OCCUPIED_MODEL),
            rotated.append(raster, start, tap(101.5, 198.5)),
        )
        assertSame(start, rotated.current())
    }

    @Test
    fun `one still binds its exact raster instance and accepts only the current revision`() {
        val prompts = session()
        val initial = prompts.current()
        val point = tap(101.25, 198.25)
        val otherCapture = MaskTapRaster(CaptureId("other"), origin, Mm(0.5), 10, 12)
        val rebuiltSameCapture = MaskTapRaster(raster.captureId, origin, Mm(0.5), 10, 12)
        for (other in listOf(otherCapture, rebuiltSameCapture)) {
            assertEquals(
                MaskTapUpdate.Rejected(MaskTapRefusal.WRONG_RASTER),
                prompts.append(other, initial, point),
            )
        }
        val foreignRevision = session().current()
        val accepted = append(prompts, point)
        for (stale in listOf(initial, foreignRevision)) {
            assertEquals(
                MaskTapUpdate.Rejected(MaskTapRefusal.STALE_REVISION),
                prompts.append(raster, stale, point),
            )
        }
        assertSame(accepted, prompts.current())
    }

    @Test
    fun `history is immutable ordered and bounded`() {
        val prompts = session(limit = 2)
        val first = append(prompts, tap(101.25, 198.25))
        val second = append(prompts, tap(101.25, 198.25, false))
        assertFailsWith<UnsupportedOperationException> { (second.points as MutableList).clear() }
        assertEquals(listOf(MaskTapSign.POSITIVE, MaskTapSign.NEGATIVE), second.points.map { it.sign })
        assertEquals(1, first.points.size)
        assertEquals(
            MaskTapUpdate.Rejected(MaskTapRefusal.LIMIT_REACHED),
            prompts.append(raster, second, tap(101.25, 198.25)),
        )
        assertSame(second, prompts.current())
    }

    @Test
    fun `one revision can be advanced by only one simultaneous edit`() {
        val prompts = session()
        val first = prompts.current()
        val workers = Executors.newFixedThreadPool(2)
        val start = CountDownLatch(1)
        try {
            val jobs = listOf(true, false).map { onCloth ->
                workers.submit<MaskTapUpdate> {
                    check(start.await(5, TimeUnit.SECONDS))
                    prompts.append(raster, first, tap(101.25, 198.25, onCloth))
                }
            }
            start.countDown()
            val results = jobs.map { it.get(5, TimeUnit.SECONDS) }
            assertSame(results.filterIsInstance<MaskTapUpdate.Appended>().single().revision, prompts.current())
            assertEquals(
                listOf(MaskTapUpdate.Rejected(MaskTapRefusal.STALE_REVISION)),
                results.filterIsInstance<MaskTapUpdate.Rejected>(),
            )
        } finally {
            workers.shutdownNow()
        }
    }

    @Test
    fun `hard cap bounds the largest legal snapshot`() {
        val prompts = session(limit = MaskTapPrompts.MAX_TAPS)
        repeat(MaskTapPrompts.MAX_TAPS) { append(prompts, tap(101.25, 198.25)) }
        val full = prompts.current()
        assertEquals(MaskTapPrompts.MAX_TAPS, full.points.size)
        assertEquals(
            MaskTapUpdate.Rejected(MaskTapRefusal.LIMIT_REACHED),
            prompts.append(raster, full, tap(101.25, 198.25)),
        )
    }

    @Test
    fun `invalid geometry or resource limits cannot create a session`() {
        assertNull(MaskTapPrompts.create(raster, transform.copy(left = -1), 2))
        assertNull(MaskTapPrompts.create(raster, transform.copy(scale = Double.NaN), 2))
        assertNull(MaskTapPrompts.create(raster, transform.copy(scale = Double.MAX_VALUE), 2))
        assertNull(MaskTapPrompts.create(raster, transform.copy(scale = Double.MIN_VALUE), 2))
        assertNull(MaskTapPrompts.create(raster, transform.copy(modelWidth = 15), 2))
        assertNull(MaskTapPrompts.create(raster, transform.copy(offsetY = -1.0), 2))
        assertNull(MaskTapPrompts.create(raster, transform, 0))
        assertNull(MaskTapPrompts.create(raster, transform, Int.MAX_VALUE))
        assertNull(MaskTapPrompts.create(MaskTapRaster(raster.captureId, origin, Mm(0.0), 10, 12), transform, 2))
        assertNull(MaskTapPrompts.create(MaskTapRaster(CaptureId(""), origin, Mm(0.5), 10, 12), transform, 2))
    }

    private val origin = PointMm(Mm(100.0), Mm(200.0))
    private val raster = MaskTapRaster(CaptureId("monocular-still"), origin, Mm(0.5), 10, 12)
    private val transform = MaskTapTransform(2, 3, 6, 4, MaskTapRotation.NONE, 2.0, 4.0, 7.0, 32, 32)

    private fun tap(x: Double, y: Double, onCloth: Boolean = true) = ReadEdit.Tap(PointMm(Mm(x), Mm(y)), onCloth)

    private fun session(rotation: MaskTapRotation = MaskTapRotation.NONE, limit: Int = 8) =
        checkNotNull(MaskTapPrompts.create(raster, transform.copy(rotation = rotation), limit))

    private fun append(prompts: MaskTapPrompts, tap: ReadEdit.Tap) =
        assertIs<MaskTapUpdate.Appended>(prompts.append(raster, prompts.current(), tap)).revision
}
