package com.onelastcut.vision.rectify

import com.onelastcut.core.model.CaptureId
import com.onelastcut.core.model.CaptureMeta
import com.onelastcut.core.model.DistortionCorrection
import com.onelastcut.core.model.FileRef
import com.onelastcut.core.model.GateState
import com.onelastcut.core.model.IntrinsicsSource
import com.onelastcut.core.model.MeasuredProfile
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PartialDeclaration
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.Posture
import com.onelastcut.core.model.ProfileKey
import com.onelastcut.core.model.RectifiedPlan
import com.onelastcut.core.model.RectifyResult
import com.onelastcut.core.model.Refused
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.SpokenArg
import com.onelastcut.core.model.Still
import com.onelastcut.core.model.SurveyId
import com.onelastcut.core.model.TableSide
import com.onelastcut.core.model.TableSurvey
import com.onelastcut.core.model.TagId
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.time.LocalDate
import javax.imageio.ImageIO
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * T-406 through the `Rectifier` contract. A synthetic pinhole camera, tilted 10°, photographs the six-tag table;
 * the JPEG is real and goes through admission, decode and warp. Detection is replaced by the projected corners plus
 * ±0.2 px of seeded jitter, because the on-device detector needs Android OpenCV (StillTagInstrumentation covers it).
 * Synthetic, not field evidence.
 */
class AuditedStillRectifierTest {
    private val filesDir: File = Files.createTempDirectory("rectifier").toFile()

    @AfterTest
    fun cleanUp() {
        filesDir.deleteRecursively()
    }

    @Test
    fun `good scene yields a plan whose transform recovers known table points within half a millimetre`() {
        val scene = Scene()
        var stored: StillRectification.Audited? = null
        val plan = assertIs<RectifiedPlan>(
            scene.rectifier(rasters = { audited -> FileRef("rasters/plan.jpg").also { stored = audited } })
                .rectify(scene.still, scene.survey),
        )
        val audited = assertNotNull(stored)
        assertEquals(FileRef("rasters/plan.jpg"), plan.imageRef)
        assertEquals(0.5, plan.mmPerPx)
        assertEquals(SURVEY, plan.surveyId)
        assertEquals(audited.tagHull, plan.tagHull)
        assertEquals(6, plan.audit.tagsUsed)
        assertTrue(plan.audit.perTag.all { it.found && it.edgeErrorPercent.size == 4 })
        assertTrue(plan.audit.maxIncidenceDeg in 20.0..40.0, "${plan.audit.maxIncidenceDeg}")
        assertFalse(plan.partial)
        // No profile for this phone: the unmeasured guard and label (decision 0007).
        assertEquals(Mm(10.0), plan.baseGuard)
        assertFalse(plan.accuracyMeasured)

        val h = plan.imageToTable.rowMajor
        for ((x, y) in listOf(300.0 to 180.0, 800.0 to 500.0, 1040.0 to 700.0, 120.0 to 650.0, 550.0 to 390.0)) {
            val (u, v) = scene.camera.project(x, y, 0.0)
            val w = h[6] * u + h[7] * v + h[8]
            val error = hypot((h[0] * u + h[1] * v + h[2]) / w - x, (h[3] * u + h[4] * v + h[5]) / w - y)
            assertTrue(error <= 0.5, "($x, $y) recovered $error mm away")
        }
        val frame = audited.frame
        val rgba = audited.copyRgba()
        fun red(x: Double, y: Double): Int {
            val p = frame.toRaster(MetricRasterWorldPoint(Mm(x), Mm(y)))
            return rgba[(p.v.toInt() * frame.width + p.u.toInt()) * 4].toInt() and 255
        }
        assertTrue(red(MARK_X, MARK_Y) < 64, "painted mark is not at its table position")
        assertTrue(red(MARK_X, MARK_Y + 12) > 192, "far side of the raster is not up")
    }

    @Test
    fun `measured profile for this phone camera and posture sets the guard`() {
        val scene = Scene()
        val profiled = scene.survey.copy(
            profiles = mapOf(
                ProfileKey(DEVICE, CAMERA, Posture.NEAR_NADIR) to profile(worst = 2.1, guard = 5.0),
                ProfileKey(DEVICE, CAMERA, Posture.TILTED) to profile(worst = 4.0, guard = 10.0),
                ProfileKey("OtherPhone", CAMERA, Posture.NEAR_NADIR) to profile(worst = 1.0, guard = 5.0),
            ),
        )
        val plan = assertIs<RectifiedPlan>(scene.rectifier().rectify(scene.still, profiled))
        assertEquals(Mm(5.0), plan.baseGuard)
        assertTrue(plan.accuracyMeasured)
    }

