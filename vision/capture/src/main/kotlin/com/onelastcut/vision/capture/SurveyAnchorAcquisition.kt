package com.onelastcut.vision.capture

import com.onelastcut.core.model.CaptureResult
import com.onelastcut.core.model.FileRef
import com.onelastcut.core.model.Gate
import com.onelastcut.core.model.GateReading
import com.onelastcut.core.model.Refused as StageRefusal
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.Still
import com.onelastcut.core.model.TagId
import java.util.Collections

sealed interface AnchorAuditOutcome {
    class Passed internal constructor(val report: AuditedAnchorStill) : AnchorAuditOutcome
    data class Refused(val reason: StageRefusal) : AnchorAuditOutcome
}

internal sealed interface AnchorAcquisitionPhase {
    // These phases double as single-use callback tokens, compared by reference, not slot number.
    class AwaitingCapture(val stillNumber: Int, val draft: SurveyResult.Solved) : AnchorAcquisitionPhase
    class AwaitingAudit(
        val stillNumber: Int,
        val draft: SurveyResult.Solved,
        val still: Still,
        val photoHash: Sha256,
    ) : AnchorAcquisitionPhase

    class Accepted(val anchor: VerifiedSurveyAnchor) : AnchorAcquisitionPhase
    data class Refused(val cause: AnchorAcquisitionRefusal) : AnchorAcquisitionPhase
    data object Cancelled : AnchorAcquisitionPhase
}

internal sealed interface AnchorAcquisitionRefusal {
    data class Capture(val reason: StageRefusal) : AnchorAcquisitionRefusal
    data class Audit(val reason: StageRefusal) : AnchorAcquisitionRefusal
    data object InvalidStillIdentity : AnchorAcquisitionRefusal
    data object InvalidStillRaster : AnchorAcquisitionRefusal
    data object InvalidShutterGates : AnchorAcquisitionRefusal
    data object RepeatedStill : AnchorAcquisitionRefusal
    data object AuditIdentityMismatch : AnchorAcquisitionRefusal
    data class Rotations(val cause: AnchorRotationRefusal) : AnchorAcquisitionRefusal
}

/**
 * Serial, single-attempt orchestration for the survey draft. On retry or draft replacement, cancel
 * and discard this instance and feed fresh exposures to a new one. The owner starts gated capture
 * and audit for each current phase, delivers callbacks on one thread, and stops those jobs on exit.
 * A phase token only correlates a callback with a request. It is not proof of an exposure.
 */
internal class SurveyAnchorAcquisition(private val draft: SurveyResult.Solved) {
    private val audited = mutableListOf<AuditedAnchorStill>()
    private var firstOriginal: AnchorAcquisitionPhase.AwaitingAudit? = null

    private class Verified(
        override val originalStill: Still,
        override val photoHash: Sha256,
        estimate: AnchorRotationResult.Aggregated,
    ) : VerifiedSurveyAnchor() {
        override val surveyedLayout = estimate.layout
        override val rotationsRad: Map<TagId, Double> = estimate.rotationsRad
    }

    var phase: AnchorAcquisitionPhase = AnchorAcquisitionPhase.AwaitingCapture(1, draft)
        private set

    /** False means stale, not refused. The trusted saver supplies the original JPEG's digest. */
    fun onCapture(
        request: AnchorAcquisitionPhase.AwaitingCapture,
        result: CaptureResult,
        photoHash: Sha256? = null,
    ): Boolean {
        if (phase !== request) return false
        when (result) {
            is StageRefusal -> refuse(AnchorAcquisitionRefusal.Capture(result))
            is Still -> receiveStill(request, result, photoHash)
        }
        return true
    }

    /** The trusted auditor reports the identity of the original it actually checked, not the request's asserted hash. */
    fun onAudit(request: AnchorAcquisitionPhase.AwaitingAudit, outcome: AnchorAuditOutcome): Boolean {
        if (phase !== request) return false
        when (outcome) {
            is AnchorAuditOutcome.Refused -> refuse(AnchorAcquisitionRefusal.Audit(outcome.reason))
            is AnchorAuditOutcome.Passed -> {
                val report = outcome.report
                if (report.layout !== draft || report.exposureId != request.still.meta.captureId.value ||
                    report.imageRef != request.still.imageRef || report.photoHash != request.photoHash
                ) {
                    refuse(AnchorAcquisitionRefusal.AuditIdentityMismatch)
                } else {
                    recordAudit(request, report)
                }
            }
        }
        return true
    }

