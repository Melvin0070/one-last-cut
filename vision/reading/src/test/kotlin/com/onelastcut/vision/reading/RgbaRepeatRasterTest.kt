package com.onelastcut.vision.reading

import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RgbaRepeatRasterTest {
    private val origin = PointMm(Mm(-17.25), Mm(780.75))

    @Test
    fun `packed sRGB is read in raster order as eight-bit Lab lightness`() {
        val rgba = intArrayOf(0, 0, 0, 255, 255, 0, 0, 255, 255, 255, 255, 255, 0, 255, 0, 128)
            .map { it.toByte() }.toByteArray()
        val raster = RgbaRepeatRaster(2, 2, Mm(0.5), origin, rgba, booleanArrayOf(true, false, true, true))
        assertEquals(origin, raster.topLeftTable)
        assertEquals(Mm(0.5), raster.pitch)
        assertEquals(0, raster.lightness(0, 0))
        assertEquals(136, raster.lightness(1, 0))
        assertEquals(255, raster.lightness(0, 1))
        assertNull(raster.lightness(1, 1))
        assertFalse(raster.isUsable(1, 0))
        assertTrue(raster.isUsable(0, 1))
    }

    @Test
    fun `truncated buffers cannot masquerade as a complete raster`() {
        assertFailsWith<IllegalArgumentException> {
            RgbaRepeatRaster(2, 2, Mm(0.5), origin, ByteArray(15), BooleanArray(4))
        }
        assertFailsWith<IllegalArgumentException> {
            RgbaRepeatRaster(2, 2, Mm(0.5), origin, ByteArray(16), BooleanArray(3))
        }
    }
}
