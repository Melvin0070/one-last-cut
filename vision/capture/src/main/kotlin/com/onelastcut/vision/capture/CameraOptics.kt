package com.onelastcut.vision.capture

import android.graphics.Rect
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.camera2.interop.cameraCharacteristics
import androidx.camera.camera2.interop.cameraId
import androidx.camera.core.CameraInfo
import com.onelastcut.core.model.CaptureId
import com.onelastcut.core.model.CaptureMeta
import com.onelastcut.core.model.DistortionCorrection
import com.onelastcut.core.model.GateState
import com.onelastcut.core.model.IntrinsicsSource
import kotlin.math.max

/** Focal lengths and centre in pixels of one output size, sensor axes, first pixel centre at (0, 0). */
data class LensIntrinsics(
    val fx: Double,
    val fy: Double,
    val cx: Double,
    val cy: Double,
    val source: IntrinsicsSource,
)

/**
 * What Camera2 says about the bound camera. A field the device leaves out stays null; nothing is filled in. Sizes are
 * those of the default sensor mode, which is what [calibration] and [focalLengthMm] refer to.
 */
data class CameraOptics(
    val cameraId: String,
    val arrayWidthPx: Int,
    val arrayHeightPx: Int,
    val pixelPitchUm: Double?,
    val focalLengthMm: Double?,
    /** fx, fy, cx, cy and skew, in pixels of the sensor array. */
    val calibration: List<Double>?,
    val correctionModes: Set<DistortionCorrection>,
) {
    /**
     * Intrinsics of a full-frame output of this size, which the camera crops from the middle of the array and scales.
     * Null when the device reports neither a calibration nor a focal length: the viewing angle is then unknown.
     */
    fun intrinsics(widthPx: Int, heightPx: Int): LensIntrinsics? {
        if (widthPx <= 0 || heightPx <= 0 || arrayWidthPx <= 0 || arrayHeightPx <= 0) return null
        // A sideways photo was turned before encoding, so sensor-axis numbers do not describe it.
        if ((widthPx > heightPx) != (arrayWidthPx > arrayHeightPx)) return null
        val scale = max(widthPx.toDouble() / arrayWidthPx, heightPx.toDouble() / arrayHeightPx)
        fun centred(output: Int, array: Int, at: Double) = (at + 0.5 - array / 2.0) * scale + output / 2.0 - 0.5
        val k = calibration?.takeIf { it.size >= 4 && it.all(Double::isFinite) && it[0] > 0 && it[1] > 0 }
        if (k != null && k[2] > 0 && k[3] > 0) {
            return LensIntrinsics(
                k[0] * scale, k[1] * scale,
                centred(widthPx, arrayWidthPx, k[2]), centred(heightPx, arrayHeightPx, k[3]),
                IntrinsicsSource.LENS_CALIBRATION,
            )
        }
        val focal = focalLengthMm?.takeIf { it.isFinite() && it > 0 } ?: return null
        val pitch = pixelPitchUm?.takeIf { it.isFinite() && it > 0 } ?: return null
        val f = focal * UM_PER_MM / pitch * scale
        return LensIntrinsics(f, f, (widthPx - 1) / 2.0, (heightPx - 1) / 2.0, IntrinsicsSource.FOCAL_LENGTH)
    }
}

/** What Camera2 reports for the still exposure itself. */
data class ShotFacts(
    val distortion: DistortionCorrection,
    /** The whole sensor array was read at zoom 1.0. A crop or zoom moves the optical centre. */
    val fullFrame: Boolean,
    val exposureNanos: Long?,
    val iso: Int?,
    val focusDistanceDioptres: Double?,
    val focalLengthMm: Double?,
    val opticalStabilisation: Boolean?,
)

/** [shot] is null when the camera delivered the JPEG but never reported the exposure. */
data class StillOptics(val camera: CameraOptics, val shot: ShotFacts?)

/** Capture metadata with only what the camera reported. Without [CameraJpeg.optics] every such field reads unknown. */
fun CameraJpeg.meta(captureId: CaptureId, gates: GateState): CaptureMeta {
    val shot = optics?.shot
    return CaptureMeta(
        captureId = captureId,
        cameraId = optics?.camera?.cameraId ?: CameraCaptureController.UNREPORTED_CAMERA_ID,
        widthPx = widthPx,
        heightPx = heightPx,
        distortionCorrection = shot?.distortion ?: DistortionCorrection.UNAVAILABLE,
        intrinsicsSource = optics?.camera?.intrinsics(widthPx, heightPx)?.source ?: IntrinsicsSource.ASSUMED,
        exposureNanos = shot?.exposureNanos,
        iso = shot?.iso,
        focusDistanceDioptres = shot?.focusDistanceDioptres,
        focalLengthMm = shot?.focalLengthMm,
        opticalStabilisation = shot?.opticalStabilisation,
        gatesAtShutter = gates,
    )
}