    @Test
    fun `profile over the 5 mm error limit or breaking the guard rule is refused, not used`() {
        val scene = Scene()
        fun with(p: MeasuredProfile) = scene.survey.copy(profiles = mapOf(ProfileKey(DEVICE, CAMERA, POSTURE) to p))
        assertRefused("rectify.not_offered", scene.rectifier().rectify(scene.still, with(profile(5.5, 15.0))))
        for (damaged in listOf(profile(2.1, 4.0), profile(3.0, 5.0), profile(Double.NaN, 10.0))) {
            assertRefused("rectify.profile_invalid", scene.rectifier().rectify(scene.still, with(damaged)))
        }
    }

    @Test
    fun `a lifted tag is refused naming it`() {
        val scene = Scene(liftedTag = TagId(5))
        val result = scene.rectifier().rectify(scene.still, scene.survey)
        assertRefused("rectify.tag_inconsistent", result, tag = 5)
    }

    @Test
    fun `missing tags are refused`() {
        val scene = Scene()
        val fiveTags = scene.rectifier(
            detect = { w, h, _ -> StillTagDetection.Detected(w, h, scene.detected.dropLast(1)) },
        )
        assertRefused("rectify.markers_missing", fiveTags.rectify(scene.still, scene.survey), tag = 5)
        val incomplete = scene.rectifier(detect = { _, _, _ ->
            StillTagDetection.Refused(StillTagRefusal.INCOMPLETE_OR_DUPLICATE_SET)
        })
        assertRefused("rectify.markers_missing", incomplete.rectify(scene.still, scene.survey))
        val native = scene.rectifier(
            detect = { _, _, _ -> StillTagDetection.Refused(StillTagRefusal.NATIVE_UNAVAILABLE) },
        )
        assertRefused("rectify.detector_unavailable", native.rectify(scene.still, scene.survey))
    }

    @Test
    fun `a survey that does not match the table is refused`() {
        val scene = Scene()
        val positions = scene.survey.tagPositions
        val moved = positions + (TagId(2) to positions.getValue(TagId(2)).let { PointMm(Mm(it.x.value + 4), it.y) })
        val movedSurvey = scene.survey.copy(tagPositions = moved)
        assertRefused("rectify.tag_inconsistent", scene.rectifier().rectify(scene.still, movedSurvey), tag = 2)
        val incomplete = scene.survey.copy(tagPositions = positions - TagId(3))
        assertRefused("rectify.survey_unusable", scene.rectifier().rectify(scene.still, incomplete))
        val loose = scene.survey.copy(residualMm = 1.5)
        assertRefused("rectify.survey_unusable", scene.rectifier().rectify(scene.still, loose))
        val unknownRow = scene.rectifier(rotations = { null })
        assertRefused("rectify.survey_unusable", unknownRow.rectify(scene.still, scene.survey))
    }

    @Test
    fun `corrupt, changed or missing originals are refused`() {
        val scene = Scene()
        val truncated = scene.jpeg.copyOf(scene.jpeg.size - 100)
        File(filesDir, "stills/truncated.jpg").writeBytes(truncated)
        val truncatedStill = scene.still.copy(imageRef = FileRef("stills/truncated.jpg"))
        val honestHash = scene.rectifier(evidence = { scene.evidence(it.imageRef, sha256(truncated)) })
        assertRefused("rectify.photo_unreadable", honestHash.rectify(truncatedStill, scene.survey))

        val flipped = scene.jpeg.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
        File(filesDir, STILL_PATH).writeBytes(flipped)
        assertRefused("rectify.photo_changed", scene.rectifier().rectify(scene.still, scene.survey))

        val undecodable = scene.rectifier(decode = { _, _ -> null })
        File(filesDir, STILL_PATH).writeBytes(scene.jpeg)
        assertRefused("rectify.photo_unreadable", undecodable.rectify(scene.still, scene.survey))

        for (path in listOf("stills/absent.jpg", "../outside.jpg", "")) {
            val elsewhere = scene.still.copy(imageRef = FileRef(path))
            val sameRef = scene.rectifier(evidence = { scene.evidence(it.imageRef, sha256(scene.jpeg)) })
            assertRefused("rectify.photo_unreadable", sameRef.rectify(elsewhere, scene.survey))
        }
    }

