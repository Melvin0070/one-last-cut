package com.onelastcut.vision.rectify

import com.onelastcut.core.model.FileRef
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Posture
import com.onelastcut.core.model.ProfileKey
import com.onelastcut.core.model.RectifiedPlan
import com.onelastcut.core.model.Rectifier
import com.onelastcut.core.model.RectifyResult
import com.onelastcut.core.model.Refused
import com.onelastcut.core.model.SpokenArg
import com.onelastcut.core.model.SpokenText
import com.onelastcut.core.model.Still
import com.onelastcut.core.model.SurveyId
import com.onelastcut.core.model.TableSurvey
import com.onelastcut.core.model.TagId
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking

/**
 * Sensor provenance for one saved still, from the trusted saver that wrote the original JPEG. Return null when the
 * saver did not record the digest, the intrinsics are not measured for this camera, or the lens is not cleared:
 * the still is then refused, never measured under assumed optics.
 */
fun interface SensorEvidenceSource {
    fun evidenceFor(still: Still): SensorStillEvidence?
}

/**
 * The fixed tag rotations in radians from the same verified survey row as the [TableSurvey] centres. `TableSurvey`
 * does not carry them, and the homography needs them to place each tag's corners. Null when that row is unknown.
 */
fun interface SurveyRotationsSource {
    fun rotationsRad(survey: SurveyId): Map<TagId, Double>?
}

/**
 * Stores the audited 0.5 mm/px raster (section 6.4: JPEG quality 90, see [encodeMetricRasterJpeg]) and returns its
 * ref, which becomes [RectifiedPlan.imageRef]. Null when it could not be written; the still is then refused.
 */
fun interface MetricRasterSink {
    fun store(rectification: StillRectification.Audited): FileRef?
}

internal fun interface OriginalStillPipeline {
    suspend fun rectify(
        still: Still,
        originalJpeg: ByteArray,
        sensor: SensorStillEvidence,
        survey: TableSurvey,
        rotationsRad: Map<TagId, Double>?,
    ): StillRectification
}

/** What to do for a table that has no anchor photos, so no stored marker rotations. */
enum class MissingRotations { REFUSE, READ_FROM_STILL }

/**
 * The [Rectifier] contract over [rectifyOriginalStill]. Reads the original JPEG at [Still.imageRef] under [filesDir]
 * and picks the measured profile for ([deviceModel], the still's camera id, [posture]) from the survey.
 *
 * `rectify` blocks its caller until the audited pipeline finishes, typically for seconds on a full still. The
 * contract is not suspending, and the pipeline already runs on `Dispatchers.Default` and admits one still at a time,
 * so `runBlocking` is the bridge that changes neither; call it from a background dispatcher, never the main thread.
 *
 * Partial stills are refused: the pipeline does not clip to the inset hull of section 6.6, so `partial` is always
 * false on a returned plan.
 */
