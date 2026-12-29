package com.onelastcut.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Um
import com.onelastcut.vision.capture.TagPair
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Drawn photos only: nothing here says how a real cloth looks. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CustomerPictureTest {
    private val survey = ScanTable(
        List(6) { Mm(100.0) },
        TagPair.entries.filterNot { it.optional }.associateWith {
            val a = it.first.value
            val b = it.second.value
            Mm(hypot((a % 3 - b % 3) * 800.0, (a / 3 - b / 3) * 1590.0))
        },
    )

    /** 1 px per 2 mm, seen square on, with the cloth's upper-left corner at 100, 100. */
    private val photo = Bitmap.createBitmap(1000, 800, Bitmap.Config.ARGB_8888).also { image ->
        image.eraseColor(MAT)
        val canvas = Canvas(image)
        canvas.drawRect(100f, 100f, 900f, 700f, Paint().apply { color = CLOTH })
        canvas.drawRect(100f, 100f, 900f, 130f, Paint().apply { color = BORDER })
    }

    private fun um(x: Int, y: Int) = PointUm(Um(x * 1000L), Um(y * 1000L))

    private fun ticket(outline: ScannedOutline? = null, damage: List<PhotoArea> = emptyList()): LiveTicket {
        val base = TapeInput("1600", "1200", sampleSizeM, "6")
        val stock = if (outline == null && damage.isEmpty()) null else PhotoCloth(outline, damage)
        val input = base.copy(photo = stock)
        val sheet = assertNotNull(LivePlanning.sheet(input))
        // An audited scan keeps the corners of the squared rectangle, which lies inside the cloth.
        val left = -(sheet.cloth?.vertices?.minOf { it.x.value } ?: 0L) / 2000.0
        val top = -(sheet.cloth?.vertices?.minOf { it.y.value } ?: 0L) / 2000.0
        val (w, h) = sheet.length.value / 2000.0 to sheet.width.value / 2000.0
        val corners = listOf(0.0 to 0.0, w to 0.0, w to h, 0.0 to h)
            .map { (x, y) -> ImageFraction((100 + left + x) / 1000, (100 + top + y) / 800) }
        val scan = ClothScan("estimate", corners, 1600, 1200, survey, outline = outline, origin = um(0, 0))
        val options = runBlocking { LivePlanning.solve(input) }
        return LiveTicket(
            "A", input = input, scan = scan, photo = OrderPhoto("a.jpg", 0, "a"), step = LiveStep.LAYOUT,
            options = options,
        )
    }

    private fun LiveTicket.pieces() = assertNotNull(LivePlanning.replay(input, options.first { it.fit != null }))

    private fun Bitmap.count(shade: Int): Int {
        val pixels = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }
        return pixels.count { it == shade }
    }

    @Test
    fun `the pieces lie on the customer's own untinted cloth, and the mat is left out`() {
        val ticket = ticket()
        val drawn = assertNotNull(layoutPicture(ticket, ticket.pieces(), photo))
        assertEquals(PictureSource.PHOTO, drawn.source)
        assertEquals(0, drawn.image.count(MAT))
        val cloth = drawn.image.count(CLOTH)
        assertTrue(cloth > drawn.image.width * drawn.image.height / 2, "Only $cloth px keep the cloth's colour")
        assertTrue(drawn.image.count(BORDER) > 10_000)
        assertTrue(!drawn.damaged)
    }

    @Test
    fun `an audited cloth is drawn to its measured edge with its damage marked`() {
        val ring = listOf(um(0, 0), um(1600, 6), um(1594, 1200), um(4, 1194))
        val outline = ScannedOutline(ring, emptyList(), Um(3_000), Um(10_000))
        val hurt = PhotoArea(Um(1_300_000), Um(900_000), Um(1_400_000), Um(1_000_000))
        val ticket = ticket(outline, listOf(hurt))
        assertEquals(SizeBasis.AUDITED, ticket.basis)
        val drawn = assertNotNull(layoutPicture(ticket, ticket.pieces(), photo))
        System.getProperty("customer.picture")?.let { path ->
            File(path).outputStream().use { drawn.image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        assertEquals(PictureSource.PHOTO, drawn.source)
        assertTrue(drawn.damaged)
        assertTrue(drawn.image.count(DAMAGE) > 1_000)
        val sheet = assertNotNull(LivePlanning.sheet(ticket.input))
        val long = assertNotNull(sheet.cloth).vertices.run { maxOf { it.x.value } - minOf { it.x.value } }
        val wide = assertNotNull(sheet.cloth).vertices.run { maxOf { it.y.value } - minOf { it.y.value } }
        assertTrue(long > sheet.length.value, "The cloth reaches past the rectangle that was planned in")
        // Arrow strip and padding aside, the picture has the cloth's own proportions.
        val scale = 2000.0 / long
        assertTrue(abs(drawn.image.width - long * scale) < 60)
        assertTrue(drawn.image.height - wide * scale in 0.0..250.0)
    }

    @Test
    fun `a drawing that does not use the photo says why`() {
        val ticket = ticket()
        val pieces = ticket.pieces()
        assertEquals(PictureSource.PHOTO_NOT_PLACED, layoutPicture(ticket, pieces, null)?.source)
        val moved = ticket.copy(scan = ticket.scan?.copy(corners = emptyList()))
        assertEquals(PictureSource.PHOTO_NOT_PLACED, layoutPicture(moved, pieces, photo)?.source)
        val corrected = ticket.copy(scan = ticket.scan?.copy(grain = 1500))
        assertEquals(PictureSource.SIZE_CHANGED, layoutPicture(corrected, pieces, photo)?.source)
        val taped = ticket.copy(scan = null, photo = null, tapeOnly = true)
        val drawn = assertNotNull(layoutPicture(taped, pieces, null))
        assertEquals(PictureSource.ENTERED_SIZE, drawn.source)
        assertEquals(0, drawn.image.count(CLOTH))
    }

    @Test
    fun `nothing is drawn without a layout or a cloth`() {
        val ticket = ticket()
        assertNull(layoutPicture(ticket, emptyList(), photo))
        assertNull(layoutPicture(ticket.copy(input = ticket.input.copy(length = "")), ticket.pieces(), photo))
    }

    private companion object {
        val MAT = Color.rgb(20, 90, 60)
        val CLOTH = Color.rgb(150, 40, 110)
        val BORDER = Color.rgb(220, 180, 60)
        val DAMAGE = Color.rgb(0x9C, 0x32, 0x20)
    }
}
