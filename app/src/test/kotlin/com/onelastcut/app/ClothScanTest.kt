package com.onelastcut.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import com.onelastcut.core.model.Mm
import com.onelastcut.vision.capture.TagPair
import kotlin.math.hypot
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ClothScanTest {
    private val survey = ScanTable(
        List(6) { Mm(100.0) },
        TagPair.entries.filterNot { it.optional }.associateWith {
            val a = it.first.value
            val b = it.second.value
            Mm(hypot((a % 3 - b % 3) * 600.0, (a / 3 - b / 3) * 1040.0))
        },
    )

    private fun scene() = javaClass.getResourceAsStream("/classic-clean-seed12/scene.png")!!.use {
        BitmapFactory.decodeStream(it)!!.copy(Bitmap.Config.ARGB_8888, true)
    }

    @Test
    fun `unscaled edges never prefill millimetres`() {
        val photo = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
        photo.eraseColor(android.graphics.Color.WHITE)
        val blank = ClothScanner.read(photo, null)
        assertTrue(blank.corners.isEmpty())
        Canvas(photo).drawRect(100f, 120f, 500f, 400f, Paint())
        val result = ClothScanner.read(photo, null)
        assertEquals(4, result.corners.size)
        assertNull(result.grain)
        assertNull(result.width)
    }

    @Test
    fun `only a surveyed plain rectangle gets dimensions`() {
        val photo = scene()
        assertNull(ClothScanner.read(photo, null).grain)
        val original = ClothScanner.read(photo, survey)
        assertNull(original.grain)
        val canvas = Canvas(photo)
        // Use the analytic table corners in tools/scenes/generate.py to place an 800 × 550 mm test rectangle.
        val m = Matrix()
        m.setPolyToPoly(
            floatArrayOf(-180f, -180f, 1380f, -180f, 1380f, 1220f, -180f, 1220f), 0,
            floatArrayOf(47f, 923f, 1240f, 901f, 1181f, 76f, 93f, 40f), 0, 4,
        )
        canvas.concat(m)
        canvas.drawRect(200f, 245f, 1000f, 795f, Paint().apply { color = android.graphics.Color.CYAN })
        val scan = ClothScanner.read(photo, survey)
        assertTrue(scan.grain in 795..800, scan.toString())
        assertTrue(scan.width in 545..550)
        assertEquals(4, scan.corners.size)
        val edited = scan.applyTo(TapeInput()).copy(length = "790")
        assertEquals("790", edited.length)
        assertEquals(scan.width.toString(), edited.width)
        canvas.drawRect(-70f, -70f, 70f, 70f, Paint())
        assertNull(ClothScanner.read(photo, survey).grain)
    }
}