class AuditedStillRectifier internal constructor(
    private val filesDir: File,
    private val deviceModel: String,
    private val posture: Posture,
    private val evidence: SensorEvidenceSource,
    private val rotations: SurveyRotationsSource,
    private val rasters: MetricRasterSink,
    private val missingRotations: MissingRotations = MissingRotations.REFUSE,
    private val pipeline: OriginalStillPipeline,
) : Rectifier {
    /**
     * [deviceModel] and [posture] must name the protocol rows in `TableSurvey.profiles`: the app's `Build.MODEL` and
     * the posture the tailor was coached to hold, not one inferred from this photo.
     */
    constructor(
        filesDir: File,
        deviceModel: String,
        posture: Posture,
        evidence: SensorEvidenceSource,
        rotations: SurveyRotationsSource,
        rasters: MetricRasterSink,
        missingRotations: MissingRotations = MissingRotations.REFUSE,
        tolerance: StillTolerance = StillTolerance.PROPOSED,
    ) : this(
        filesDir, deviceModel, posture, evidence, rotations, rasters, missingRotations,
        OriginalStillPipeline { still, jpeg, sensor, survey, rotationsRad ->
            rectifyOriginalStill(still, jpeg, sensor, survey, rotationsRad, tolerance)
        },
    )

    override fun rectify(still: Still, survey: TableSurvey): RectifyResult {
        val sensor = evidence.evidenceFor(still) ?: return RectifyRefusal.OPTICS_UNVERIFIED.refused()
        val rotationsRad = rotations.rotationsRad(survey.id)
        if (rotationsRad == null && missingRotations == MissingRotations.REFUSE) {
            return RectifyRefusal.SURVEY_UNUSABLE.refused()
        }
        val guard = when (val profile = guardFor(survey, still.meta.cameraId)) {
            is ProfileGuard.Refuse -> return profile.refusal.refused()
            is ProfileGuard.Use -> profile
        }
        val jpeg = readOriginal(still.imageRef) ?: return RectifyRefusal.PHOTO_UNREADABLE.refused()
        val audited = when (val result = runBlocking { pipeline.rectify(still, jpeg, sensor, survey, rotationsRad) }) {
            is StillRectification.Refused -> return result.toRefused()
            is StillRectification.Audited -> result
        }
        val imageRef = rasters.store(audited) ?: return RectifyRefusal.RASTER_NOT_SAVED.refused()
        return RectifiedPlan(
            imageRef = imageRef,
            mmPerPx = audited.frame.mmPerPx.value,
            imageToTable = audited.imageToTable,
            surveyId = audited.surveyId,
            tagHull = audited.tagHull,
            audit = audited.audit,
            baseGuard = guard.baseGuard,
            accuracyMeasured = guard.measured,
            partial = false,
        )
    }

    private fun guardFor(survey: TableSurvey, cameraId: String): ProfileGuard {
        val profile = survey.profiles[ProfileKey(deviceModel, cameraId, posture)]
            ?: return ProfileGuard.Use(Mm(UNMEASURED_GUARD_MM), measured = false)
        val worst = profile.worstErrorMm
        val guard = profile.baseGuard.value
        // A stored guard that breaks decision 0007's own rule is a damaged row; using it or the unmeasured 10 mm
        // in its place would both be guesses.
        if (!worst.isFinite() || worst < 0 || !guard.isFinite() || guard < MIN_GUARD_MM || guard < 2 * worst) {
            return ProfileGuard.Refuse(RectifyRefusal.PROFILE_INVALID)
        }
        if (worst > MAX_OFFERED_ERROR_MM) return ProfileGuard.Refuse(RectifyRefusal.NOT_OFFERED)
        return ProfileGuard.Use(profile.baseGuard, measured = true)
    }

    private fun readOriginal(ref: FileRef): ByteArray? = try {
        val root = filesDir.canonicalFile
        val file = File(root, ref.path).canonicalFile
        if (ref.path.isBlank() || !file.toPath().startsWith(root.toPath()) || file == root || !file.isFile ||
            file.length() > MAX_ORIGINAL_BYTES
        ) {
            null
        } else {
            file.readBytes()
        }
    } catch (_: IOException) {
        null
    }

    private sealed interface ProfileGuard {
        data class Use(val baseGuard: Mm, val measured: Boolean) : ProfileGuard
        data class Refuse(val refusal: RectifyRefusal) : ProfileGuard
    }

    private companion object {
        const val UNMEASURED_GUARD_MM = 10.0
        const val MIN_GUARD_MM = 5.0
        const val MAX_OFFERED_ERROR_MM = 5.0

        // Admission caps the JPEG at 24 MiB; a larger file is refused before it is read into memory.
        const val MAX_ORIGINAL_BYTES = 24L * 1024 * 1024
    }
}

/** Cause and action template keys; [rectifyTextResource] resolves them. */
internal enum class RectifyRefusal(val cause: String, val action: String) {
    BUSY("rectify.busy", "rectify.retry"),
    OPTICS_UNVERIFIED("rectify.optics_unverified", "rectify.check_lens"),
    PARTIAL_UNSUPPORTED("rectify.partial_unsupported", "rectify.capture_full"),
    SURVEY_UNUSABLE("rectify.survey_unusable", "rectify.resurvey"),
    PHOTO_UNREADABLE("rectify.photo_unreadable", "rectify.retake"),
    PHOTO_CHANGED("rectify.photo_changed", "rectify.retake"),
    MARKERS_MISSING("rectify.markers_missing", "rectify.show_six_markers"),
    MARKER_UNREADABLE("rectify.marker_unreadable", "rectify.retake"),
    DETECTOR_UNAVAILABLE("rectify.detector_unavailable", "rectify.retry"),
    PHOTO_INCONSISTENT("rectify.photo_inconsistent", "rectify.retake"),
    PRINT_SCALE("rectify.print_scale", "rectify.reprint"),
    TAG_INCONSISTENT("rectify.tag_inconsistent", "rectify.check_tag"),
    TAG_NOT_FLAT("rectify.tag_not_flat", "rectify.tape_tag_down"),
    TAG_MOVED("rectify.tag_moved", "rectify.replace_or_resurvey"),
    ANGLE_TOO_STEEP("rectify.angle_too_steep", "rectify.retake_closer"),
    POSE_UNRELIABLE("rectify.pose_unreliable", "rectify.retake"),
    RASTER_FAILED("rectify.raster_failed", "rectify.retake"),
    RASTER_NOT_SAVED("rectify.raster_not_saved", "rectify.retry"),
    PROFILE_INVALID("rectify.profile_invalid", "rectify.rerun_accuracy_test"),
    NOT_OFFERED("rectify.not_offered", "rectify.tighten_posture"),
    ;

