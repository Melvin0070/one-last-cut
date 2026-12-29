package com.onelastcut.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.os.Looper
import com.onelastcut.core.model.Mm
import com.onelastcut.vision.capture.CameraJpeg
import com.onelastcut.vision.capture.TagPair
import java.io.ByteArrayOutputStream
import kotlin.math.hypot
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FullSizeScanTest {
    @get:Rule val directory = TemporaryFolder()

    private val survey = ScanTable(
        List(6) { Mm(100.0) },
        TagPair.entries.filterNot { it.optional }.associateWith {
            val a = it.first.value
            val b = it.second.value
            Mm(hypot((a % 3 - b % 3) * 600.0, (a / 3 - b / 3) * 1040.0))
        },
    )

    private fun jpeg(width: Int, height: Int, rotation: Int = 0): CameraJpeg {
        val photo = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        photo.eraseColor(Color.WHITE)
        return encode(photo, rotation)
    }

    private fun encode(photo: Bitmap, rotation: Int = 0): CameraJpeg {
        val out = ByteArrayOutputStream()
        photo.compress(Bitmap.CompressFormat.JPEG, 95, out)
        // Only the camera module may make one of these, and a unit test has no camera.
        return CameraJpeg::class.java.constructors.single()
            .newInstance(out.toByteArray(), photo.width, photo.height, rotation, 0L) as CameraJpeg
    }

    // The analytic table corners in tools/scenes/generate.py, in the 1280 × 960 scene.
    private fun tableToImage() = Matrix().apply {
        setPolyToPoly(
            floatArrayOf(-180f, -180f, 1380f, -180f, 1380f, 1220f, -180f, 1220f), 0,
            floatArrayOf(47f, 923f, 1240f, 901f, 1181f, 76f, 93f, 40f), 0, 4,
        )
    }

    /** The rendered table with an 800 × 550 mm rectangle, enlarged [scale] times. Enlarging also softens the edges. */
    private fun table(scale: Float): Bitmap {
        val scene = javaClass.getResourceAsStream("/classic-clean-seed12/scene.png")!!.use {
            BitmapFactory.decodeStream(it)!!
        }
        val photo = Bitmap.createBitmap(
            (scene.width * scale).toInt(), (scene.height * scale).toInt(), Bitmap.Config.ARGB_8888,
        )
        val canvas = Canvas(photo)
        canvas.scale(scale, scale)
        canvas.drawBitmap(scene, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        canvas.concat(tableToImage())
        canvas.drawRect(200f, 245f, 1000f, 795f, Paint().apply { color = Color.CYAN })
        return photo
    }

    /** The same table drawn at full size, so its edges are as sharp as the pixels allow. */
    private fun drawn(): Bitmap {
        val bits = listOf(
            0xff95c5cfafd3f7ffuL, 0xff93d187cfa5edffuL, 0xff91dbbfedf7e3ffuL,
            0xff8df1b1ad9bcfffuL, 0xff8b87a1ebbfbbffuL, 0xff879d93a9e3a7ffuL,
        )
        val photo = Bitmap.createBitmap(4000, 3000, Bitmap.Config.ARGB_8888)
        photo.eraseColor(Color.rgb(40, 110, 70))
        val canvas = Canvas(photo)
        canvas.scale(3.125f, 3.125f)
        canvas.concat(tableToImage())
        fun box(left: Float, near: Float, width: Float, height: Float, fill: Int) = canvas.drawRect(
            left, near, left + width, near + height, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fill },
        )
        for (id in 0..5) {
            val x = id % 3 * 600f
            val y = id / 3 * 1040f
            box(x - 105, y - 148, 210f, 296f, Color.WHITE)
            box(x - 60, y - 60, 120f, 120f, Color.BLACK)
            for (cell in 0..63) {
                if (bits[id] shr cell and 1uL == 1uL) continue
                box(x - 60 + cell % 8 * 15, y + 45 - cell / 8 * 15, 15f, 15f, Color.WHITE)
            }
        }
        box(200f, 245f, 800f, 550f, Color.CYAN)
        return photo
    }

    private fun blurred(photo: Bitmap, sigma: Double): Bitmap {
        val w = photo.width
        val h = photo.height
        val pixels = IntArray(w * h).also { photo.getPixels(it, 0, w, 0, 0, w, h) }
        val radius = (sigma * 3).toInt()
        val kernel =
            DoubleArray(2 * radius + 1) { kotlin.math.exp(-(it - radius) * (it - radius) / (2 * sigma * sigma)) }
        val total = kernel.sum()
        for (step in intArrayOf(1, w)) {
            val source = pixels.copyOf()
            for (i in pixels.indices) {
                val at = if (step == 1) i % w else i / w
                val last = if (step == 1) w - 1 else h - 1
                var r = 0.0
                var g = 0.0
                var b = 0.0
                for (k in -radius..radius) {
                    val p = source[i + ((at + k).coerceIn(0, last) - at) * step]
                    r += kernel[k + radius] * Color.red(p)
                    g += kernel[k + radius] * Color.green(p)
                    b += kernel[k + radius] * Color.blue(p)
                }
                pixels[i] = Color.rgb((r / total).toInt(), (g / total).toInt(), (b / total).toInt())
            }
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun attached(image: CameraJpeg, files: TicketFiles) = files.attach(LiveTicket("A", consentAt = 1), image)

    @Test
    fun `the scanner is given every pixel while the preview stays small`() = runBlocking<Unit> {
        val files = TicketFiles(directory.root)
        val ticket = attached(jpeg(4000, 3000), files)
        val preview = files.preview(ticket)
        assertEquals(1000 to 750, preview.width to preview.height)
        var given: Bitmap? = null
        val scan = files.scan(ticket, null) { photo, _ ->
            assertEquals(4000 to 3000, photo.width to photo.height)
            assertFalse(photo.isRecycled)
            given = photo
            ClothScan("read")
        }
        assertEquals("read", scan.message)
        assertEquals(ScanPixels(4000, 3000, 1), scan.pixels)
        assertTrue(assertNotNull(given).isRecycled, "The full-size photo must be released after the scan")
    }

    @Test
    fun `a still over the memory bound is halved and the scan records it`() = runBlocking<Unit> {
        assertEquals(1, scanSample(4000, 3000))
        assertEquals(1, scanSample(4608, 3456))
        assertEquals(2, scanSample(8160, 6120))
        for ((w, h) in listOf(4000 to 3000, 4608 to 3456, 8160 to 6120, 8192 to 8192)) {
            val sample = scanSample(w, h)
            assertTrue((w / sample).toLong() * (h / sample) * 4 <= 64_000_000)
        }
        val files = TicketFiles(directory.root)
        val scan = files.scan(attached(jpeg(6000, 4000), files), null) { _, _ -> ClothScan("read") }
        assertEquals(ScanPixels(3000, 2000, 2), scan.pixels)
    }

    @Test
    fun `corners found on the unrotated still match the rotated preview`() = runBlocking<Unit> {
        val expected = mapOf(
            0 to ImageFraction(0.25, 0.125), 90 to ImageFraction(0.875, 0.25),
            180 to ImageFraction(0.75, 0.875), 270 to ImageFraction(0.125, 0.75),
        )
        for ((rotation, corner) in expected) {
            val files = TicketFiles(directory.newFolder())
            val scan = files.scan(attached(jpeg(1600, 1200, rotation), files), null) { _, _ ->
                ClothScan("read", listOf(ImageFraction(0.25, 0.125)))
            }
            assertEquals(corner, scan.corners.single(), "$rotation degrees")
        }
    }

    @Test
    fun `running out of memory on the full size photo is reported and nothing smaller is scanned`() =
        runBlocking<Unit> {
            val files = TicketFiles(directory.root) { _, _ -> throw OutOfMemoryError("test") }
            val ticket = attached(jpeg(4000, 3000), files)
            val scan = files.scan(ticket, survey) { _, _ -> fail("Scanned after a failed decode") }
            assertEquals(ClothScan(SCAN_LOW_MEMORY), scan)
        }

    @Test
    fun `an undecodable full size photo is reported and nothing smaller is scanned`() = runBlocking<Unit> {
        val files = TicketFiles(directory.root) { _, _ -> null }
        val ticket = attached(jpeg(4000, 3000), files)
        val scan = files.scan(ticket, survey) { _, _ -> fail("Scanned after a failed decode") }
        assertEquals(ClothScan(SCAN_UNREADABLE), scan)
        assertNull(scan.applyTo(TapeInput("900", "700")).length.toIntOrNull())
    }

    @Test
    fun `running out of memory inside the scan is reported and the photo is released`() = runBlocking<Unit> {
        val files = TicketFiles(directory.root)
        var given: Bitmap? = null
        val scan = files.scan(attached(jpeg(1600, 1200), files), survey) { photo, _ ->
            given = photo
            throw OutOfMemoryError("test")
        }
        assertEquals(SCAN_LOW_MEMORY, scan.message)
        assertTrue(assertNotNull(given).isRecycled)
    }

    @Test
    fun `a photo that changed on disk is never scanned`() = runBlocking<Unit> {
        val files = TicketFiles(directory.root)
        val ticket = attached(jpeg(1600, 1200), files)
        val stale = ticket.copy(photo = ticket.photo!!.copy(hash = "0"))
        assertFailsWith<IllegalStateException> {
            files.scan(stale, null) { _, _ -> fail("Scanned a changed photo") }
        }
    }

    @Test
    fun `a full size table is measured with sharp and with soft edges`() {
        val sharp = table(3.2f)
        for (photo in listOf(sharp, blurred(sharp, 4.0))) {
            val scan = ClothScanner.read(photo, survey)
            assertTrue(scan.grain in 794..801, scan.toString())
            assertTrue(scan.width in 544..551, scan.toString())
        }
    }

    @Test
    fun `a sharp 12 MP still is decoded and measured to the millimetre`() = runBlocking<Unit> {
        val files = TicketFiles(directory.root)
        val ticket = attached(encode(drawn()), files)
        val scan = files.scan(ticket, survey)
        assertTrue(scan.grain in 798..801, scan.toString())
        assertTrue(scan.width in 548..551, scan.toString())
    }

    @Test
    fun `capture and rescan both measure the full size photo`() {
        val model = LiveOrders(RuntimeEnvironment.getApplication())
        fun settle() {
            val deadline = System.nanoTime() + 60_000_000_000
            shadowOf(Looper.getMainLooper()).idle()
            while (model.busy) {
                check(System.nanoTime() < deadline) { "The order never settled" }
                Thread.sleep(10)
                shadowOf(Looper.getMainLooper()).idle()
            }
            assertNull(model.error)
        }
        settle()
        model.configure(survey) {}
        settle()
        model.create("A", tapeOnly = false)
        settle()
        val photo = table(3.2f)
        model.capture(encode(photo))
        settle()
        val captured = assertNotNull(model.active?.scan)
        assertEquals(ScanPixels(photo.width, photo.height, 1), captured.pixels)
        assertTrue(captured.grain in 794..801, captured.toString())
        assertTrue(assertNotNull(model.preview).width <= 1500)
        model.scanAgain()
        settle()
        // Two runs take different times. Everything measured has to be the same.
        fun untimed(scan: ClothScan?) = scan?.eachReading { it.copy(reading = it.reading?.copy(millis = 0)) }
        assertEquals(untimed(captured), untimed(model.active?.scan))
    }
}