    @Test
    fun `optics the saver could not vouch for are refused, not assumed`() {
        val scene = Scene()
        val noEvidence = scene.rectifier(evidence = { null })
        assertRefused("rectify.optics_unverified", noEvidence.rectify(scene.still, scene.survey))
        val unverified = scene.rectifier(evidence = { scene.evidence().copy(lensPath = StillLensPath.UNVERIFIED) })
        assertRefused("rectify.optics_unverified", unverified.rectify(scene.still, scene.survey))
        val assumed = scene.rectifier(
            evidence = {
                scene.evidence().copy(intrinsics = scene.camera.intrinsics.copy(source = IntrinsicsSource.ASSUMED))
            },
        )
        assertRefused("rectify.optics_unverified", assumed.rectify(scene.still, scene.survey))
        val otherStill = scene.rectifier(evidence = { scene.evidence().copy(captureId = CaptureId("other")) })
        assertRefused("rectify.photo_changed", otherStill.rectify(scene.still, scene.survey))
    }

    @Test
    fun `an unchecked lens is measured only under that name`() {
        val scene = Scene()
        var stored: StillRectification.Audited? = null
        val unchecked = scene.rectifier(
            evidence = { scene.evidence().copy(lensPath = StillLensPath.UNCHECKED) },
            rasters = { audited -> FileRef("rasters/plan.jpg").also { stored = audited } },
        )
        val plan = assertIs<RectifiedPlan>(unchecked.rectify(scene.still, scene.survey))
        assertFalse(plan.accuracyMeasured)
        assertEquals(StillLensPath.UNCHECKED, assertNotNull(stored).lensPath)
        assertEquals(RotationBasis.SURVEY, assertNotNull(stored).rotationBasis)
    }

    @Test
    fun `a table without anchor photos reads the marker turns from the still and says so`() {
        val scene = Scene()
        var stored: StillRectification.Audited? = null
        val reading = scene.rectifier(
            rotations = { null },
            rasters = { audited -> FileRef("rasters/plan.jpg").also { stored = audited } },
            missingRotations = MissingRotations.READ_FROM_STILL,
        )
        val plan = assertIs<RectifiedPlan>(reading.rectify(scene.still, scene.survey))
        assertEquals(RotationBasis.THIS_STILL, assertNotNull(stored).rotationBasis)
        val h = plan.imageToTable.rowMajor
        for ((x, y) in listOf(300.0 to 180.0, 1040.0 to 700.0, 120.0 to 650.0)) {
            val (u, v) = scene.camera.project(x, y, 0.0)
            val w = h[6] * u + h[7] * v + h[8]
            val error = hypot((h[0] * u + h[1] * v + h[2]) / w - x, (h[3] * u + h[4] * v + h[5]) / w - y)
            assertTrue(error <= 0.5, "($x, $y) recovered $error mm away")
        }
        val positions = scene.survey.tagPositions
        val moved = positions + (TagId(2) to positions.getValue(TagId(2)).let { PointMm(Mm(it.x.value + 6), it.y) })
        assertIs<Refused>(reading.rectify(scene.still, scene.survey.copy(tagPositions = moved)))
        val lifted = Scene(liftedTag = TagId(5))
        val liftedReader = lifted.rectifier(
            rotations = { null }, missingRotations = MissingRotations.READ_FROM_STILL,
        )
        assertIs<Refused>(liftedReader.rectify(lifted.still, lifted.survey))
    }

    @Test
    fun `steep incidence, partial stills and an unsaved raster are refused`() {
        val scene = Scene()
        // Short focal length makes the same corners imply a camera much closer and at a steeper view.
        val short = scene.rectifier(
            evidence = { scene.evidence().copy(intrinsics = scene.camera.intrinsics.copy(fx = 400.0, fy = 400.0)) },
        )
        val steep = assertIs<Refused>(short.rectify(scene.still, scene.survey))
        assertEquals("rectify.angle_too_steep", steep.cause.textKey)
        val angle = assertIs<SpokenArg.Decimal>(steep.cause.args["angle"]).value
        assertTrue(angle > 40, "$angle")

        val partial = scene.still.copy(partial = PartialDeclaration(setOf(TableSide.LEFT)))
        assertRefused("rectify.partial_unsupported", scene.rectifier().rectify(partial, scene.survey))
        val unsaved = scene.rectifier(rasters = { null })
        assertRefused("rectify.raster_not_saved", unsaved.rectify(scene.still, scene.survey))
    }

