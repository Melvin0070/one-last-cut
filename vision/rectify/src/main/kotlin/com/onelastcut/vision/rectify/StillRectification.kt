package com.onelastcut.vision.rectify

import com.onelastcut.core.model.CaptureId
import com.onelastcut.core.model.DistortionCorrection
import com.onelastcut.core.model.FileRef
import com.onelastcut.core.model.Homography
import com.onelastcut.core.model.IntrinsicsSource
import com.onelastcut.core.model.MeasurementAudit
import com.onelastcut.core.model.Polygon
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.Still
import com.onelastcut.core.model.SurveyId
import com.onelastcut.core.model.TableSurvey
import com.onelastcut.core.model.TagAudit
import com.onelastcut.core.model.TagId
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** Zero-skew pinhole intrinsics in the encoded sensor frame, with the first pixel centre at (0,0). */
data class SensorIntrinsics(
    val fx: Double,
    val fy: Double,
    val cx: Double,
    val cy: Double,
    val source: IntrinsicsSource,
)

/**
 * [UNCHECKED] means the capture facts are known but nobody has run the straight-edge test on this camera. The still is
 * measured, and whoever shows the result must say so (decision 0028). [UNVERIFIED] means the facts are missing.
 */
enum class StillLensPath { NO_CORRECTION_REQUIRED, UNCHECKED, REQUIRES_APP_UNDISTORTION, UNVERIFIED }

/** Where the markers' turns came from: the survey's anchor photos, or this same still. */
enum class RotationBasis { SURVEY, THIS_STILL }

/**
 * Supplied only by a trusted capture adapter after establishing that the original encoded pixels are full-frame,
 * unmirrored and in sensor axes. Neither EXIF nor a matching extent proves this. Digest must be recorded by the
 * original saver. Lens clearance must apply to this camera, zoom, output extent and HAL distortion mode.
 */
data class SensorStillEvidence(
    val captureId: CaptureId,
    val originalRef: FileRef,
    val originalSha256: Sha256,
    val intrinsics: SensorIntrinsics,
    val lensPath: StillLensPath,
    val distortionCorrection: DistortionCorrection,
)

sealed interface StillRectification {
    /** Owns the in-memory RGBA raster. Only [tagHull] is eligible for measurement, not the padded rectangle. */
    class Audited internal constructor(
        val captureId: CaptureId,
        val originalSha256: Sha256,
        val surveyId: SurveyId,
        val imageToTable: Homography,
        val tagHull: Polygon,
        val frame: MetricRasterFrame,
        val audit: MeasurementAudit,
        val printScaleByTag: Map<TagId, Double>,
        val refinement: FitRefinement,
        val intrinsicsSource: IntrinsicsSource,
        val distortionCorrection: DistortionCorrection,
        val lensPath: StillLensPath,
        val rotationBasis: RotationBasis,
        private val rgba: ByteArray,
    ) : StillRectification {
        fun copyRgba(): ByteArray = rgba.copyOf()
    }

    sealed interface Refused : StillRectification
    data object Busy : Refused
    data object StillIdentityMismatch : Refused
    data object PartialUnsupported : Refused
    data object LensNotCleared : Refused
    data object InvalidIntrinsics : Refused
    data object InvalidSurvey : Refused
    data object DecodeFailed : Refused
    data object UnreliablePose : Refused
    data class SteepIncidence(val maxDeg: Double) : Refused
    data class AdmissionRefused(val reason: OriginalStillRefusal) : Refused
    data class DetectionRefused(val reason: StillTagRefusal) : Refused
    data class CornersRefused(val reason: CornerRefusal) : Refused
    data class RasterRefused(val reason: MetricRasterRefusal) : Refused
}

private val rectificationInProgress = AtomicBoolean()

/**
 * Rectifies a saved full still without trusting preview detections or shutter incidence. Both detection and warp
 * consume the same decoded sensor raster. Supply centres and [rotationsRad] from the same immutable, verified survey
 * row, not an anchor draft; null means the table has none, and they are then read from this still and reported so. Inputs must not change until return. Log the refinement path even on linear fallback.
 * Work runs off the UI thread; coroutine cancellation discards the result and never publishes a partial raster.
 */
suspend fun rectifyOriginalStill(
    still: Still,
    originalJpeg: ByteArray,
    sensor: SensorStillEvidence,
    survey: TableSurvey,
    rotationsRad: Map<TagId, Double>?,
    tolerance: StillTolerance = StillTolerance.PROPOSED,
): StillRectification = rectifyOriginalStill(
    still, originalJpeg, sensor, survey, rotationsRad, ::decodeSensorJpeg, ::detectStillTags, tolerance,
)

