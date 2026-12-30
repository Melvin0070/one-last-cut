package com.onelastcut.orders

import com.onelastcut.core.model.BlobRole.BOARD
import com.onelastcut.core.model.BlobRole.CARD
import com.onelastcut.core.model.BlobRole.CLOTH
import com.onelastcut.core.model.BlobRole.CLOTH_NOW
import com.onelastcut.core.model.BlobRole.EVIDENCE
import com.onelastcut.core.model.BlobRole.IMAGE
import com.onelastcut.core.model.BlobRole.IMPORTED
import com.onelastcut.core.model.BlobRole.LAYOUT
import com.onelastcut.core.model.BlobRole.NOTICE
import com.onelastcut.core.model.BlobRole.PIECES
import com.onelastcut.core.model.BlobRole.RASTER
import com.onelastcut.core.model.BlobRole.SCAN
import com.onelastcut.core.model.BlobRole.STILL
import com.onelastcut.core.model.CapturePhase
import com.onelastcut.core.model.ClothSizeSource
import com.onelastcut.core.model.EntryReason
import com.onelastcut.core.model.EventType
import com.onelastcut.core.model.EventType.APPROVAL_SHOWN
import com.onelastcut.core.model.EventType.APPROVED
import com.onelastcut.core.model.EventType.APPROVED_REMOTELY
import com.onelastcut.core.model.EventType.BOARD_COMPUTED
import com.onelastcut.core.model.EventType.CARD_ISSUED
import com.onelastcut.core.model.EventType.CLOTH_CONFIRMED
import com.onelastcut.core.model.EventType.CONSENT_TICKED
import com.onelastcut.core.model.EventType.CUT_CHECKED
import com.onelastcut.core.model.EventType.CUT_DISPUTED
import com.onelastcut.core.model.EventType.CUT_RECORDED
import com.onelastcut.core.model.EventType.FLAW_ADDED
import com.onelastcut.core.model.EventType.INTAKE_CAPTURED
import com.onelastcut.core.model.EventType.MANUAL_INTAKE
import com.onelastcut.core.model.EventType.MARKING_PROGRESSED
import com.onelastcut.core.model.EventType.OPTION_CHOSEN
import com.onelastcut.core.model.EventType.ORDER_COMPLETED
import com.onelastcut.core.model.EventType.ORDER_ENTERED
import com.onelastcut.core.model.EventType.ORDER_IMPORTED
import com.onelastcut.core.model.EventType.ORDER_STOPPED
import com.onelastcut.core.model.EventType.REFUSED
import com.onelastcut.core.model.EventType.REMNANT_INTAKE
import com.onelastcut.core.model.EventType.REPLANNED
import com.onelastcut.core.model.EventType.STALE_PLAN_REFUSED
import com.onelastcut.core.model.FlawId
import com.onelastcut.core.model.FlawPhase
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.OrderEvent
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.OrderState
import com.onelastcut.core.model.OrderState.CUTTING
import com.onelastcut.core.model.OrderState.DECIDED
import com.onelastcut.core.model.OrderState.DONE
import com.onelastcut.core.model.OrderState.INTAKE
import com.onelastcut.core.model.OrderState.ORDERED
import com.onelastcut.core.model.OrderState.READ
import com.onelastcut.core.model.OrderState.STOPPED
import com.onelastcut.core.model.Payload
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.RemoteChannel
import com.onelastcut.core.model.ReplanReason
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.StopReason
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VerdictKind
import java.util.Collections
import kotlin.time.Instant

/** Decoded event and stored payload from the same history snapshot. Not evidence of verification. */
internal data class ReplayInput(val event: OrderEvent, val payload: Payload)

internal sealed interface ReplayResult {
    data class Projected(val order: OrderProjection) : ReplayResult
    data class Rejected(val seq: Int, val fault: ReplayFault) : ReplayResult
}

internal enum class ReplayFault { SEQUENCE, ORDER_ID, LINK, PAYLOAD, TRANSITION }

