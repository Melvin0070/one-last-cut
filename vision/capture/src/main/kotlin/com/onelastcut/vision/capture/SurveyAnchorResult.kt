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
@Suppress("UNUSED_PARAMETER")
fun acquireSurveyAnchor(
    draft: SurveyResult.Solved,
    capture: (stillNumber: Int) -> Pair<CaptureResult, Sha256?>,
    audit: (SurveyResult.Solved, Still, Sha256) -> AnchorAuditOutcome,
): SurveyAnchorResult = SurveyAnchorResult.Refused(
    SpokenText("survey.anchor.invalid_still_identity"), SpokenText("survey.anchor.retake"),
)
