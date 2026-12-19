package com.onelastcut.vision.capture

import com.onelastcut.core.model.CaptureResult
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.SpokenText
import com.onelastcut.core.model.Still

sealed interface SurveyAnchorResult {
    class Verified internal constructor(val anchor: VerifiedSurveyAnchor) : SurveyAnchorResult
    data class Refused(val cause: SpokenText, val action: SpokenText) : SurveyAnchorResult
}

/**
 * Runs one three-exposure attempt for this exact solved draft. Call off the UI thread. Capture must
 * save each original JPEG and return its digest; audit must independently identify and check it.
 * Callbacks run serially. A refused slot ends the attempt without requesting another exposure.
 * Passing audit reports cannot be constructed by the host; a public pixel auditor is still pending.
 */
fun acquireSurveyAnchor(
    draft: SurveyResult.Solved,
    capture: (stillNumber: Int) -> Pair<CaptureResult, Sha256?>,
    audit: (SurveyResult.Solved, Still, Sha256) -> AnchorAuditOutcome,
): SurveyAnchorResult {
    val acquisition = SurveyAnchorAcquisition(draft)
    while (true) {
        when (val phase = acquisition.phase) {
            is AnchorAcquisitionPhase.AwaitingCapture -> {
                val (result, digest) = capture(phase.stillNumber)
                acquisition.onCapture(phase, result, digest)
            }
            is AnchorAcquisitionPhase.AwaitingAudit ->
                acquisition.onAudit(phase, audit(phase.draft, phase.still, phase.photoHash))
            is AnchorAcquisitionPhase.Accepted -> return SurveyAnchorResult.Verified(phase.anchor)
            is AnchorAcquisitionPhase.Refused -> return phase.cause.handoffRefusal()
            AnchorAcquisitionPhase.Cancelled -> error("Private acquisition cannot be cancelled by callbacks")
        }
    }
}

private fun AnchorAcquisitionRefusal.handoffRefusal(): SurveyAnchorResult.Refused {
    val reason = when (this) {
        is AnchorAcquisitionRefusal.Capture -> return SurveyAnchorResult.Refused(reason.cause, reason.action)
        is AnchorAcquisitionRefusal.Audit -> return SurveyAnchorResult.Refused(reason.cause, reason.action)
        AnchorAcquisitionRefusal.InvalidStillIdentity -> "invalid_still_identity"
        AnchorAcquisitionRefusal.InvalidStillRaster -> "invalid_still_raster"
        AnchorAcquisitionRefusal.InvalidShutterGates -> "invalid_shutter_gates"
        AnchorAcquisitionRefusal.RepeatedStill -> "repeated_still"
        AnchorAcquisitionRefusal.AuditIdentityMismatch -> "audit_identity_mismatch"
        is AnchorAcquisitionRefusal.Rotations -> "rotations"
    }
    return SurveyAnchorResult.Refused(SpokenText("survey.anchor.$reason"), SpokenText("survey.anchor.retake"))
}