/** Committed workflow stages, not UI permissions or authorization to mark or cut. */
internal enum class ResumeStep {
    CAPTURE_INTAKE,
    CONFIRM_CLOTH,
    ENTER_ORDER,
    COMPUTE_BOARD,
    REVIEW_OPTIONS,
    UPDATE_OPTIONS,
    SHOW_APPROVAL,
    AWAIT_APPROVAL,
    AWAIT_REMOTE_REPLY,
    APPROVED,
    CUTTING,
    RETAKE_PHOTO,
    CHECK_RETAKE,
    RECHECK_FLAW,
    CLOSED,
}

internal sealed interface ApprovalProvenance {
    data object Local : ApprovalProvenance
    data class Remote(val channel: RemoteChannel, val note: String) : ApprovalProvenance
}

internal data class OrderProjection(
    val orderId: OrderId,
    val state: OrderState,
    val resume: ResumeStep,
    val headSeq: Int,
    val headHash: Sha256,
    val created: Instant,
    val updated: Instant,
    val closed: Instant?,
    val templateId: String?,
    val revision: Int?,
    val orderPayloadHash: Sha256?,
    val clothHash: Sha256?,
    val boardHash: Sha256?,
    val layoutHash: Sha256?,
    val approvalSeq: Int?,
    val approvalProvenance: ApprovalProvenance?,
    val piecesDone: Set<PieceId>,
    val markingSelection: ReplayMarkingSelection?,
)

/**
 * Rebuilds workflow state from one stable, complete order snapshot, in supplied sequence order.
 * This is only the semantic replay check in architecture 06 §6. It compares declared links but does not validate
 * canonical bytes, compute hashes, verify signatures or documents, or establish that the supplied tail is complete.
 * A future reader must perform those applicable checks on the same snapshot before relying on the projection.
 */
internal fun replayOrder(orderId: OrderId, history: List<ReplayInput>): ReplayResult {
    if (history.isEmpty()) return ReplayResult.Rejected(0, ReplayFault.SEQUENCE)
    val replay = OrderReplay()
    var prev = Sha256("0".repeat(64))
    for ((seq, row) in history.withIndex()) {
        val (event, payload) = row
        val fault = when {
            event.seq != seq -> ReplayFault.SEQUENCE
            event.orderId != orderId -> ReplayFault.ORDER_ID
            event.prevHash != prev -> ReplayFault.LINK
            !payload.matches(event) -> ReplayFault.PAYLOAD
            !replay.apply(row) -> ReplayFault.TRANSITION
            else -> null
        }
        if (fault != null) return ReplayResult.Rejected(seq, fault)
        prev = event.eventHash
    }
    return ReplayResult.Projected(replay.project(history.first().event, history.last().event))
}