    fun refused(args: Map<String, SpokenArg> = emptyMap()) = Refused(SpokenText(cause, args), SpokenText(action, args))
}

private fun tagArgs(id: TagId) = mapOf("tag" to SpokenArg.Count(id.value))

internal fun StillRectification.Refused.toRefused(): Refused = when (this) {
    StillRectification.Busy -> RectifyRefusal.BUSY.refused()
    StillRectification.StillIdentityMismatch -> RectifyRefusal.PHOTO_CHANGED.refused()
    StillRectification.PartialUnsupported -> RectifyRefusal.PARTIAL_UNSUPPORTED.refused()
    StillRectification.LensNotCleared, StillRectification.InvalidIntrinsics ->
        RectifyRefusal.OPTICS_UNVERIFIED.refused()
    StillRectification.InvalidSurvey -> RectifyRefusal.SURVEY_UNUSABLE.refused()
    StillRectification.DecodeFailed -> RectifyRefusal.PHOTO_UNREADABLE.refused()
    StillRectification.UnreliablePose -> RectifyRefusal.POSE_UNRELIABLE.refused()
    is StillRectification.SteepIncidence ->
        RectifyRefusal.ANGLE_TOO_STEEP.refused(mapOf("angle" to SpokenArg.Decimal(maxDeg)))
    is StillRectification.AdmissionRefused -> when (reason) {
        OriginalStillRefusal.HASH_FORMAT, OriginalStillRefusal.HASH_MISMATCH -> RectifyRefusal.PHOTO_CHANGED.refused()
        OriginalStillRefusal.INPUT_LIMIT, OriginalStillRefusal.JPEG_HEADER, OriginalStillRefusal.EXTENT_MISMATCH ->
            RectifyRefusal.PHOTO_UNREADABLE.refused()
    }
    is StillRectification.DetectionRefused -> when (reason) {
        StillTagRefusal.BUSY -> RectifyRefusal.BUSY.refused()
        StillTagRefusal.NATIVE_UNAVAILABLE, StillTagRefusal.NATIVE_FAILURE ->
            RectifyRefusal.DETECTOR_UNAVAILABLE.refused()
        StillTagRefusal.INPUT_EXTENT, StillTagRefusal.INVALID_CORNERS -> RectifyRefusal.PHOTO_UNREADABLE.refused()
        StillTagRefusal.INCOMPLETE_OR_DUPLICATE_SET -> RectifyRefusal.MARKERS_MISSING.refused()
    }
    is StillRectification.CornersRefused -> reason.toRefused()
    is StillRectification.RasterRefused -> RectifyRefusal.RASTER_FAILED.refused()
}

private fun CornerRefusal.toRefused(): Refused = when (this) {
    is CornerRefusal.MarkerSet -> when {
        missing.size == 1 -> RectifyRefusal.MARKERS_MISSING.refused(tagArgs(missing.single()))
        else -> RectifyRefusal.MARKERS_MISSING.refused()
    }
    is CornerRefusal.InvalidQuadrilateral -> when (frame) {
        CornerFrame.IMAGE -> RectifyRefusal.MARKER_UNREADABLE.refused(tagArgs(id))
        CornerFrame.TABLE -> RectifyRefusal.SURVEY_UNUSABLE.refused()
    }
    CornerRefusal.InvalidSurveyLayout -> RectifyRefusal.SURVEY_UNUSABLE.refused()
    CornerRefusal.UnreliableTransform -> RectifyRefusal.PHOTO_INCONSISTENT.refused()
    is CornerRefusal.PrintScale ->
        RectifyRefusal.PRINT_SCALE.refused(mapOf("percent" to SpokenArg.Decimal(byTag.values.average() * 100)))
    // Corners that disagree with the other five tags fit a lifted sheet and a moved one alike; the action names both.
    is CornerRefusal.TagOutlier -> RectifyRefusal.TAG_INCONSISTENT.refused(tagArgs(id))
    is CornerRefusal.TagSize -> RectifyRefusal.TAG_NOT_FLAT.refused(tagArgs(id))
    is CornerRefusal.TagPosition -> RectifyRefusal.TAG_MOVED.refused(tagArgs(id))
    is CornerRefusal.Reprojection -> RectifyRefusal.PHOTO_INCONSISTENT.refused()
}
