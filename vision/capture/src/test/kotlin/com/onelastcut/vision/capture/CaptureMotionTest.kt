package com.onelastcut.vision.capture

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSensor

/** Made-up sensor values, not readings from a phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class CaptureMotionTest {
    private val g = 9.81

    @Test
    fun `a phone lying flat is level and each edge that drops has its own sign`() {
        val flat = assertNotNull(tiltFromUp(0.0, 0.0, g))
        assertEquals(0.0, flat.fromLevelDeg, 1e-9)
        val a = Math.toRadians(20.0)
        // With the right edge 20° lower, up leans towards the left edge.
        val right = assertNotNull(tiltFromUp(-g * sin(a), 0.0, g * cos(a)))
        assertEquals(20.0, right.fromLevelDeg, 1e-9)
        assertEquals(20.0, right.rightDeg, 1e-9)
        assertEquals(0.0, right.topDeg, 1e-9)
        val top = assertNotNull(tiltFromUp(0.0, -g * sin(a), g * cos(a)))
        assertEquals(20.0, top.topDeg, 1e-9)
        assertEquals(90.0, assertNotNull(tiltFromUp(0.0, g, 0.0)).fromLevelDeg, 1e-9)
        assertEquals(180.0, assertNotNull(tiltFromUp(0.0, 0.0, -g)).fromLevelDeg, 1e-9)
        assertNull(tiltFromUp(0.0, 0.0, 0.0))
        assertNull(tiltFromUp(Double.NaN, 0.0, g))
    }

    @Test
    fun `the rotation vector gives the same tilt whatever way the phone faces`() {
        for (heading in listOf(0.0, 70.0, 200.0)) {
            // A 25° turn about the phone's own x axis, after a turn about the vertical.
            val h = Math.toRadians(heading / 2)
            val p = Math.toRadians(25.0 / 2)
            val q = listOf(cos(h) * sin(p), sin(h) * sin(p), sin(h) * cos(p), cos(h) * cos(p))
            val tilt = assertNotNull(tiltFromRotationVector(q))
            assertEquals(25.0, tilt.fromLevelDeg, 1e-6, "$heading")
            assertEquals(-25.0, tilt.topDeg, 1e-6, "$heading")
            assertEquals(0.0, tilt.rightDeg, 1e-6, "$heading")
        }
        val noW = assertNotNull(tiltFromRotationVector(listOf(sin(Math.toRadians(5.0)), 0.0, 0.0)))
        assertEquals(10.0, noW.fromLevelDeg, 1e-6)
        assertNull(tiltFromRotationVector(listOf(0.0, 0.0)))
        assertNull(tiltFromRotationVector(listOf(Double.NaN, 0.0, 0.0, 1.0)))
    }

    @Test
    fun `stillness is the fastest turn in the window and is unknown without fresh samples`() {
        val window = TurnWindow()
        val ms = 1_000_000L
        assertNull(window.peakDegPerS(0))
        window.add(0, 0.0, 0.0, 0.0)
        assertNull(window.peakDegPerS(1 * ms), "One sample does not cover a window")
        for (t in 20L..400L step 20) window.add(t * ms, 0.0, if (t == 200L) Math.toRadians(3.0) else 0.0, 0.0)
        assertEquals(3.0, assertNotNull(window.peakDegPerS(400 * ms)), 1e-9)
        for (t in 420L..540L step 20) window.add(t * ms, 0.0, 0.0, 0.0)
        assertEquals(0.0, assertNotNull(window.peakDegPerS(540 * ms)), 1e-9)
        assertNull(window.peakDegPerS(900 * ms), "The sensor went quiet")
    }

    @Test
    fun `a tilt nobody could see is not published`() {
        val at = PhoneTilt(10.0, 5.0, 5.0)
        assertFalse(visiblyDiffers(at, at.copy(rightDeg = 5.4)))
        assertTrue(visiblyDiffers(at, at.copy(rightDeg = 5.5)))
        assertTrue(visiblyDiffers(at, null))
        assertFalse(visiblyDiffers(null, null))
    }

    @Test
    fun `sensors listen only between start and stop`() {
        val app = RuntimeEnvironment.getApplication()
        val manager = shadowOf(app.getSystemService(Context.SENSOR_SERVICE) as SensorManager)
        manager.addSensor(ShadowSensor.newInstance(Sensor.TYPE_GYROSCOPE))
        manager.addSensor(ShadowSensor.newInstance(Sensor.TYPE_ACCELEROMETER))
        val motion = CaptureMotion(app)
        assertTrue(motion.hasGyroscope && motion.hasLevel)
        assertFalse(manager.hasListener(motion))
        motion.start()
        assertTrue(manager.hasListener(motion))
        motion.stop()
        assertFalse(manager.hasListener(motion))
        assertNull(motion.tilt.value)
        assertNull(motion.turnDegPerS(0))
    }

    @Test
    fun `a phone without sensors says so and never reports still`() {
        val motion = CaptureMotion(RuntimeEnvironment.getApplication())
        motion.start()
        assertFalse(motion.hasGyroscope || motion.hasLevel)
        assertNull(motion.turnDegPerS(1))
        assertNull(motion.tilt.value)
        motion.stop()
    }
}