private fun Payload.matches(event: OrderEvent): Boolean {
    if (refs != event.refs) return false
    val type = when (this) {
        is Payload.ConsentTicked -> CONSENT_TICKED
        is Payload.IntakeCaptured -> INTAKE_CAPTURED
        is Payload.FlawAdded -> FLAW_ADDED
        is Payload.ClothConfirmed -> CLOTH_CONFIRMED
        is Payload.OrderEntered -> ORDER_ENTERED
        is Payload.BoardComputed -> BOARD_COMPUTED
        is Payload.OptionChosen -> OPTION_CHOSEN
        is Payload.ApprovalShown -> APPROVAL_SHOWN
        is Payload.Approved -> APPROVED
        is Payload.RefusedByCustomer -> REFUSED
        is Payload.ApprovedRemotely -> APPROVED_REMOTELY
        is Payload.CardIssued -> CARD_ISSUED
        is Payload.CutRecorded -> CUT_RECORDED
        is Payload.Replanned -> REPLANNED
        is Payload.StalePlanRefused -> STALE_PLAN_REFUSED
        is Payload.OrderCompleted -> ORDER_COMPLETED
        is Payload.OrderStopped -> ORDER_STOPPED
        is Payload.ManualIntake -> MANUAL_INTAKE
        is Payload.MarkingProgressed -> MARKING_PROGRESSED
        is Payload.OrderImported -> ORDER_IMPORTED
        is Payload.CutChecked -> CUT_CHECKED
        is Payload.CutDisputed -> CUT_DISPUTED
        is Payload.RemnantIntake -> REMNANT_INTAKE
    }
    if (event.type != type) return false
    val signedType = when (type) {
        APPROVED, REFUSED, APPROVED_REMOTELY, ORDER_COMPLETED, ORDER_STOPPED -> true
        else -> false
    }
    if (signedType && keyLevel == null) return false
    val required = when (type) {
        CONSENT_TICKED -> setOf(NOTICE)
        INTAKE_CAPTURED -> setOf(STILL, RASTER)
        CLOTH_CONFIRMED -> setOf(CLOTH)
        BOARD_COMPUTED -> setOf(CLOTH, PIECES, BOARD)
        OPTION_CHOSEN -> setOf(LAYOUT)
        APPROVAL_SHOWN -> setOf(IMAGE)
        CARD_ISSUED -> setOf(CARD)
        CUT_RECORDED -> setOf(RASTER, CLOTH, LAYOUT)
        REPLANNED -> setOf(CLOTH, BOARD)
        STALE_PLAN_REFUSED -> setOf(CLOTH_NOW)
        ORDER_IMPORTED -> setOf(IMPORTED)
        CUT_DISPUTED -> setOf(STILL, SCAN)
        else -> emptySet()
    }
    return when (this) {
        is Payload.ApprovedRemotely -> refs.keys.all { it == EVIDENCE }
        // An estimate must name the photo and the scan it came from. A tape size may sit beside a photo that gave none.
        is Payload.ManualIntake -> showsItsPhoto(source)
        is Payload.CutChecked -> showsItsPhoto(source)
        is Payload.RemnantIntake -> showsItsPhoto(source)
        else -> refs.keys == required
    }
}

private fun Payload.showsItsPhoto(source: ClothSizeSource) = when (refs.keys) {
    setOf(CLOTH, STILL, SCAN) -> true
    setOf(CLOTH) -> source == ClothSizeSource.TAPE
    else -> false
}

private data class Presentation(val seq: Int, val image: Sha256)

private enum class PhotoHold { STALE, STALE_RETAKEN, CHECK_CAPTURED }

private class OrderReplay {
    private var state = INTAKE
    private var entry: Payload.OrderEntered? = null
    private var orderPayloadHash: Sha256? = null
    private var cloth: Sha256? = null
    private var board: Sha256? = null
    private var boardDirty = false
    private var asOrderedNoFit = false
    private var chosen: Payload.OptionChosen? = null
    private var layout: Sha256? = null
    private var shown: Presentation? = null
    private var approval: JournalHead? = null
    private var approvalProvenance: ApprovalProvenance? = null
    private var approvedLayout: Sha256? = null
    private var hold: PhotoHold? = null
    private var flawPending = false
    private var clothCut = false
    private var disputed = false
    private var retakeRaster: Sha256? = null
    private var closed: Instant? = null
    private val done = linkedSetOf<PieceId>()
    private val flaws = mutableSetOf<FlawId>()
    private val cardTargets = mutableSetOf<Int>()
    private val liveProposalCards = mutableSetOf<Sha256>()