    fun cancel() {
        if (phase is AnchorAcquisitionPhase.AwaitingCapture || phase is AnchorAcquisitionPhase.AwaitingAudit) {
            finish(AnchorAcquisitionPhase.Cancelled)
        }
    }

    private fun receiveStill(request: AnchorAcquisitionPhase.AwaitingCapture, still: Still, photoHash: Sha256?) {
        val id = still.meta.captureId.value
        when {
            id.isBlank() || still.imageRef.path.isBlank() || photoHash == null ||
                photoHash.hex.length != 64 || photoHash.hex.any { it !in "0123456789abcdef" } ->
                refuse(AnchorAcquisitionRefusal.InvalidStillIdentity)
            // Validate the record, not the JPEG or its relationship to the sensor axes.
            still.meta.widthPx <= 0 || still.meta.heightPx <= 0 ||
                still.rotationDegrees !in 0..270 || still.rotationDegrees % 90 != 0 ->
                refuse(AnchorAcquisitionRefusal.InvalidStillRaster)
            !still.hasPassingShutterGates() -> refuse(AnchorAcquisitionRefusal.InvalidShutterGates)
            audited.any { it.imageRef == still.imageRef || it.exposureId == id || it.photoHash == photoHash } ->
                refuse(AnchorAcquisitionRefusal.RepeatedStill)
            else -> {
                val gates = still.meta.gatesAtShutter
                val frozen = gates.copy(
                    readings = Collections.unmodifiableList(gates.readings.map(GateReading::frozen)),
                    tagsFound = Collections.unmodifiableSet(gates.tagsFound.toSet()),
                )
                phase = AnchorAcquisitionPhase.AwaitingAudit(
                    request.stillNumber, draft, still.copy(meta = still.meta.copy(gatesAtShutter = frozen)), photoHash,
                )
            }
        }
    }

    private fun recordAudit(request: AnchorAcquisitionPhase.AwaitingAudit, report: AuditedAnchorStill) {
        report.rotationRefusal()?.let { return refuse(AnchorAcquisitionRefusal.Rotations(it)) }
        if (audited.isEmpty()) firstOriginal = request
        audited += report
        if (audited.size < 3) {
            phase = AnchorAcquisitionPhase.AwaitingCapture(audited.size + 1, draft)
        } else {
            when (val result = aggregateAnchorRotations(draft, audited)) {
                is AnchorRotationResult.Refused -> refuse(AnchorAcquisitionRefusal.Rotations(result.cause))
                is AnchorRotationResult.Aggregated -> {
                    // The first gated photo is the anchor (§3); the others contribute only rotations.
                    val first = checkNotNull(firstOriginal)
                    finish(AnchorAcquisitionPhase.Accepted(Verified(first.still, first.photoHash, result)))
                }
            }
        }
    }

    private fun refuse(cause: AnchorAcquisitionRefusal) = finish(AnchorAcquisitionPhase.Refused(cause))

    private fun finish(terminal: AnchorAcquisitionPhase) {
        audited.clear()
        firstOriginal = null
        phase = terminal
    }
}

internal val blockingGates = Gate.entries.filterNot { it == Gate.TILT }.toSet()

private fun GateReading.frozen(): GateReading {
    val advice = refusal ?: return this
    return copy(
        refusal = advice.copy(
            cause = advice.cause.copy(args = snapshot(advice.cause.args)),
            action = advice.action.copy(args = snapshot(advice.action.args)),
        ),
    )
}

private fun Still.hasPassingShutterGates(): Boolean {
    val gates = meta.gatesAtShutter
    // Partial relaxes coverage. An anchor requires full coverage and the same blocking gates
    // regardless of whether a shutter button was used. Tilt is coaching only.
    if (partial != null || !gates.ready) return false
    val readings = gates.readings.groupBy { it.gate }
    return readings.values.all { it.size == 1 } && blockingGates.all { gate ->
        val reading = readings[gate]?.singleOrNull()
        reading != null && reading.passed && reading.refusal == null &&
            reading.value.isFinite() && reading.threshold.isFinite()
    }
}
