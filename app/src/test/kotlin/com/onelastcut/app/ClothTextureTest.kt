package com.onelastcut.app

import android.graphics.Bitmap
import android.graphics.Color
import com.onelastcut.core.model.Mm
import com.onelastcut.vision.capture.TagPair
import kotlin.math.hypot
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ClothTextureTest {
    private val survey = ScanTable(
        List(6) { Mm(100.0) },
        TagPair.entries.filterNot { it.optional }.associateWith {
            val a = it.first.value
            val b = it.second.value
            Mm(hypot((a % 3 - b % 3) * 600.0, (a / 3 - b / 3) * 1040.0))
        },
    )
    private val corners = listOf(
        ImageFraction(0.12, 0.1), ImageFraction(0.88, 0.2), ImageFraction(0.94, 0.9), ImageFraction(0.08, 0.8),
    )
    private val scan = ClothScan("estimate", corners, 1000, 500, survey)
    private val input = scan.applyTo(TapeInput())

    @Test
    fun `perspective crop preserves grain and the four corner colours`() {
        val colors = listOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW)
        val pixels = IntArray(100 * 100) { colors[(it % 100 / 50) + (it / 5000) * 2] }
        val photo = Bitmap.createBitmap(pixels, 100, 100, Bitmap.Config.ARGB_8888)
        val texture = assertNotNull(clothTexture(photo, scan, input))
        assertEquals(960, texture.width)
        assertEquals(480, texture.height)
        assertEquals(Color.RED, texture.getPixel(20, 20))
        assertEquals(Color.GREEN, texture.getPixel(940, 20))
        assertEquals(Color.BLUE, texture.getPixel(20, 460))
        assertEquals(Color.YELLOW, texture.getPixel(940, 460))
    }

    @Test
    fun `no projection without matching dimensions survey and valid corners`() {
        val photo = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888)
        assertNull(clothTexture(photo, scan, input.copy(length = "999")))
        assertNull(clothTexture(photo, scan.copy(table = null), input))
        assertNull(clothTexture(photo, scan.copy(width = null), input))
        assertNull(clothTexture(photo, scan.copy(table = survey.copy(bars = emptyList())), input))
        for (points in listOf(
            corners.reversed(), corners.drop(1), List(4) { corners.first() },
            listOf(corners[0], corners[2], corners[1], corners[3]),
            corners.dropLast(1) + ImageFraction(Double.NaN, 0.6),
            corners.dropLast(1) + ImageFraction(-0.01, 0.6),
        )) {
            assertNull(clothTexture(photo, scan.copy(corners = points), input))
        }
        photo.recycle()
        assertNull(clothTexture(photo, scan, input))
    }
}