    fun apply(row: ReplayInput): Boolean {
        val (event, payload) = row
        val seq = event.seq
        if (seq == 0) {
            if (payload is Payload.OrderImported) return true
            return payload is Payload.ConsentTicked && payload.noticeVersion > 0 &&
                payload.locale.isNotBlank() && payload.retentionMonths > 0
        }
        if (payload is Payload.CardIssued) {
            if (payload.forSeq !in cardTargets) return false
            if (payload.forSeq == shown?.seq) liveProposalCards.add(payload.refs.getValue(CARD))
            return true
        }
        if (state == DONE || state == STOPPED) return false
        when (payload) {
            is Payload.ConsentTicked, is Payload.OrderImported -> return false
            is Payload.IntakeCaptured -> {
                if (payload.surveyHash == null || payload.mmPerPx.value != 500L) return false
                when (payload.phase) {
                    CapturePhase.INTAKE -> {
                        if (state != INTAKE) return false
                        state = READ
                    }
                    CapturePhase.RECHECK -> {
                        if (state != CUTTING) return false
                        hold = when (hold) {
                            PhotoHold.STALE, PhotoHold.STALE_RETAKEN -> PhotoHold.STALE_RETAKEN
                            else -> PhotoHold.CHECK_CAPTURED
                        }
                        retakeRaster = payload.refs.getValue(RASTER)
                    }
                }
            }
            is Payload.ManualIntake -> {
                if (payload.length.value <= 0 || payload.width.value <= 0) return false
                // Once a piece is cut, or a check is open, only a surveyed photo can say what cloth is left.
                if (done.isNotEmpty() || clothCut || hold != null || flawPending) return false
                cloth = payload.refs.getValue(CLOTH)
                board = null
                boardDirty = false
                asOrderedNoFit = false
                clearChoice()
                clearApproval()
                state = READ
            }
            is Payload.MarkingProgressed -> {
                if (state != CUTTING || hold != null || flawPending || disputed || payload.step < 0) return false
                if (approvedLayout == null) return false
            }
            is Payload.FlawAdded -> {
                if (state == INTAKE || payload.polygon.vertices.size !in 3..32) return false
                val phase = if (state == CUTTING) FlawPhase.CUTTING else FlawPhase.INTAKE
                if (payload.phase != phase || !flaws.add(payload.flawId)) return false
                if (state == CUTTING) flawPending = true
                if (state == DECIDED) {
                    boardDirty = true
                    clearChoice()
                }
            }
            is Payload.ClothConfirmed -> {
                if (state != READ || payload.corrections < 0 || clothCut) return false
                cloth = payload.refs.getValue(CLOTH)
                if (entry != null) state = ORDERED
            }
            is Payload.OrderEntered -> {
                // Cut cloth has no new intake to go back to, so other sizes may replace ones that were never planned.
                if (state != READ && state != DECIDED && !(state == ORDERED && clothCut)) return false
                val prior = entry
                val reason = if (prior == null) EntryReason.INITIAL else EntryReason.CHANGED
                if (payload.reason != reason || payload.revision != (prior?.revision ?: 0) + 1) return false
                if (payload.done != done) return false
                entry = payload
                orderPayloadHash = event.payloadHash
                board = null
                boardDirty = false
                asOrderedNoFit = false
                clearChoice()
                if (cloth != null) state = ORDERED
            }
            is Payload.BoardComputed -> {
                if (state != ORDERED || payload.inputsHash == null) return false
                if (payload.proof != payload.asOrdered.proof() || payload.variantCount < 0) return false
                cloth = payload.refs.getValue(CLOTH)
                board = payload.refs.getValue(BOARD)
                asOrderedNoFit = payload.asOrdered == VerdictKind.NO_FIT
                state = DECIDED
            }
            is Payload.OptionChosen -> {
                if (state != DECIDED || boardDirty || payload.verdictKind.proof() != Proof.SAFE_LAYOUT ||
                    payload.basis.proof != Proof.SAFE_LAYOUT || payload.minClearance.value < 0 ||
                    (payload.join != null) != (payload.verdictKind == VerdictKind.FITS_WITH_JOIN)
                ) {
                    return false
                }
                clearChoice()
                chosen = payload
                layout = payload.refs.getValue(LAYOUT)
            }
            is Payload.ApprovalShown -> {
                if (state != DECIDED || payload.chosenLayoutHash != layout) return false
                clearPresentation()
                shown = Presentation(seq, payload.refs.getValue(IMAGE))
                cardTargets.add(seq)
            }
            is Payload.Approved -> {
                val current = shown ?: return false
                if (state != DECIDED || current.seq != payload.shownSeq || current.image != payload.shownImageHash ||
                    layout != payload.chosenLayoutHash || (chosen?.join != null && !payload.joinAcknowledged)
                ) {
                    return false
                }
                approve(event, payload.chosenLayoutHash, ApprovalProvenance.Local)
            }
            is Payload.RefusedByCustomer -> {
                if (state != DECIDED || shown?.seq != payload.shownSeq) return false
                cardTargets.add(seq)
                clearChoice()
            }
            is Payload.ApprovedRemotely -> {
                if (state != DECIDED || layout != payload.chosenLayoutHash || payload.note.isBlank() ||
                    payload.cardHash !in liveProposalCards
                ) {
                    return false
                }
                approve(event, payload.chosenLayoutHash, ApprovalProvenance.Remote(payload.channel, payload.note))
            }
            is Payload.CardIssued -> error("Handled before state transitions")
            is Payload.CutRecorded -> {
                if (state != CUTTING || hold == PhotoHold.STALE || flawPending || disputed) return false
                if (retakeRaster != null && payload.refs[RASTER] != retakeRaster) return false
                if (payload.pieceIds.isEmpty() || payload.pieceIds.any { it in done }) return false
                if (!payload.slid &&
                    (payload.slide.dx.value != 0L || payload.slide.dy.value != 0L || payload.rotMicroDeg != 0L)
                ) {
                    return false
                }
                if (payload.maxDeviation.any { (id, deviation) ->
                        id !in payload.pieceIds || deviation.value < 0
                    }
                ) {
                    return false
                }
                done.addAll(payload.pieceIds)
                cloth = payload.refs.getValue(CLOTH)
                layout = payload.refs.getValue(LAYOUT)
                // Remainder geometry is not covered by the earlier approval, even if a later cut points back to it.
                if (layout != approvedLayout) approvedLayout = null
                hold = null
                retakeRaster = null
            }
            is Payload.CutDisputed -> {
                if (state != CUTTING || approvedLayout == null || hold != null || flawPending ||
                    payload.claimed.isEmpty() || payload.claimed.any { it in done }
                ) {
                    return false
                }
                disputed = true
                clothCut = true
            }
            is Payload.CutChecked -> {
                if (disputed && payload.source == ClothSizeSource.TAPE) return false
                if (payload.pieceIds.isEmpty() || approvedLayout == null || layout != approvedLayout ||
                    !recordCuts(payload.pieceIds, payload.maxDeviation)
                ) {
                    return false
                }
            }
            is Payload.RemnantIntake -> {
                if (disputed && payload.source == ClothSizeSource.TAPE) return false
                if (approval == null || !recordCuts(payload.pieceIds, payload.maxDeviation)) return false
                cloth = payload.refs.getValue(CLOTH)
                board = null
                boardDirty = false
                asOrderedNoFit = false
                clearChoice()
                clearApproval()
                state = READ
            }
            is Payload.Replanned -> {
                if (state != CUTTING || approval?.seq != payload.previousApprovalSeq ||
                    layout != payload.previousLayoutHash
                ) {
                    return false
                }
                if (hold == PhotoHold.STALE) return false
                if (hold == PhotoHold.STALE_RETAKEN && payload.reason != ReplanReason.CLOTH_CHANGED &&
                    !(flawPending && payload.reason == ReplanReason.FLAW_FOUND)
                ) {
                    return false
                }
                cloth = payload.refs.getValue(CLOTH)
                board = payload.refs.getValue(BOARD)
                // The replan event names the board but does not carry a verdict or proof.
                asOrderedNoFit = false
                clearChoice()
                clearApproval()
                flawPending = false
                disputed = false
                hold = null
                retakeRaster = null
                state = DECIDED
            }
            is Payload.StalePlanRefused -> {
                if (state != CUTTING || cloth != payload.plannedClothHash || payload.threshold.value < 0 ||
                    payload.residual.value <= payload.threshold.value
                ) {
                    return false
                }
                hold = PhotoHold.STALE
                retakeRaster = null
            }
            is Payload.OrderCompleted -> {
                if (state != CUTTING || hold != null || flawPending || disputed || payload.piecesDone != done ||
                    done.isEmpty() ||
                    (payload.remnantAreaMm2 ?: 0) < 0
                ) {
                    return false
                }
                state = DONE
                closed = event.time
            }
            is Payload.OrderStopped -> {
                if (state == INTAKE) return false
                if (payload.reason == StopReason.NO_FIT) {
                    if (state != DECIDED || boardDirty || !asOrderedNoFit) return false
                    val basis = payload.basis
                    if (basis?.proof != Proof.NONE_ANYWHERE || basis.foldScheme != FoldScheme.FLAT ||
                        (payload.shortfall?.value ?: -1) < 0
                    ) {
                        return false
                    }
                } else if (payload.basis != null || payload.shortfall != null) {
                    return false
                }
                state = STOPPED
                closed = event.time
            }
        }
        return true
    }