    @Test
    fun `every refusal key resolves to a string`() {
        for (refusal in RectifyRefusal.entries) {
            assertNotNull(rectifyTextResource(refusal.cause), refusal.cause)
            assertNotNull(rectifyTextResource(refusal.action), refusal.action)
        }
        assertEquals(null, rectifyTextResource("capture.gate_timeout"))
    }

    @Test
    fun `machine refusals map to the documented causes`() {
        val busy = StillRectification.Busy.toRefused()
        assertEquals("rectify.busy", busy.cause.textKey)
        val scale = StillRectification.CornersRefused(
            CornerRefusal.PrintScale((0..5).associate { TagId(it) to 0.941 }),
        ).toRefused()
        assertEquals("rectify.print_scale", scale.cause.textKey)
        assertEquals(94.1, assertIs<SpokenArg.Decimal>(scale.cause.args["percent"]).value, 1e-9)
        val raster = StillRectification.RasterRefused(MetricRasterRefusal.OUTSIDE_SOURCE).toRefused()
        assertEquals("rectify.raster_failed", raster.cause.textKey)
        val moved = StillRectification.CornersRefused(CornerRefusal.TagPosition(TagId(3), Mm(1.4))).toRefused()
        assertEquals("rectify.tag_moved", moved.cause.textKey)
        assertEquals(SpokenArg.Count(3), moved.action.args["tag"])
        val curled = StillRectification.CornersRefused(CornerRefusal.TagSize(TagId(1), 2, Mm(0.8))).toRefused()
        assertEquals("rectify.tag_not_flat", curled.cause.textKey)
        val reprojection = StillRectification.CornersRefused(CornerRefusal.Reprojection(0.9)).toRefused()
        assertEquals("rectify.photo_inconsistent", reprojection.cause.textKey)
    }

    private fun assertRefused(cause: String, result: RectifyResult, tag: Int? = null) {
        val refused = assertIs<Refused>(result, "expected $cause, got $result")
        assertEquals(cause, refused.cause.textKey, "$refused")
        assertEquals(tag?.let { SpokenArg.Count(it) }, refused.cause.args["tag"], "$refused")
    }

    private fun profile(worst: Double, guard: Double) =
        MeasuredProfile(worst, worst / 2, Mm(guard), LocalDate.of(2026, 12, 1))

    private inner class Scene(liftedTag: TagId? = null) {
        val camera = Camera()
        val survey = TableSurvey(
            SURVEY, (0..5).associate { TagId(it) to PointMm(Mm(it % 3 * 550.0), Mm(it / 3 * 780.0)) }, 0.4, emptyMap(),
        )
        val rotations = (0..5).associate { TagId(it) to if (it == 4) -PI / 2 else 0.0 }
        val detected: List<DetectedTagCorners> = run {
            val jitter = Random(406)
            assertNotNull(surveyedCorners(survey, rotations)).map { tag ->
                val height = if (tag.id == liftedTag) LIFT_MM else 0.0
                DetectedTagCorners(
                    tag.id,
                    tag.corners.map { corner ->
                        val (u, v) = camera.project(corner.x.value, corner.y.value, height)
                        StillPixel(u + jitter.nextDouble(-0.2, 0.2), v + jitter.nextDouble(-0.2, 0.2))
                    },
                )
            }
        }
        val jpeg = camera.render()
        val still = Still(
            FileRef(STILL_PATH), 90,
            CaptureMeta(
                CaptureId("synthetic-exposure"), CAMERA, WIDTH, HEIGHT, DistortionCorrection.OFF,
                IntrinsicsSource.LENS_CALIBRATION, null, null, null, null, null,
                GateState(emptyList(), emptySet(), false),
            ),
            null, false,
        )

        init {
            File(filesDir, STILL_PATH).apply { parentFile.mkdirs() }.writeBytes(jpeg)
        }

        fun evidence(ref: FileRef = still.imageRef, hash: Sha256 = sha256(jpeg)) = SensorStillEvidence(
            still.meta.captureId, ref, hash, camera.intrinsics, StillLensPath.NO_CORRECTION_REQUIRED,
            DistortionCorrection.OFF,
        )

        fun rectifier(
            evidence: SensorEvidenceSource = SensorEvidenceSource { this@Scene.evidence() },
            rotations: SurveyRotationsSource = SurveyRotationsSource { if (it == SURVEY) this.rotations else null },
            rasters: MetricRasterSink = MetricRasterSink { FileRef("rasters/r.jpg") },
            decode: (AdmittedOriginalJpeg, () -> Boolean) -> SensorPixels? = ::imageIoDecode,
            detect: suspend (Int, Int, ByteArray) -> StillTagDetection = { w, h, _ ->
                StillTagDetection.Detected(w, h, detected)
            },
            missingRotations: MissingRotations = MissingRotations.REFUSE,
        ) = AuditedStillRectifier(
            filesDir, DEVICE, POSTURE, evidence, rotations, rasters, missingRotations,
        ) { s, j, e, t, r ->
            rectifyOriginalStill(s, j, e, t, r, decode, detect)
        }
    }