/** The decoder and detector are parameters only so JVM tests can stand in for BitmapFactory and native OpenCV. */
internal suspend fun rectifyOriginalStill(
    still: Still,
    originalJpeg: ByteArray,
    sensor: SensorStillEvidence,
    survey: TableSurvey,
    rotationsRad: Map<TagId, Double>?,
    decode: (AdmittedOriginalJpeg, isCancelled: () -> Boolean) -> SensorPixels?,
    detect: suspend (widthPx: Int, heightPx: Int, luma: ByteArray) -> StillTagDetection,
    tolerance: StillTolerance = StillTolerance.PROPOSED,
): StillRectification = withContext(Dispatchers.Default) {
    ensureActive()
    if (!rectificationInProgress.compareAndSet(false, true)) return@withContext StillRectification.Busy
    try {
        val meta = still.meta
        if (still.imageRef != sensor.originalRef || meta.captureId != sensor.captureId ||
            still.imageRef.path.isBlank() || meta.captureId.value.isBlank()
        ) {
            return@withContext StillRectification.StillIdentityMismatch
        }
        if (still.partial != null) return@withContext StillRectification.PartialUnsupported
        if (sensor.lensPath !in setOf(StillLensPath.NO_CORRECTION_REQUIRED, StillLensPath.UNCHECKED) ||
            sensor.distortionCorrection != meta.distortionCorrection
        ) {
            return@withContext StillRectification.LensNotCleared
        }
        if (!sensor.intrinsics.matches(meta)) return@withContext StillRectification.InvalidIntrinsics
        // Refuse a bad survey before the slow decode, whichever way the rotations are found.
        if (surveyedCorners(survey, rotationsRad ?: kitIds.associateWith { 0.0 }) == null) {
            return@withContext StillRectification.InvalidSurvey
        }
        val admitted = when (val admission = AdmittedOriginalJpeg.admit(originalJpeg, sensor.originalSha256, meta)) {
            is OriginalStillAdmission.Refused -> {
                return@withContext StillRectification.AdmissionRefused(admission.reason)
            }
            is AdmittedOriginalJpeg -> admission
        }
        ensureActive()
        val pixels = decode(admitted) { !isActive } ?: run {
            ensureActive()
            return@withContext StillRectification.DecodeFailed
        }
        val tags = when (val detection = detect(meta.widthPx, meta.heightPx, pixels.luma)) {
            is StillTagDetection.Refused -> return@withContext StillRectification.DetectionRefused(detection.reason)
            is StillTagDetection.Detected -> detection.tags
        }
        val rotations = rotationsRad ?: rotationsFromStill(tags, survey.tagPositions)
            ?: return@withContext StillRectification.CornersRefused(CornerRefusal.UnreliableTransform)
        val table = surveyedCorners(survey, rotations) ?: return@withContext StillRectification.InvalidSurvey
        val hull = innerTagHull(table) ?: return@withContext StillRectification.InvalidSurvey
        val corners = when (val audit = auditStillCorners(tags, table, tolerance)) {
            is StillCornerAudit.Refused -> return@withContext StillRectification.CornersRefused(audit.reason)
            is StillCornerAudit.Consistent -> audit
        }
        val incidence = maxStillIncidence(corners.imageToTable, sensor.intrinsics, hull)
            ?: return@withContext StillRectification.UnreliablePose
        if (incidence > 40.0) return@withContext StillRectification.SteepIncidence(incidence)
        ensureActive()
        val raster = warpMetricRaster(
            pixels.rgba, meta.widthPx, meta.heightPx, paddedBounds(hull), corners.imageToTable,
        ) { !isActive }
        ensureActive()
        when (raster) {
            is MetricRasterResult.Refused -> StillRectification.RasterRefused(raster.reason)
            is MetricRasterResult.Success -> StillRectification.Audited(
                meta.captureId, admitted.sha256, survey.id, corners.imageToTable, Polygon(hull), raster.frame,
                measurementAudit(corners, incidence),
                Collections.unmodifiableMap(corners.perTag.associate { it.id to it.printScale }),
                corners.refinement, meta.intrinsicsSource, meta.distortionCorrection, sensor.lensPath,
                if (rotationsRad == null) RotationBasis.THIS_STILL else RotationBasis.SURVEY, raster.rgba,
            )
        }
    } finally {
        rectificationInProgress.set(false)
    }
}

private fun measurementAudit(corners: StillCornerAudit.Consistent, incidence: Double): MeasurementAudit {
    val perTag = corners.perTag.map { tag ->
        TagAudit(
            tag.id, true, Collections.unmodifiableList(tag.edgeErrors.map { it.value / TAG_SIDE_MM * 100 }),
            tag.centreError.value,
        )
    }
    return MeasurementAudit(corners.rmsPx, perTag.size, Collections.unmodifiableList(perTag), incidence)
}