    /** A check the surveyed path has open is closed by a surveyed photo only. */
    private fun recordCuts(ids: Set<PieceId>, deviation: Map<PieceId, Um>): Boolean {
        if (state != CUTTING || hold != null || flawPending || ids.any { it in done }) return false
        if (deviation.any { (id, distance) -> id !in ids || distance.value < 0 }) return false
        done.addAll(ids)
        clothCut = true
        disputed = false
        return true
    }

    private fun clearPresentation() {
        shown = null
        liveProposalCards.clear()
    }

    private fun clearChoice() {
        clearPresentation()
        chosen = null
        layout = null
    }

    private fun clearApproval() {
        approval = null
        approvalProvenance = null
        approvedLayout = null
    }

    private fun approve(event: OrderEvent, layoutHash: Sha256, provenance: ApprovalProvenance) {
        approval = JournalHead(event.seq, event.eventHash)
        approvalProvenance = provenance
        approvedLayout = layoutHash
        cardTargets.add(event.seq)
        clearPresentation()
        state = CUTTING
    }

    fun project(first: OrderEvent, last: OrderEvent): OrderProjection {
        val step = resume()
        return OrderProjection(
            last.orderId, state, step, last.seq, last.eventHash, first.time, last.time, closed,
            entry?.templateId, entry?.revision, orderPayloadHash, cloth, board, layout, approval?.seq,
            approvalProvenance,
            Collections.unmodifiableSet(LinkedHashSet(done)), markingSelection(last, step),
        )
    }

