package com.onelastcut.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import com.onelastcut.core.model.CaptureId
import com.onelastcut.core.model.CaptureMeta
import com.onelastcut.core.model.DistortionCorrection
import com.onelastcut.core.model.FileRef
import com.onelastcut.core.model.GateState
import com.onelastcut.core.model.Homography
import com.onelastcut.core.model.IntrinsicsSource
import com.onelastcut.core.model.MeasurementAudit
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.Polygon
import com.onelastcut.core.model.RectifiedPlan
import com.onelastcut.core.model.Refused
import com.onelastcut.core.model.SpokenText
import com.onelastcut.vision.capture.CameraJpeg
import com.onelastcut.vision.capture.CameraOptics
import com.onelastcut.vision.capture.SURVEY_RESIDUAL_LIMIT_MM
import com.onelastcut.vision.capture.ShotFacts
import com.onelastcut.vision.capture.StillOptics
import com.onelastcut.vision.capture.TagPair
import com.onelastcut.vision.rectify.STILL_SURVEY_TOLERANCE_MM
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Drawn tables, not photographs. The marker detector is native, so what it finds is only provable on a phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AuditedScanTest {
    @get:Rule val directory = TemporaryFolder()

    private val table = ScanTable(
        List(6) { Mm(100.0) },
        TagPair.entries.filterNot { it.optional }.associateWith {
            val a = it.first.value
            val b = it.second.value
            Mm(hypot((a % 3 - b % 3) * 600.0, (a / 3 - b / 3) * 1040.0))
        },
    )
    private val gates = GateState(emptyList(), emptySet(), true)
    private val meta = CaptureMeta(
        CaptureId("c"), "0", 1600, 1200, DistortionCorrection.HIGH_QUALITY, IntrinsicsSource.FOCAL_LENGTH,
        null, null, null, null, null, gates,
    )
    private val shot = ShotRecord(meta, LensRecord(1500.0, 1500.0, 799.5, 599.5, IntrinsicsSource.FOCAL_LENGTH))

    // 1 px per mm, table origin at (200, 1100), y up.
    private val imageToTable = Homography(listOf(1.0, 0.0, -200.0, 0.0, -1.0, 1100.0, 0.0, 0.0, 1.0))
    private val hull = Polygon(
        listOf(60.0 to 60.0, 1140.0 to 60.0, 1140.0 to 980.0, 60.0 to 980.0).map { (x, y) -> PointMm(Mm(x), Mm(y)) },
    )
    private val audit = ScanAudit(
        MeasurementAudit(0.3, 6, emptyList(), 20.0), Mm(10.0),
        accuracyMeasured = false, lensChecked = false, rotationsFromStill = true,
    )

    private fun raster(cloth: List<Double>): TableRaster {
        val w = 2200
        val h = 1880
        val photo = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        photo.eraseColor(Color.rgb(40, 110, 70))
        val canvas = Canvas(photo)
        canvas.concat(Matrix().apply { setValues(floatArrayOf(2f, 0f, -100f, 0f, -2f, 1980f, 0f, 0f, 1f)) })
        val (x0, y0, x1, y1) = cloth.map { it.toFloat() }
        canvas.drawRect(x0, y0, x1, y1, Paint().apply { color = Color.rgb(180, 90, 120) })
        val pixels = IntArray(w * h).also { photo.getPixels(it, 0, w, 0, 0, w, h) }
        val rgba = ByteArray(w * h * 4)
        for (i in pixels.indices) {
            rgba[4 * i] = Color.red(pixels[i]).toByte()
            rgba[4 * i + 1] = Color.green(pixels[i]).toByte()
            rgba[4 * i + 2] = Color.blue(pixels[i]).toByte()
        }
        return TableRaster(w, h, PointMm(Mm(50.0), Mm(990.0)), 0.5, rgba)
    }

    private fun audited(cloth: List<Double>) = PhotoAudit { _, photo, _, survey ->
        val plan = RectifiedPlan(
            FileRef(rasterName(photo)), 0.5, imageToTable, survey.id, hull, audit.measurement, Mm(10.0), false, false,
        )
        AuditedPhoto.Yes(plan, raster(cloth), audit)
    }

    private fun jpeg(width: Int = 1600, height: Int = 1200, rotation: Int = 90): CameraJpeg {
        val photo = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        photo.eraseColor(Color.WHITE)
        val out = ByteArrayOutputStream()
        photo.compress(Bitmap.CompressFormat.JPEG, 95, out)
        return CameraJpeg::class.java.constructors.single()
            .newInstance(out.toByteArray(), width, height, rotation, 0L) as CameraJpeg
    }

    private fun ticket(files: TicketFiles, shot: ShotRecord?) =
        files.attach(LiveTicket("A", consentAt = 1), jpeg(), shot)

    @Test
    fun `an audited photo gives the size and says what stands behind it`() = runBlocking<Unit> {
        val files = TicketFiles(directory.root)
        val scan = files.measure(ticket(files, shot), table, audited(listOf(200.0, 245.0, 1000.0, 795.0)))
        assertTrue(assertNotNull(scan.grain) in 797..800, "$scan")
        assertTrue(assertNotNull(scan.width) in 547..550, "$scan")
        assertEquals(ScanBasis.AUDITED, scan.basis)
        assertEquals(audit, scan.audit)
        assertNull(scan.estimated)
        // Upper left on the table is image (400, 305), which a quarter turn takes to the upper right.
        val corner = scan.corners.first()
        assertTrue(abs(corner.x - (1 - 305 / 1200.0)) < 0.005 && abs(corner.y - 400 / 1600.0) < 0.005, "$corner")
        assertEquals(TapeInput(length = "${scan.grain}", width = "${scan.width}"), scan.applyTo(TapeInput()))
    }

    @Test
    fun `cloth too near the sheets is not sized`() = runBlocking<Unit> {
        val files = TicketFiles(directory.root)
        val scan = files.measure(ticket(files, shot), table, audited(listOf(80.0, 245.0, 1000.0, 795.0)))
        assertNull(scan.grain)
        assertTrue(scan.message in setOf(SCAN_BARE, SCAN_UNCLEAR), scan.message)
    }

    @Test
    fun `a refused audit is the answer and nothing is estimated instead`() = runBlocking<Unit> {
        val refusal = Refused(SpokenText("rectify.tag_moved"), SpokenText("rectify.replace_or_resurvey"))
        val files = TicketFiles(directory.root) { _, _ -> fail("Estimated after a refusal") }
        val scan = files.measure(ticket(files, shot), table) { _, _, _, _ -> AuditedPhoto.No(refusal) }
        assertEquals(refusal, scan.refusal)
        assertNull(scan.grain)
        assertTrue(scan.corners.isEmpty())
        assertEquals("", scan.applyTo(TapeInput("900", "700")).length)
    }

    @Test
    fun `running out of memory in the audit is reported`() = runBlocking<Unit> {
        val files = TicketFiles(directory.root)
        val scan = files.measure(ticket(files, shot), table) { _, _, _, _ -> throw OutOfMemoryError("test") }
        assertEquals(SCAN_LOW_MEMORY, scan.message)
    }

    /** Without a phone the native detector cannot load, so this follows the real path up to that refusal. */
    @Test
    fun `the real audit reads the saved photo and refuses without a detector`() = runBlocking<Unit> {
        val files = TicketFiles(directory.root)
        val scan = files.measure(ticket(files, shot), table)
        assertEquals("rectify.detector_unavailable", scan.refusal?.cause?.textKey)
        assertNull(scan.grain)
    }

    @Test
    fun `a photo without camera facts is an estimate and carries the reason`() = runBlocking<Unit> {
        val files = TicketFiles(directory.root)
        val never = PhotoAudit { _, _, _, _ -> fail("Audited without facts") }
        val lens = files.measure(ticket(files, ShotRecord(notAudited = EstimateReason.NO_LENS_DATA)), table, never)
        assertEquals(ScanBasis.ESTIMATE to EstimateReason.NO_LENS_DATA, lens.basis to lens.estimated)
        val old = files.measure(ticket(files, null), table, never)
        assertEquals(EstimateReason.NO_SHOT_DATA, old.estimated)
        val unscaled = files.measure(ticket(files, null), null, never)
        assertNull(unscaled.estimated)
    }

    @Test
    fun `only a full-frame photo with lens data is recorded for the audit`() {
        val camera = CameraOptics("0", 1600, 1200, 2.0, 5.0, null, emptySet())
        val facts = ShotFacts(DistortionCorrection.FAST, true, null, null, null, null, null)
        fun record(optics: StillOptics?): ShotRecord {
            val photo = jpeg()
            // Only the camera module may attach these.
            CameraJpeg::class.java.getDeclaredField("optics").apply { isAccessible = true }.set(photo, optics)
            return shotRecord(photo, gates, manual = true)
        }
        assertEquals(EstimateReason.NO_LENS_DATA, record(null).notAudited)
        val noFocal = camera.copy(focalLengthMm = null)
        assertEquals(EstimateReason.NO_LENS_DATA, record(StillOptics(noFocal, facts)).notAudited)
        assertEquals(EstimateReason.NO_SHOT_DATA, record(StillOptics(camera, null)).notAudited)
        assertEquals(EstimateReason.NO_SHOT_DATA, record(StillOptics(camera, facts.copy(fullFrame = false))).notAudited)
        val good = record(StillOptics(camera, facts))
        assertNull(good.notAudited)
        assertTrue(good.manual)
        assertEquals(2500.0, good.lens?.fx)
        assertEquals(DistortionCorrection.FAST, good.meta?.distortionCorrection)
    }

    @Test
    fun `the shot is saved with the order and an order from before it still opens`() {
        val files = TicketFiles(directory.root)
        val saved = ticket(files, shot)
        files.save(saved)
        assertEquals(shot, files.list { fail("Unreadable") }.single().photo?.shot)
        val old = """{"message":"Camera estimate","grain":800,"width":550}"""
        val scan = Json.decodeFromString<ClothScan>(old)
        assertEquals(ScanBasis.ESTIMATE, scan.basis)
        assertNull(scan.audit)
    }

    @Test
    fun `replacing a photo deletes its table view too`() {
        val files = TicketFiles(directory.root)
        val saved = ticket(files, shot)
        val view = File(File(directory.root, saved.id), rasterName(assertNotNull(saved.photo)))
        view.writeBytes(byteArrayOf(1))
        files.removePrevious(saved)
        assertFalse(view.exists())
    }

    @Test
    fun `the still audit accepts every residual the table setup accepts`() {
        assertEquals(SURVEY_RESIDUAL_LIMIT_MM, STILL_SURVEY_TOLERANCE_MM)
    }
}
