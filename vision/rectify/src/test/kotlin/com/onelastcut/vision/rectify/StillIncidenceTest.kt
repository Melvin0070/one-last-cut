package com.onelastcut.vision.rectify

import com.onelastcut.core.model.Homography
import com.onelastcut.core.model.IntrinsicsSource
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class StillIncidenceTest {
    @Test
    fun `tilted camera uses furthest hull vertex rather than optical axis angle`() {
        val k = SensorIntrinsics(1500.0, 1400.0, 800.0, 600.0, IntrinsicsSource.LENS_CALIBRATION)
        val angle = Math.toRadians(25.0)
        val c = cos(angle)
        val s = sin(angle)
        // Camera centre at (60, -300, 900) in table mm. Camera-space basis is (1,0,0), (0,-c,s), (0,-s,-c).
        val ty = -300 * c + 900 * s
        val tz = 300 * s + 900 * c
        val projection = doubleArrayOf(
            k.fx, k.cx * s, -60 * k.fx + k.cx * tz,
            0.0, -k.fy * c + k.cy * s, k.fy * ty + k.cy * tz,
            0.0, s, tz,
        )
        val hull = listOf(point(0, 0), point(600, 0), point(600, 500), point(0, 500))
        val expected = Math.toDegrees(atan2(hypot(540.0, 800.0), 900.0))
        val fit = adjugate(projection)
        for (scale in listOf(1.0, -2.0)) {
            val incidence = maxStillIncidence(Homography(fit.map { scale * it }), k, hull)
            assertEquals(expected, assertNotNull(incidence), 1e-9)
        }
        assertNull(maxStillIncidence(Homography(List(9) { 0.0 }), k, hull))
    }

    private fun point(x: Int, y: Int) = PointMm(Mm(x.toDouble()), Mm(y.toDouble()))
}
