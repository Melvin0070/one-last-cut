package com.onelastcut.vision.rectify

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class StraightEdgeCheckTest {
    @Test
    fun `straight horizontal vertical and oblique edges pass without calibration`() {
        val edges = listOf(
            (0..4).map { StillPixel(100.0 + 200 * it, 320.0) },
            (0..4).map { StillPixel(480.0, 100.0 + 200 * it) },
            (0..4).map { StillPixel(100.0 + 120 * it, 320.0 + 160 * it) },
        )
        for (points in edges) {
            val result = assertIs<StraightEdgeResult.Pass>(checkStraightEdge(points))
            assertEquals(0.0, result.deviationPx.maxPx, 1e-9)
            assertEquals(0.0, result.deviationPx.rmsPx, 1e-9)
            assertFalse(result.offerCalibration)
        }
    }

    @Test
    fun `one pixel max is accepted but greater max fails even when RMS is below one`() {
        for (height in listOf(1.0, 1.1)) {
            val points = listOf(
                StillPixel(-100.0, height), StillPixel(-100.0, -height),
                StillPixel(100.0, height), StillPixel(100.0, -height),
                StillPixel(-200.0, 0.0), StillPixel(200.0, 0.0),
            )
            // Rotate with an exact unit normal (0.6, 0.8) to require perpendicular pixel distances.
            val rotated = points.map { StillPixel(500 + 0.8 * it.x - 0.6 * it.y, 500 + 0.6 * it.x + 0.8 * it.y) }
            for (edge in if (height == 1.0) listOf(points) else listOf(points, rotated)) {
                val result = checkStraightEdge(edge)
                val deviation = if (height == 1.0) {
                    val pass = assertIs<StraightEdgeResult.Pass>(result)
                    assertFalse(pass.offerCalibration)
                    pass.deviationPx
                } else {
                    val fail = assertIs<StraightEdgeResult.Fail>(result)
                    assertTrue(fail.offerCalibration)
                    fail.deviationPx
                }
                assertEquals(height, deviation.maxPx, 1e-10)
                assertEquals(height * sqrt(4.0 / 6), deviation.rmsPx, 1e-10)
                assertTrue(deviation.rmsPx < 1.0)
            }
        }
    }

    @Test
    fun `barrel distorted rule fails with max and RMS in pixels and offers calibration`() {
        val k1 = -0.25
        val distorted = (-8..8).map { i ->
            val x = i / 10.0
            val y = 0.6
            val radial = 1 + k1 * (x * x + y * y)
            StillPixel(2000 + 1000 * x * radial, 1500 + 1000 * y * radial)
        }
        val result = assertIs<StraightEdgeResult.Fail>(checkStraightEdge(distorted))
        val meanY = distorted.map { it.y }.average()
        val residuals = distorted.map { abs(it.y - meanY) }
        assertEquals(residuals.max(), result.deviationPx.maxPx, 1e-9)
        assertEquals(sqrt(residuals.sumOf { it * it } / residuals.size), result.deviationPx.rmsPx, 1e-9)
        assertTrue(result.deviationPx.maxPx > 1.0)
        assertTrue(result.deviationPx.rmsPx > 1.0)
        assertTrue(result.offerCalibration)
    }

    @Test
    fun `insufficient invalid and directionless data refuse without offering calibration`() {
        val edge = listOf(StillPixel(0.0, 0.0), StillPixel(100.0, 0.0), StillPixel(200.0, 0.0))
        for (count in 0..2) {
            refused(edge.take(count), StraightEdgeRefusal.TOO_FEW_POINTS)
        }
        for (value in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
            refused(edge + StillPixel(value, 0.0), StraightEdgeRefusal.INVALID_POINTS)
            refused(edge + StillPixel(0.0, value), StraightEdgeRefusal.INVALID_POINTS)
        }
        refused(
            listOf(StillPixel(-Double.MAX_VALUE, 0.0), StillPixel(0.0, 0.0), StillPixel(Double.MAX_VALUE, 0.0)),
            StraightEdgeRefusal.INVALID_POINTS,
        )
        refused(List(3) { StillPixel(10.0, 20.0) }, StraightEdgeRefusal.DEGENERATE_EDGE)
        refused(
            listOf(StillPixel(-1.0, -1.0), StillPixel(-1.0, 1.0), StillPixel(1.0, -1.0), StillPixel(1.0, 1.0)),
            StraightEdgeRefusal.DEGENERATE_EDGE,
        )
    }

    private fun refused(points: List<StillPixel>, reason: StraightEdgeRefusal) {
        val result = assertIs<StraightEdgeResult.Refused>(checkStraightEdge(points))
        assertEquals(reason, result.reason)
        assertFalse(result.offerCalibration)
    }
}