    /** Pinhole at 1600 px focal length, 1200 mm above the table, pitched 10° to look back at the table centre. */
    private class Camera {
        val intrinsics = SensorIntrinsics(1600.0, 1600.0, 999.5, 799.5, IntrinsicsSource.LENS_CALIBRATION)
        private val c = cos(Math.toRadians(10.0))
        private val s = sin(Math.toRadians(10.0))
        private val centre = doubleArrayOf(520.0, 390.0 + 1200 * s / c, 1200.0)

        fun project(x: Double, y: Double, z: Double): Pair<Double, Double> {
            val dx = x - centre[0]
            val dy = y - centre[1]
            val dz = z - centre[2]
            val yc = -c * dy + s * dz
            val zc = -s * dy - c * dz
            return intrinsics.cx + intrinsics.fx * dx / zc to intrinsics.cy + intrinsics.fy * yc / zc
        }

        /** Grey tabletop with one 8 mm dark square, rendered by casting each pixel's ray onto the table. */
        fun render(): ByteArray {
            val image = BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB)
            for (v in 0 until HEIGHT) {
                for (u in 0 until WIDTH) {
                    val a = (u - intrinsics.cx) / intrinsics.fx
                    val b = (v - intrinsics.cy) / intrinsics.fy
                    // Camera axes in the table frame: x = (1,0,0), y = (0,-c,s), z = (0,-s,-c).
                    val dirY = -c * b - s
                    val dirZ = s * b - c
                    val t = -centre[2] / dirZ
                    val x = centre[0] + t * a
                    val y = centre[1] + t * dirY
                    val dark = abs(x - MARK_X) <= 4 && abs(y - MARK_Y) <= 4
                    image.setRGB(u, v, if (dark) 0x101010 else 0xe0e0e0)
                }
            }
            return ByteArrayOutputStream().use {
                check(ImageIO.write(image, "jpg", it))
                it.toByteArray()
            }
        }
    }

    private companion object {
        const val WIDTH = 2000
        const val HEIGHT = 1600
        const val STILL_PATH = "stills/original.jpg"
        const val DEVICE = "TestPhone"
        const val CAMERA = "0"
        const val MARK_X = 800.0
        const val MARK_Y = 500.0
        const val LIFT_MM = 20.0
        val POSTURE = Posture.NEAR_NADIR
        val SURVEY = SurveyId("synthetic-table")

        fun sha256(bytes: ByteArray) = Sha256(MessageDigest.getInstance("SHA-256").digest(bytes).toHexString())

        /** Stands in for BitmapFactory: decodes encoded axes with no EXIF rotation, as the production decoder does. */
        fun imageIoDecode(jpeg: AdmittedOriginalJpeg, isCancelled: () -> Boolean): SensorPixels? {
            val image = try {
                ImageIO.read(ByteArrayInputStream(jpeg.copyJpeg()))
            } catch (_: IOException) {
                null
            } ?: return null
            val width = jpeg.encodedWidthPx
            val height = jpeg.encodedHeightPx
            if (image.width != width || image.height != height || isCancelled()) return null
            val luma = ByteArray(width * height)
            val rgba = ByteArray(width * height * 4)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val p = image.getRGB(x, y)
                    val r = (p shr 16) and 255
                    val g = (p shr 8) and 255
                    val b = p and 255
                    val i = y * width + x
                    luma[i] = ((77 * r + 150 * g + 29 * b + 128) ushr 8).toByte()
                    rgba[i * 4] = r.toByte()
                    rgba[i * 4 + 1] = g.toByte()
                    rgba[i * 4 + 2] = b.toByte()
                    rgba[i * 4 + 3] = -1
                }
            }
            return SensorPixels(luma, rgba)
        }
    }
}
