package com.onelastcut.vision.capture

import com.onelastcut.core.model.CaptureResult
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.SpokenText
import com.onelastcut.core.model.Still
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

sealed interface SurveyAnchorResult {
    class Verified internal constructor(val anchor: VerifiedSurveyAnchor) : SurveyAnchorResult
    data class Refused(val cause: SpokenText, val action: SpokenText) : SurveyAnchorResult
}

/**
 * Runs one three-exposure attempt for this exact solved draft. Callbacks run serially in the caller's
 * coroutine. Capture must save each original JPEG and return its digest; audit must independently
 * identify and check it. Callbacks own dispatcher changes and must stop their work on cancellation.
 * A refused slot ends the attempt; cancellation propagates without returning a handoff result.
 * Passing audit reports cannot be constructed by the host; a public bootstrap auditor is pending.
 */
suspend fun acquireSurveyAnchor(
    draft: SurveyResult.Solved,
    capture: suspend (stillNumber: Int) -> Pair<CaptureResult, Sha256?>,
    audit: suspend (SurveyResult.Solved, Still, Sha256) -> AnchorAuditOutcome,
): SurveyAnchorResult {
    val acquisition = SurveyAnchorAcquisition(draft)
    try {
        while (true) {
            coroutineContext.ensureActive()
            when (val phase = acquisition.phase) {
                is AnchorAcquisitionPhase.AwaitingCapture -> {
                    val (result, digest) = capture(phase.stillNumber)
                    coroutineContext.ensureActive()
                    acquisition.onCapture(phase, result, digest)
                }
                is AnchorAcquisitionPhase.AwaitingAudit -> {
                    val outcome = audit(phase.draft, phase.still, phase.photoHash)
                    coroutineContext.ensureActive()
                    acquisition.onAudit(phase, outcome)
                }
                is AnchorAcquisitionPhase.Accepted -> return SurveyAnchorResult.Verified(phase.anchor)
                is AnchorAcquisitionPhase.Refused -> return phase.cause.handoffRefusal()
                AnchorAcquisitionPhase.Cancelled -> error("Private acquisition cannot be cancelled by callbacks")
            }
        }
    } finally {
        acquisition.cancel()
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
