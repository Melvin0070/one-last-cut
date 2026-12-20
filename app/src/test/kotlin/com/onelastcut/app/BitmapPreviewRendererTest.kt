package com.onelastcut.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import com.onelastcut.core.model.Axis
import com.onelastcut.core.model.CaptureMode
import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.FileRef
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.Homography
import com.onelastcut.core.model.Layout
import com.onelastcut.core.model.MeasurementAudit
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Piece
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.Placement
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Polygon
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.RectifiedPlan
import com.onelastcut.core.model.Rigid2D
import com.onelastcut.core.model.SearchBasis
import com.onelastcut.core.model.SurveyId
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.UncertainPolygon
import com.onelastcut.core.model.Variant
import com.onelastcut.core.model.VariantId
import com.onelastcut.core.model.VecMm
import com.onelastcut.core.model.Verdict
import java.io.File
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A 200 × 120 mm cloth photographed at 1 mm per pixel, its table frame equal to its cloth frame. Every raster pixel
 * has its own colour, so a pixel in a preview can be traced back to the spot of cloth it was taken from.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BitmapPreviewRendererTest {
    private lateinit var filesDir: File
    private val raster = FileRef("orders/o1/raster.png")

    @Before
    fun setUp() {
        filesDir = RuntimeEnvironment.getApplication().filesDir
        filesDir.resolve("previews").deleteRecursively()
        val bitmap = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        for (v in 0 until H) for (u in 0 until W) bitmap.setPixel(u, v, clothColour(u + 0.5, H - v - 0.5))
        filesDir.resolve(raster.path).apply { parentFile!!.mkdirs() }
            .outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun `the on-cloth view is the cloth seen from above with the placed pieces at full brightness`() {
        val layout = Layout(listOf(bodyAt, sleeveTurnedMirrored), emptyList(), null)
        val set = renderer(layout).render(plan(), layout)

        val onCloth = decode(set.onCloth)
        assertEquals(W, onCloth.width)
        assertEquals(H, onCloth.height)
        // Body, turn 0: cloth x 20..80, y 30..70. Sleeve, turn 90 mirrored: cloth x 120..150, y 40..90.
        // Seen from above, cloth +y is up: cloth (x, y) is pixel (x, 120 - y).
        assertShows(onCloth, at = 50, H - 50, cloth = 50.0, 50.0)
        assertShows(onCloth, at = 135, H - 65, cloth = 135.0, 65.0)
        assertShows(onCloth, at = 125, H - 85, cloth = 125.0, 85.0)
        assertDimmed(onCloth, at = 100, H - 100, cloth = 100.0, 100.0)
        assertDimmed(onCloth, at = 135, H - 30, cloth = 135.0, 30.0)
        // Where the sleeve would lie had its turn been ignored (cloth x 150..200, y 40..70).
        assertDimmed(onCloth, at = 175, H - 55, cloth = 175.0, 55.0)
        assertDimmed(onCloth, at = 50, H - 85, cloth = 50.0, 85.0)
    }

    @Test
    fun `the garment views show each cut piece face up with its hem down`() {
        val layout = Layout(listOf(sleeveTurnedMirrored), emptyList(), null)
        val set = renderer(layout).render(plan(), layout)

        assertEquals(2, set.asGarment.size)
        set.asGarment.forEach { ref ->
            val view = decode(ref)
            // 30 × 50 mm sleeve with a 20 mm margin all round.
            assertEquals(70, view.width)
            assertEquals(90, view.height)
            // The sleeve's length runs along cloth +y, which is up in the photo, so it is turned half round:
            // garment point (i, j) is cloth (150 - i, 40 + j), and the hem (garment y 50) is the bottom row.
            assertShows(view, at = 25, 30, cloth = 145.0, 50.0)
            assertShows(view, at = 40, 65, cloth = 130.0, 85.0)
            assertShows(view, at = 47, 25, cloth = 123.0, 45.0)
            assertFalse(isCloth(view.getPixel(10, 45)), "margin is not cloth")
            assertFalse(isCloth(view.getPixel(35, 80)), "below the hem is not cloth")
        }
    }

    @Test
    fun `a placement of a piece the renderer was not given is not drawn`() {
        val ghost = bodyAt.copy(pieceId = PieceId("ghost"))
        val layout = Layout(listOf(sleeveTurnedMirrored, ghost), emptyList(), null)
        val renderer = renderer(layout)

        assertEquals(PreviewDrawing.NotDrawn(NotDrawnReason.LAYOUT_NOT_DRAWABLE), renderer.draw(plan(), layout))
        assertNothingDrawn(renderer.render(plan(), layout))
    }

    @Test
    fun `a missing or unreadable raster is not replaced by a guessed picture`() {
        val layout = Layout(listOf(bodyAt), emptyList(), null)
        val renderer = renderer(layout)
        val missing = plan(FileRef("orders/o1/gone.png"))
        assertEquals(PreviewDrawing.NotDrawn(NotDrawnReason.NO_RASTER), renderer.draw(missing, layout))
        assertNothingDrawn(renderer.render(missing, layout))

        val junk = FileRef("orders/o1/junk.png")
        filesDir.resolve(junk.path).writeText("not an image")
        assertEquals(PreviewDrawing.NotDrawn(NotDrawnReason.NO_RASTER), renderer.draw(plan(junk), layout))
    }

    @Test
    fun `a piece the photo does not cover is not drawn`() {
        val off = bodyAt.copy(at = PointUm(Um(170_000), Um(70_000)))
        val layout = Layout(listOf(off), emptyList(), null)
        assertEquals(
            PreviewDrawing.NotDrawn(NotDrawnReason.RASTER_DOES_NOT_COVER),
            renderer(layout).draw(plan(), layout),
        )
    }

    @Test
    fun `a layout other than the one the scene's verdict carries is not drawn`() {
        val scened = Layout(listOf(bodyAt), emptyList(), null)
        val other = Layout(listOf(sleeveTurnedMirrored), emptyList(), null)
        assertEquals(
            PreviewDrawing.NotDrawn(NotDrawnReason.LAYOUT_NOT_IN_SCENE),
            renderer(scened).draw(plan(), other),
        )
        val noScene = BitmapPreviewRenderer(filesDir) { null }
        assertEquals(PreviewDrawing.NotDrawn(NotDrawnReason.NO_SCENE), noScene.draw(plan(), other))
    }

    @Test
    fun `an unverified verdict is not drawn even with a readable raster`() {
        val layout = Layout(listOf(bodyAt), emptyList(), null)
        val unverified = fits(layout).let { it.copy(basis = it.basis.copy(proof = Proof.INCOMPLETE)) }
        val renderer = BitmapPreviewRenderer(filesDir) { scene(unverified) }
        assertEquals(PreviewDrawing.NotDrawn(NotDrawnReason.LAYOUT_NOT_DRAWABLE), renderer.draw(plan(), layout))
    }

    private fun renderer(layout: Layout) = BitmapPreviewRenderer(filesDir) { scene(fits(layout)) }

    private fun scene(verdict: Verdict) = PreviewScene(
        verdict = verdict,
        variant = Variant(VariantId("as_asked"), Um(0), null, null),
        pieces = listOf(rect("body", "front", 40.0, 60.0), rect("sleeve", "sleeve", 30.0, 50.0)),
        cloth = cloth,
        rasterLeft = Mm(0.0),
        rasterTop = Mm(H.toDouble()),
    )

    private fun fits(layout: Layout) = Verdict.Fits(
        layout, FoldScheme.FLAT, Um(5_000), null,
        SearchBasis(Um(5_000), Turn.entries.toSet(), Um(5_000), Um(3_000), Proof.SAFE_LAYOUT, 0, 1, 1),
    )

    private fun plan(image: FileRef = raster) = RectifiedPlan(
        imageRef = image,
        mmPerPx = 1.0,
        imageToTable = Homography(listOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0)),
        surveyId = SurveyId("s1"),
        tagHull = corners(W.toDouble(), H.toDouble()),
        audit = MeasurementAudit(0.4, 4, emptyList(), 5.0),
        baseGuard = Mm(10.0),
        accuracyMeasured = false,
        partial = false,
    )

    private fun decode(ref: FileRef): Bitmap {
        val file = filesDir.resolve(ref.path)
        assertTrue(file.isFile, "${ref.path} was written")
        assertTrue(file.canonicalPath.startsWith(filesDir.canonicalPath), "stays in app-private files")
        return BitmapFactory.decodeFile(file.path)
    }

    private fun assertShows(image: Bitmap, at: Int, y: Int, cloth: Double, clothY: Double) {
        val got = image.getPixel(at, y)
        val want = clothColour(cloth, clothY)
        val off = channels(got).zip(channels(want)).maxOf { (a, b) -> abs(a - b) }
        assertTrue(off <= TOLERANCE, "pixel ($at, $y) shows ${hex(got)}, cloth there is ${hex(want)}")
    }

    private fun assertDimmed(image: Bitmap, at: Int, y: Int, cloth: Double, clothY: Double) {
        val got = channels(image.getPixel(at, y)).sum()
        val full = channels(clothColour(cloth, clothY)).sum()
        assertTrue(got < full / 2, "pixel ($at, $y) is not dimmed: $got of $full")
    }

    private fun isCloth(pixel: Int) = Color.blue(pixel) > 150

    private fun assertNothingDrawn(set: com.onelastcut.core.model.PreviewSet) {
        assertTrue(set.asGarment.isEmpty())
        assertFalse(filesDir.resolve(set.onCloth.path).exists(), "no file stands in for the preview")
        val written = filesDir.resolve("previews").walk().filter { it.isFile }.toList()
        assertTrue(written.isEmpty(), "nothing written: $written")
    }

    private companion object {
        const val W = 200
        const val H = 120
        const val TOLERANCE = 14

        val bodyAt = Placement(PieceId("body"), Turn.DEG_0, false, PointUm(Um(20_000), Um(70_000)), 1)
        val sleeveTurnedMirrored =
            Placement(PieceId("sleeve"), Turn.DEG_90, true, PointUm(Um(150_000), Um(40_000)), 1)

        val cloth = ClothRecord(
            outline = UncertainPolygon(corners(W.toDouble(), H.toDouble()).vertices, List(4) { Mm(1.0) }),
            holes = emptyList(),
            borders = emptyList(),
            flaws = emptyList(),
            repeat = PrintRepeat.None,
            grainAxis = Axis.X,
            oneWay = false,
            tableToCloth = Rigid2D(0.0, VecMm(Mm(0.0), Mm(0.0))),
            captureMode = CaptureMode.MANUAL,
            corrections = 0,
            partial = false,
        )

        /** Red follows table x, green table y; blue is high everywhere so cloth is told apart from background. */
        fun clothColour(x: Double, y: Double) =
            Color.rgb((x / W * 230).toInt() + 10, (y / H * 230).toInt() + 10, 220)

        fun corners(w: Double, h: Double) = Polygon(
            listOf(PointMm(Mm(0.0), Mm(0.0)), PointMm(Mm(w), Mm(0.0)), PointMm(Mm(w), Mm(h)), PointMm(Mm(0.0), Mm(h))),
        )

        fun rect(id: String, name: String, w: Double, h: Double): Piece {
            val outline = corners(w, h)
            return Piece(
                PieceId(id), name, outline, outline, null, null, Axis.Y, Turn.entries.toSet(), emptySet(), null,
                emptyList(),
            )
        }

        fun channels(c: Int) = listOf(Color.red(c), Color.green(c), Color.blue(c))
        fun hex(c: Int) = "#%06X".format(c and 0xFFFFFF)
    }
}
