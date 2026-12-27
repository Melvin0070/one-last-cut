package com.onelastcut.vision.capture

import android.hardware.camera2.CameraMetadata
import android.util.Size
import com.onelastcut.core.model.CaptureId
import com.onelastcut.core.model.DistortionCorrection
import com.onelastcut.core.model.GateState
import com.onelastcut.core.model.IntrinsicsSource
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** Made-up camera descriptions, not any phone's. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class CameraOpticsTest {
    private val optics = CameraOptics("0", 4000, 3000, 1.5, 6.0, null, emptySet())
    private val shot = ShotFacts(DistortionCorrection.HIGH_QUALITY, true, 10_000_000, 200, 1.0, 6.0, true)

    @Test
    fun `focal length and pixel pitch give intrinsics scaled to the output`() {
        val full = assertNotNull(optics.intrinsics(4000, 3000))
        assertEquals(4000.0, full.fx, 1e-9)
        assertEquals(1999.5, full.cx, 1e-9)
        assertEquals(IntrinsicsSource.FOCAL_LENGTH, full.source)
        assertEquals(1280.0, assertNotNull(optics.intrinsics(1280, 960)).fx, 1e-9)
    }

    @Test
    fun `a full frame may read one pixel short but a crop is not a full frame`() {
        assertTrue(optics.wholeArray(4000, 3000))
        assertTrue(optics.wholeArray(3999, 2999))
        assertFalse(optics.wholeArray(3998, 3000))
        assertFalse(optics.wholeArray(4000, 2250))
        assertFalse(optics.wholeArray(4001, 3000))
    }

    @Test
    fun `a reported calibration wins and follows the centred crop`() {
        val calibrated = optics.copy(calibration = listOf(3900.0, 3910.0, 2010.0, 1490.0, 0.0))
        val full = assertNotNull(calibrated.intrinsics(4000, 3000))
        assertEquals(LensIntrinsics(3900.0, 3910.0, 2010.0, 1490.0, IntrinsicsSource.LENS_CALIBRATION), full)
        // 16:9 from a 4:3 sensor loses 375 rows at the top and bottom.
        val wide = assertNotNull(calibrated.intrinsics(4000, 2250))
        assertEquals(2010.0, wide.cx, 1e-9)
        assertEquals(1490.0 - 375, wide.cy, 1e-9)
    }

    @Test
    fun `an empty calibration is not trusted and missing optics stay unknown`() {
        val zeros = optics.copy(calibration = List(5) { 0.0 })
        assertEquals(IntrinsicsSource.FOCAL_LENGTH, assertNotNull(zeros.intrinsics(4000, 3000)).source)
        assertNull(optics.copy(focalLengthMm = null).intrinsics(4000, 3000))
        assertNull(optics.copy(pixelPitchUm = null).intrinsics(4000, 3000))
        assertNull(optics.intrinsics(0, 3000))
        assertNull(optics.intrinsics(3000, 4000), "Turned before encoding")
    }

    @Test
    fun `metadata carries what was reported and unknown for the rest`() {
        val gates = GateState(emptyList(), emptySet(), false)
        val jpeg = CameraJpeg(byteArrayOf(1), 4000, 3000, 90, 0)
        val bare = jpeg.meta(CaptureId("a"), gates)
        assertEquals("unreported", bare.cameraId)
        assertEquals(IntrinsicsSource.ASSUMED, bare.intrinsicsSource)
        assertEquals(DistortionCorrection.UNAVAILABLE, bare.distortionCorrection)
        jpeg.optics = StillOptics(optics, shot)
        val full = jpeg.meta(CaptureId("a"), gates)
        assertEquals("0", full.cameraId)
        assertEquals(IntrinsicsSource.FOCAL_LENGTH, full.intrinsicsSource)
        assertEquals(DistortionCorrection.HIGH_QUALITY, full.distortionCorrection)
        assertEquals(200, full.iso)
    }

    @Test
    fun `distortion modes map by name and an unreported one is unavailable`() {
        assertEquals(DistortionCorrection.OFF, distortionCorrection(CameraMetadata.DISTORTION_CORRECTION_MODE_OFF))
        assertEquals(DistortionCorrection.UNAVAILABLE, distortionCorrection(null))
    }

    @Test
    fun `the still waits for its own exposure facts and gives up once`() {
        val early = ShotFactsCollector(optics)
        early.arrived(shot)
        val got = mutableListOf<ShotFacts?>()
        early.await { got += it }
        assertEquals(listOf<ShotFacts?>(shot), got)

        val late = ShotFactsCollector(optics)
        val second = mutableListOf<ShotFacts?>()
        late.await { second += it }
        assertTrue(second.isEmpty())
        late.arrived(shot)
        ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS)
        assertEquals(listOf<ShotFacts?>(shot), second)

        val never = mutableListOf<ShotFacts?>()
        ShotFactsCollector(optics).await { never += it }
        ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS)
        assertEquals(listOf<ShotFacts?>(null), never)
    }

    @Test
    fun `stills larger than the audit accepts are avoided only when there is a choice`() {
        val big = Size(8160, 6120)
        val usual = Size(4080, 3060)
        assertEquals(listOf(usual), measurableSizes(listOf(big, usual)))
        assertEquals(listOf(big), measurableSizes(listOf(big)))
    }
}
