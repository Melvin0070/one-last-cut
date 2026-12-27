package com.onelastcut.vision.capture

import com.onelastcut.core.model.Gate
import com.onelastcut.core.model.Refused
import com.onelastcut.core.model.SpokenArg
import com.onelastcut.core.model.SpokenText
import com.onelastcut.core.model.TagId
import java.util.Locale

/** Separate lines for the refusal panel. TILT is coaching, never a blocking refusal. */
enum class CaptureMessage(val causeRes: Int, val actionRes: Int, val advisoryOnly: Boolean = false) {
    GATE_MARKERS(R.string.capture_markers_cause, R.string.capture_markers_action),
    GATE_COVERAGE(R.string.capture_coverage_cause, R.string.capture_coverage_action),
    GATE_INCIDENCE(R.string.capture_incidence_cause, R.string.capture_incidence_action),
    GATE_TILT(R.string.capture_tilt_cause, R.string.capture_tilt_action, advisoryOnly = true),
    GATE_EXPOSURE(R.string.capture_exposure_cause, R.string.capture_exposure_action),
    EXPOSURE_BRIGHT(R.string.capture_exposure_bright_cause, R.string.capture_exposure_bright_action),
    GATE_GLARE(R.string.capture_glare_cause, R.string.capture_glare_action),
    GATE_STILLNESS(R.string.capture_stillness_cause, R.string.capture_stillness_action),
    GATE_SHARPNESS(R.string.capture_sharpness_cause, R.string.capture_sharpness_action),
    MARKERS_NONE(R.string.capture_markers_none_cause, R.string.capture_markers_none_action),
    MARKERS_SMALL(R.string.capture_markers_small_cause, R.string.capture_markers_small_action),
    MARKER_MOVED(R.string.capture_marker_moved_cause, R.string.capture_marker_moved_action),
    CLOTH_NOT_SEEN(R.string.capture_cloth_not_seen_cause, R.string.capture_cloth_not_seen_action),
    CAMERA_NOT_READY(R.string.capture_camera_not_ready_cause, R.string.capture_camera_not_ready_action),
    CAMERA_BUSY(R.string.capture_camera_busy_cause, R.string.capture_camera_busy_action),
    CAMERA_CANCELLED(R.string.capture_camera_cancelled_cause, R.string.capture_camera_cancelled_action),
    CAMERA_PERMISSION(R.string.capture_camera_permission_cause, R.string.capture_camera_permission_action),
    CAMERA_PROVIDER(R.string.capture_camera_provider_cause, R.string.capture_camera_provider_action),
    CAMERA_BIND(R.string.capture_camera_bind_cause, R.string.capture_camera_bind_action),
    CAMERA_CAMERA(R.string.capture_camera_camera_cause, R.string.capture_camera_camera_action),
    CAMERA_STILL(R.string.capture_camera_still_cause, R.string.capture_camera_still_action),
    TIMEOUT(R.string.capture_gate_timeout, R.string.capture_check_lighting_and_six_markers),
}

/** MARKERS needs the detected hidden marker number (0–5) in both lines; never invent one. */
fun Gate.captureMessage(): CaptureMessage = when (this) {
    Gate.MARKERS -> CaptureMessage.GATE_MARKERS
    Gate.COVERAGE -> CaptureMessage.GATE_COVERAGE
    Gate.INCIDENCE -> CaptureMessage.GATE_INCIDENCE
    Gate.TILT -> CaptureMessage.GATE_TILT
    Gate.EXPOSURE -> CaptureMessage.GATE_EXPOSURE
    Gate.GLARE -> CaptureMessage.GATE_GLARE
    Gate.STILLNESS -> CaptureMessage.GATE_STILLNESS
    Gate.SHARPNESS -> CaptureMessage.GATE_SHARPNESS
}

fun CameraFailure.captureMessage(): CaptureMessage = when (this) {
    CameraFailure.NOT_READY -> CaptureMessage.CAMERA_NOT_READY
    CameraFailure.BUSY -> CaptureMessage.CAMERA_BUSY
    CameraFailure.CANCELLED -> CaptureMessage.CAMERA_CANCELLED
    CameraFailure.PERMISSION -> CaptureMessage.CAMERA_PERMISSION
    CameraFailure.PROVIDER -> CaptureMessage.CAMERA_PROVIDER
    CameraFailure.BIND -> CaptureMessage.CAMERA_BIND
    CameraFailure.CAMERA -> CaptureMessage.CAMERA_CAMERA
    CameraFailure.STILL -> CaptureMessage.CAMERA_STILL
}

/** Template keys mirror the resource names so [captureTextResource] can resolve them in any language. */
fun CaptureMessage.refusal(tag: TagId? = null): Refused {
    if (this == CaptureMessage.TIMEOUT) {
        return Refused(SpokenText("capture.gate_timeout"), SpokenText("capture.check_lighting_and_six_markers"))
    }
    val stem = "capture.${name.removePrefix("GATE_").lowercase(Locale.ROOT)}"
    val args = if (tag == null) emptyMap() else mapOf("tag" to SpokenArg.Count(tag.value))
    return Refused(SpokenText("${stem}_cause", args), SpokenText("${stem}_action", args))
}

fun CameraFailure.refusal(): Refused = captureMessage().refusal()

/** Resolve existing temporal-gate templates without changing their persisted/spoken keys. */
fun captureTextResource(textKey: String): Int? = messageTextResource(textKey) ?: when (textKey) {
    "survey.anchor.invalid_still_identity" -> R.string.survey_anchor_invalid_still_identity
    "survey.anchor.invalid_still_raster" -> R.string.survey_anchor_invalid_still_raster
    "survey.anchor.invalid_shutter_gates" -> R.string.survey_anchor_invalid_shutter_gates
    "survey.anchor.repeated_still" -> R.string.survey_anchor_repeated_still
    "survey.anchor.audit_identity_mismatch" -> R.string.survey_anchor_audit_identity_mismatch
    "survey.anchor.rotations" -> R.string.survey_anchor_rotations
    "survey.anchor.retake" -> R.string.survey_anchor_retake
    else -> null
}

private fun messageTextResource(textKey: String): Int? = CaptureMessage.entries.firstNotNullOfOrNull { message ->
    val refusal = message.refusal()
    when (textKey) {
        refusal.cause.textKey -> message.causeRes
        refusal.action.textKey -> message.actionRes
        else -> null
    }
}
