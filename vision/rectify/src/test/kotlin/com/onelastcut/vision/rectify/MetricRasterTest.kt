package com.onelastcut.vision.rectify

import com.onelastcut.core.model.Mm
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs

class MetricRasterTest {
    @Test
    fun `footprint just outside sensor cannot round onto its edge`() {
        val h = doubleArrayOf(2.0, 0.0, Math.nextUp(-0.5), 0.0, -2.0, 1.5, 0.0, 0.0, 1.0)
        assertEquals(
            MetricRasterResult.Refused(MetricRasterRefusal.OUTSIDE_SOURCE),
            warpMetricRaster(pattern(2, 2), 2, 2, bounds(0.0, 0.0, 1.0, 1.0), h),
        )
    }

    @Test
    fun `table origin and half pixel centres recover source without shift or flip`() {
        val source = pattern(4, 3)
        val raster = assertIs<MetricRasterResult.Success>(
            warpMetricRaster(
                source, 4, 3, bounds(10.0, 20.0, 12.0, 21.5),
                doubleArrayOf(2.0, 0.0, -20.5, 0.0, -2.0, 42.5, 0.0, 0.0, 1.0),
            ),
        )
        assertContentEquals(source, raster.rgba)
        assertEquals(Mm(0.5), raster.frame.mmPerPx)
        assertEquals(MetricRasterWorldPoint(Mm(10.25), Mm(21.25)), raster.frame.toWorld(MetricRasterPoint(0.5, 0.5)))
        assertEquals(MetricRasterPoint(3.5, 2.5), raster.frame.toRaster(MetricRasterWorldPoint(Mm(11.75), Mm(20.25))))
        assertEquals(MetricRasterPoint(0.0, 0.0), raster.frame.toRaster(MetricRasterWorldPoint(Mm(10.0), Mm(21.5))))
    }

    @Test
    fun `unaligned bounds round outward and projective interpolation preserves four channels`() {
        // World centres (.25,.35) and (.75,.35) map to (.2,.4) and (.27,.24).
        val h = doubleArrayOf(0.75, 0.0, 0.1125, 0.0, 1.0, 0.25, 2.0, 0.0, 1.0)
        val area = bounds(0.0, 0.2, 0.8, 0.6)
        val raster = assertIs<MetricRasterResult.Success>(warpMetricRaster(pattern(2, 2), 2, 2, area, h))
        assertEquals(2, raster.frame.width)
        assertEquals(1, raster.frame.height)
        assertEquals(MetricRasterWorldPoint(Mm(1.0), Mm(0.6 - 0.5)), raster.frame.toWorld(MetricRasterPoint(2.0, 1.0)))
        assertContentEquals(byteArrayOf(28, 22, 10, 224.toByte(), 25, 19, 11, 227.toByte()), raster.rgba)
        val rescaled = assertIs<MetricRasterResult.Success>(
            warpMetricRaster(pattern(2, 2), 2, 2, area, h.map { -it * 1e200 }.toDoubleArray()),
        )
        assertContentEquals(raster.rgba, rescaled.rgba)
    }