private const val UM_PER_MM = 1000.0

internal fun distortionCorrection(mode: Int?): DistortionCorrection = when (mode) {
    CameraMetadata.DISTORTION_CORRECTION_MODE_OFF -> DistortionCorrection.OFF
    CameraMetadata.DISTORTION_CORRECTION_MODE_FAST -> DistortionCorrection.FAST
    CameraMetadata.DISTORTION_CORRECTION_MODE_HIGH_QUALITY -> DistortionCorrection.HIGH_QUALITY
    else -> DistortionCorrection.UNAVAILABLE
}

@OptIn(ExperimentalCamera2Interop::class)
internal fun readOptics(info: CameraInfo): CameraOptics? {
    val camera = info.cameraCharacteristics
    val array = camera.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return null
    val pixels = camera.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
    val physical = camera.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
    return CameraOptics(
        cameraId = info.cameraId,
        arrayWidthPx = array.width(),
        arrayHeightPx = array.height(),
        pixelPitchUm = if (pixels == null || physical == null || pixels.width == 0) {
            null
        } else {
            physical.width * UM_PER_MM / pixels.width
        },
        // With several focal lengths the one in use is not known before a photo is taken.
        focalLengthMm = camera.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
            ?.singleOrNull()?.toDouble(),
        calibration = camera.get(CameraCharacteristics.LENS_INTRINSIC_CALIBRATION)
            ?.map(Float::toDouble),
        correctionModes = camera
            .get(CameraCharacteristics.DISTORTION_CORRECTION_AVAILABLE_MODES)
            ?.map(::distortionCorrection)?.toSet().orEmpty(),
    )
}

/**
 * Some cameras report the last pixel of the crop instead of the one after it, so a full frame can read one pixel short.
 * That moves the optical centre by half a pixel at most.
 */
internal fun CameraOptics.wholeArray(cropWidthPx: Int, cropHeightPx: Int) =
    arrayWidthPx - cropWidthPx in 0..1 && arrayHeightPx - cropHeightPx in 0..1

private fun shotFacts(result: CaptureResult, optics: CameraOptics): ShotFacts {
    val crop: Rect? = result.get(CaptureResult.SCALER_CROP_REGION)
    val zoom = result.get(CaptureResult.CONTROL_ZOOM_RATIO)
    return ShotFacts(
        distortion = distortionCorrection(result.get(CaptureResult.DISTORTION_CORRECTION_MODE)),
        fullFrame = zoom == 1f && crop != null && optics.wholeArray(crop.width(), crop.height()),
        exposureNanos = result.get(CaptureResult.SENSOR_EXPOSURE_TIME),
        iso = result.get(CaptureResult.SENSOR_SENSITIVITY),
        focusDistanceDioptres = result.get(CaptureResult.LENS_FOCUS_DISTANCE)?.toDouble(),
        focalLengthMm = result.get(CaptureResult.LENS_FOCAL_LENGTH)?.toDouble(),
        opticalStabilisation = result.get(CaptureResult.LENS_OPTICAL_STABILIZATION_MODE)
            ?.let { it == CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON },
    )
}

/**
 * Pairs the still's JPEG with its own capture result. The two arrive on different threads in either order, and CameraX
 * does not promise that the JPEG proxy keeps the sensor timestamp, so the still request is recognised by its intent.
 */
internal class ShotFactsCollector(private val optics: CameraOptics) : CameraCaptureSession.CaptureCallback() {
    private val main = Handler(Looper.getMainLooper())
    private var facts: ShotFacts? = null
    private var waiting: ((ShotFacts?) -> Unit)? = null

    override fun onCaptureCompleted(
        session: CameraCaptureSession,
        request: CaptureRequest,
        result: TotalCaptureResult,
    ) {
        if (request.get(CaptureRequest.CONTROL_CAPTURE_INTENT) != CameraMetadata.CONTROL_CAPTURE_INTENT_STILL_CAPTURE) {
            return
        }
        val read = shotFacts(result, optics)
        main.post { arrived(read) }
    }

    fun arrived(read: ShotFacts) {
        facts = read
        deliver(read)
    }

    /** Main thread. Calls back at once when the facts are here, otherwise after at most [WAIT_MS] with null. */
    fun await(callback: (ShotFacts?) -> Unit) {
        val ready = facts
        if (ready != null) {
            callback(ready)
        } else {
            waiting = callback
            main.postDelayed({ deliver(null) }, WAIT_MS)
        }
    }

    private fun deliver(read: ShotFacts?) {
        val callback = waiting ?: return
        waiting = null
        callback(read)
    }

    private companion object {
        const val WAIT_MS = 500L
    }
}
