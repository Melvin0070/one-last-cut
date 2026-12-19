package com.onelastcut.vision.rectify

import com.onelastcut.core.model.Homography
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.TagId
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class MetricRulerSceneTest {
    @Test
    fun `projective photo ruler measures true after corner audit and metric warp`() {
        val survey = (0..5).map { id ->
            val x = (id % 3 * 600).toDouble()
            val y = (id / 3 * 800).toDouble()
            SurveyedTagCorners(
                TagId(id), PointMm(Mm(x), Mm(y)),
                listOf(-60 to -60, 60 to -60, 60 to 60, -60 to 60).map { (dx, dy) ->
                    PointMm(Mm(x + dx), Mm(y + dy))
                },
            )
        }
        val detections = survey.map { tag ->
            DetectedTagCorners(tag.id, tag.corners.map { camera(it.x.value, it.y.value) })
        }
        val audit = assertIs<StillCornerAudit.Consistent>(auditStillCorners(detections, survey))
        val raster = assertIs<MetricRasterResult.Success>(
            warpMetricRaster(
                renderPhoto(), 1600, 1400,
                MetricRasterBounds(Mm(40.0), Mm(40.0), Mm(1160.0), Mm(760.0)),
                audit.imageToTable,
            ),
        )
        assertEquals(Mm(0.5), raster.frame.mmPerPx)
        assertEquals(2240, raster.frame.width)
        assertEquals(1440, raster.frame.height)
        for (y in listOf(200.0, 600.0)) {
            val row = raster.frame.toRaster(MetricRasterWorldPoint(Mm(100.0), Mm(y))).v.toInt()
            // Stop before the vertical ruler so its crossing ticks cannot add a graduation.
            val scanWidth = raster.frame.toRaster(MetricRasterWorldPoint(Mm(1000.0), Mm(y))).u.toInt()
            val ticks = darkRunCentres(scanWidth) { col ->
                raster.rgba[(row * raster.frame.width + col) * 4].toInt() and 255
            }.map { u -> raster.frame.toWorld(MetricRasterPoint(u, row + 0.5)).x.value }
            assertRuler(ticks, (1..9).map { it * 100.0 })
        }
        val column = raster.frame.toRaster(MetricRasterWorldPoint(Mm(1050.0), Mm(100.0))).u.toInt()
        val ticks = darkRunCentres(raster.frame.height) { row ->
            raster.rgba[(row * raster.frame.width + column) * 4].toInt() and 255
        }.map { v -> raster.frame.toWorld(MetricRasterPoint(column + 0.5, v)).y.value }.sorted()
        assertRuler(ticks, (1..7).map { it * 100.0 })
    }

    @Test
    fun `image to table overload preserves frame orientation under homogeneous scaling`() {
        val source = ByteArray(4 * 4 * 4) { it.toByte() }
        val expected = source.sliceArray(20..27) + source.sliceArray(36..43)
        val bounds = MetricRasterBounds(Mm(10.0), Mm(20.0), Mm(11.0), Mm(21.0))
        // Padding isolates homogeneous-scale rounding from the strict sensor-footprint boundary.
        val imageToTable = listOf(0.5, 0.0, 9.75, 0.0, -0.5, 21.25, 0.0, 0.0, 1.0)
        for (scale in listOf(1.0, -1e200, 1e-200)) {
            val raster = assertIs<MetricRasterResult.Success>(
                warpMetricRaster(source, 4, 4, bounds, Homography(imageToTable.map { it * scale })),
            )
            kotlin.test.assertContentEquals(expected, raster.rgba)
            val centre = MetricRasterPoint(0.5, 0.5)
            assertEquals(MetricRasterWorldPoint(Mm(10.25), Mm(20.75)), raster.frame.toWorld(centre))
            assertEquals(centre, raster.frame.toRaster(raster.frame.toWorld(centre)))
        }
        for (invalid in listOf(emptyList(), List(9) { 0.0 }, List(9) { Double.NaN }, List(9) { 1.0 })) {
            assertEquals(
                MetricRasterResult.Refused(MetricRasterRefusal.INVALID_TRANSFORM),
                warpMetricRaster(source, 4, 4, bounds, Homography(invalid)),
            )
        }
        val beyondEdge = Homography(listOf(0.5, 0.0, Math.nextUp(10.25), 0.0, -0.5, 20.75, 0.0, 0.0, 1.0))
        assertEquals(
            MetricRasterResult.Refused(MetricRasterRefusal.OUTSIDE_SOURCE),
            warpMetricRaster(ByteArray(2 * 2 * 4), 2, 2, bounds, beyondEdge),
        )
    }

    private fun assertRuler(measured: List<Double>, expected: List<Double>) {
        assertEquals(expected.size, measured.size, "Every synthetic graduation must survive rectification")
        for ((actual, truth) in measured.zip(expected)) {
            assertTrue(abs(actual - truth) <= 0.5, "Tick $truth mm recovered at $actual mm")
        }
        // Section 8 optics-chain tolerance; synthetic evidence is not a measured phone profile.
        assertTrue(abs(measured.last() - measured.first() - (expected.last() - expected.first())) <= 2.5)
        for ((left, right) in measured.zipWithNext()) assertTrue(abs(right - left - 100.0) <= 2.5)
    }

    private fun darkRunCentres(size: Int, intensity: (Int) -> Int): List<Double> {
        val centres = mutableListOf<Double>()
        var start = -1
        for (i in 0..size) {
            if (i < size && intensity(i) < 128) {
                if (start < 0) start = i
            } else if (start >= 0) {
                centres += (start + i) / 2.0
                start = -1
            }
        }
        return centres
    }

    private fun camera(x: Double, y: Double): StillPixel {
        val depth = 1 + 0.00018 * x + 0.00008 * y
        return StillPixel((180 + 1.15 * x + 0.12 * y) / depth, (1150 + 0.04 * x - 1.1 * y) / depth)
    }

    private fun renderPhoto(): ByteArray {
        val photo = ByteArray(1600 * 1400 * 4)
        for (v in 0 until 1400) {
            for (u in 0 until 1600) {
                // Independent analytic inverse of the synthetic camera, not production frame code.
                val a = 1.15 - 0.00018 * u
                val b = 0.12 - 0.00008 * u
                val d = 0.04 - 0.00018 * v
                val e = -1.1 - 0.00008 * v
                val c = u - 180.0
                val f = v - 1150.0
                val det = a * e - b * d
                val x = (c * e - b * f) / det
                val y = (a * f - c * d) / det
                val xTick = (x / 100).roundToInt()
                val yTick = (y / 100).roundToInt()
                val horizontal = xTick in 1..9 && abs(x - xTick * 100) <= 0.75 &&
                    (abs(y - 200) <= 6 || abs(y - 600) <= 6)
                val vertical = yTick in 1..7 && abs(y - yTick * 100) <= 0.75 && abs(x - 1050) <= 6
                val shade = if (horizontal || vertical) 0.toByte() else 255.toByte()
                val offset = (v * 1600 + u) * 4
                for (channel in 0..2) photo[offset + channel] = shade
                photo[offset + 3] = 255.toByte()
            }
        }
        return photo
    }
}