    @Test
    fun `horizon intersecting only the outward extension refuses the whole warp`() {
        val h = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 1.0, 0.0, -0.9)
        assertEquals(
            MetricRasterResult.Refused(MetricRasterRefusal.PROJECTIVE_HORIZON),
            warpMetricRaster(pattern(8, 8), 8, 8, bounds(0.0, 0.0, 0.8, 0.5), h),
        )
    }

    @Test
    fun `sample centre inside source does not excuse cell footprint outside sensor`() {
        val h = doubleArrayOf(4.0, 0.0, -1.0, 0.0, 4.0, -1.0, 0.0, 0.0, 1.0)
        assertEquals(
            MetricRasterResult.Refused(MetricRasterRefusal.OUTSIDE_SOURCE),
            warpMetricRaster(pattern(2, 2), 2, 2, bounds(0.0, 0.0, 0.5, 0.5), h),
        )
    }

    @Test
    fun `footprint touching every sensor edge is accepted under a negative projective scale`() {
        val source = pattern(2, 2)
        val h = doubleArrayOf(-2.0, 0.0, 0.5, 0.0, 2.0, -1.5, 0.0, 0.0, -1.0)
        val raster = assertIs<MetricRasterResult.Success>(
            warpMetricRaster(source, 2, 2, bounds(0.0, 0.0, 1.0, 1.0), h),
        )
        assertContentEquals(source, raster.rgba)
    }

    @Test
    fun `outside centre domain refuses even inside physical pixel footprint`() {
        val h = doubleArrayOf(0.5, 0.0, -0.25, 0.0, -2.0, 0.5, 0.0, 0.0, 1.0)
        assertEquals(
            MetricRasterResult.Refused(MetricRasterRefusal.OUTSIDE_SOURCE),
            warpMetricRaster(pattern(2, 2), 2, 2, bounds(0.0, 0.0, 0.5, 0.5), h),
        )
        h[2] = 1.0
        assertEquals(
            MetricRasterResult.Refused(MetricRasterRefusal.OUTSIDE_SOURCE),
            warpMetricRaster(pattern(2, 2), 2, 2, bounds(0.0, 0.0, 0.5, 0.5), h),
        )
    }

    @Test
    fun `invalid buffers geometry and excessive dimensions refuse before allocating`() {
        val h = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0)
        val area = bounds(0.0, 0.0, 1.0, 1.0)
        fun expect(reason: MetricRasterRefusal, result: MetricRasterResult) {
            assertEquals(MetricRasterResult.Refused(reason), result)
        }
        expect(MetricRasterRefusal.INVALID_SOURCE, warpMetricRaster(ByteArray(15), 2, 2, area, h))
        expect(
            MetricRasterRefusal.INVALID_SOURCE,
            warpMetricRaster(ByteArray(0), Int.MAX_VALUE, Int.MAX_VALUE, area, h),
        )
        expect(
            MetricRasterRefusal.INVALID_BOUNDS,
            warpMetricRaster(pattern(2, 2), 2, 2, area.copy(xMin = Mm(Double.NaN)), h),
        )
        expect(MetricRasterRefusal.INVALID_BOUNDS, warpMetricRaster(pattern(2, 2), 2, 2, area.copy(yMax = Mm(0.0)), h))
        expect(MetricRasterRefusal.RASTER_LIMIT, warpMetricRaster(pattern(2, 2), 2, 2, area.copy(yMax = Mm(1e10)), h))
        expect(
            MetricRasterRefusal.RASTER_LIMIT,
            warpMetricRaster(pattern(2, 2), 2, 2, bounds(0.0, 0.0, 2500.0, 2500.0), h),
        )
        h[8] = Double.POSITIVE_INFINITY
        expect(MetricRasterRefusal.INVALID_TRANSFORM, warpMetricRaster(pattern(2, 2), 2, 2, area, h))
        h[8] = 0.0
        expect(MetricRasterRefusal.INVALID_TRANSFORM, warpMetricRaster(pattern(2, 2), 2, 2, area, h))
    }

    @Test
    fun `finite coefficients projecting beyond floating point range refuse in footprint preflight`() {
        val h = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1e-300)
        assertEquals(
            MetricRasterResult.Refused(MetricRasterRefusal.OUTSIDE_SOURCE),
            warpMetricRaster(pattern(2, 2), 2, 2, bounds(1e10, 0.0, 1e10 + 0.5, 0.5), h),
        )
    }

    @Test
    fun `cancellation during sampling never returns a partial raster`() {
        val h = doubleArrayOf(2.0, 0.0, -0.5, 0.0, -2.0, 2.5, 0.0, 0.0, 1.0)
        var checks = 0
        assertEquals(
            MetricRasterResult.Refused(MetricRasterRefusal.CANCELLED),
            warpMetricRaster(pattern(3, 3), 3, 3, bounds(0.0, 0.0, 1.5, 1.5), h) { ++checks >= 3 },
        )
        assertEquals(3, checks)
    }

    private fun bounds(xMin: Double, yMin: Double, xMax: Double, yMax: Double) =
        MetricRasterBounds(Mm(xMin), Mm(yMin), Mm(xMax), Mm(yMax))

    private fun pattern(width: Int, height: Int): ByteArray = ByteArray(width * height * 4) { index ->
        val x = index / 4 % width
        val y = index / 4 / width
        when (index % 4) {
            0 -> 12 + 20 * x + 30 * y
            1 -> 10 + 10 * x + 25 * y
            2 -> 28 * x + 50 * x * y
            else -> 240 - 20 * x - 30 * y
        }.toByte()
    }
}
