package com.onelastcut.vision.capture

import com.onelastcut.core.model.Gate
import com.onelastcut.core.model.SpokenArg
import com.onelastcut.core.model.TagId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GuidedGatesTest {
    private val good = FrameFacts(
        markerSidesPx = (0..5).associate { TagId(it) to 85.0 },
        incidenceDeg = 25.0,
        cloth = ClothFacts(60.0, 120.0, 0.0, 0.0),
        edgeWidthPx = 1.6,
        turnDegPerS = 0.1,
        tiltDeg = 12.0,
    )

    private fun cause(facts: FrameFacts) = gateState(facts).firstRefusal()?.cause?.textKey

    @Test
    fun `a good frame passes every gate`() {
        val state = gateState(good)
        assertTrue(state.ready)
        assertEquals(Gate.entries.toSet(), state.readings.map { it.gate }.toSet())
        assertNull(state.firstRefusal())
    }

    @Test
    fun `each fault is refused with its own cause`() {
        val cloth = assertNotNull(good.cloth)
        val faults = mapOf(
            good.copy(markerSidesPx = emptyMap()) to "capture.markers_none_cause",
            good.copy(markerSidesPx = good.markerSidesPx - TagId(3)) to "capture.markers_cause",
            good.copy(markerSidesPx = good.markerSidesPx.mapValues { 49.0 }) to "capture.markers_small_cause",
            good.copy(movedMarker = TagId(4)) to "capture.marker_moved_cause",
            good.copy(cloth = null) to "capture.cloth_not_seen_cause",
            good.copy(cloth = cloth.copy(marginMm = 25.0)) to "capture.coverage_cause",
            good.copy(incidenceDeg = 40.1) to "capture.incidence_cause",
            good.copy(cloth = cloth.copy(medianLuma = 59.0)) to "capture.exposure_cause",
            good.copy(cloth = cloth.copy(medianLuma = 201.0)) to "capture.exposure_bright_cause",
            good.copy(cloth = cloth.copy(clippedShare = 0.01)) to "capture.glare_cause",
            good.copy(cloth = cloth.copy(largestClippedMm2 = 250.0)) to "capture.glare_cause",
            good.copy(turnDegPerS = 0.5) to "capture.stillness_cause",
            good.copy(edgeWidthPx = 2.6) to "capture.sharpness_cause",
        )
        for ((facts, key) in faults) {
            assertEquals(key, cause(facts))
            assertFalse(gateState(facts).ready, key)
        }
    }

    @Test
    fun `every refusal resolves to a cause and an action and names the marker it is about`() {
        for (message in CaptureMessage.entries) {
            val refusal = message.refusal()
            assertEquals(message.causeRes, captureTextResource(refusal.cause.textKey), message.name)
            assertEquals(message.actionRes, captureTextResource(refusal.action.textKey), message.name)
        }
        val hidden = gateState(good.copy(markerSidesPx = good.markerSidesPx - TagId(3))).firstRefusal()
        assertEquals(SpokenArg.Count(3), assertNotNull(hidden).action.args["tag"])
    }

    @Test
    fun `the first thing to fix comes first and tilt only coaches`() {
        val several = good.copy(turnDegPerS = 9.0, edgeWidthPx = 9.0, incidenceDeg = 60.0)
        assertEquals("capture.incidence_cause", cause(several))
        val tilted = gateState(good.copy(tiltDeg = 45.0))
        assertTrue(tilted.ready)
        assertNull(tilted.firstRefusal())
    }

    @Test
    fun `an unmeasured gate is never ready`() {
        val unmeasured = listOf(
            good.copy(incidenceDeg = null), good.copy(turnDegPerS = null), good.copy(edgeWidthPx = null),
        )
        for (facts in unmeasured) {
            assertFalse(gateState(facts).ready)
        }
        assertTrue(gateState(good.copy(tiltDeg = null)).ready)
    }

    @Test
    fun `the button runs the gates and says why it refused`() {
        assertEquals(ManualShutter.Allowed, manualShutter(gateState(good), hasGyroscope = true))
        val blurred = assertIs<ManualShutter.Blocked>(manualShutter(gateState(good.copy(edgeWidthPx = 4.0)), true))
        assertEquals("capture.sharpness_cause", blurred.refusal.cause.textKey)
        assertIs<ManualShutter.Blocked>(manualShutter(null, true))
        val noAngle = assertIs<ManualShutter.Blocked>(manualShutter(gateState(good.copy(incidenceDeg = null)), true))
        assertEquals("capture.incidence_cause", noAngle.refusal.cause.textKey)
    }

    @Test
    fun `only a phone without a gyroscope may use the button without the stillness gate`() {
        val unknown = gateState(good.copy(turnDegPerS = null))
        assertIs<ManualShutter.Blocked>(manualShutter(unknown, hasGyroscope = true))
        assertEquals(ManualShutter.Allowed, manualShutter(unknown, hasGyroscope = false))
        val blurred = gateState(good.copy(turnDegPerS = null, edgeWidthPx = 4.0))
        assertIs<ManualShutter.Blocked>(manualShutter(blurred, hasGyroscope = false))
    }

    @Test
    fun `height is coached from the size of the markers`() {
        assertNull(framingHint(good))
        assertNull(framingHint(good.copy(markerSidesPx = emptyMap())))
        assertEquals(FramingHint.CLOSER, framingHint(good.copy(markerSidesPx = good.markerSidesPx.mapValues { 40.0 })))
        val four = (0..3).associate { TagId(it) to 120.0 }
        assertEquals(FramingHint.HIGHER, framingHint(good.copy(markerSidesPx = four)))
        assertNull(framingHint(good.copy(markerSidesPx = four.mapValues { 80.0 })), "Hidden, not out of view")
    }

    @Test
    fun `ready buzzes once and does not chatter around a threshold`() {
        val cue = ReadyCue()
        val ms = 1_000_000L
        assertNull(cue.update(false, 0))
        assertEquals(CaptureCue.READY, cue.update(true, 100 * ms))
        assertNull(cue.update(true, 200 * ms))
        assertNull(cue.update(false, 300 * ms))
        assertNull(cue.update(true, 400 * ms))
        assertNull(cue.update(false, 500 * ms))
        assertEquals(CaptureCue.READY, cue.update(true, 1_700 * ms))
    }
}