    private fun markingSelection(last: OrderEvent, step: ResumeStep): ReplayMarkingSelection? {
        if (step != ResumeStep.APPROVED && step != ResumeStep.CUTTING) return null
        val selected = approvedLayout ?: return null
        if (selected != layout) return null
        return ReplayMarkingSelection(
            last.orderId, JournalHead(last.seq, last.eventHash), approval ?: return null,
            approvalProvenance ?: return null, selected, cloth ?: return null,
        )
    }

    private fun resume(): ResumeStep = when (state) {
        INTAKE -> ResumeStep.CAPTURE_INTAKE
        READ -> if (cloth == null) ResumeStep.CONFIRM_CLOTH else ResumeStep.ENTER_ORDER
        ORDERED -> ResumeStep.COMPUTE_BOARD
        DECIDED -> when {
            boardDirty -> ResumeStep.UPDATE_OPTIONS
            liveProposalCards.isNotEmpty() -> ResumeStep.AWAIT_REMOTE_REPLY
            shown != null -> ResumeStep.AWAIT_APPROVAL
            chosen != null -> ResumeStep.SHOW_APPROVAL
            else -> ResumeStep.REVIEW_OPTIONS
        }
        CUTTING -> when {
            hold == PhotoHold.STALE || disputed -> ResumeStep.RETAKE_PHOTO
            flawPending -> ResumeStep.RECHECK_FLAW
            hold != null -> ResumeStep.CHECK_RETAKE
            done.isEmpty() -> ResumeStep.APPROVED
            else -> ResumeStep.CUTTING
        }
        DONE, STOPPED -> ResumeStep.CLOSED
    }
}

private fun VerdictKind.proof(): Proof = when (this) {
    VerdictKind.FITS, VerdictKind.FITS_WITH_JOIN -> Proof.SAFE_LAYOUT
    VerdictKind.TIGHT -> Proof.NONE_ON_GRID
    VerdictKind.NO_FIT -> Proof.NONE_ANYWHERE
    VerdictKind.UNRESOLVED -> Proof.INCOMPLETE
}
