package com.onelastcut.orders

import com.onelastcut.core.model.ApproverMethod
import com.onelastcut.core.model.BlobRole
import com.onelastcut.core.model.Bytes
import com.onelastcut.core.model.CaptureId
import com.onelastcut.core.model.CaptureMode
import com.onelastcut.core.model.CapturePhase
import com.onelastcut.core.model.ChosenJoin
import com.onelastcut.core.model.ClothSizeSource
import com.onelastcut.core.model.CurveMode
import com.onelastcut.core.model.EnteredOptions
import com.onelastcut.core.model.EntryReason
import com.onelastcut.core.model.EventType
import com.onelastcut.core.model.EventType.APPROVAL_SHOWN
import com.onelastcut.core.model.EventType.APPROVED_REMOTELY
import com.onelastcut.core.model.EventType.BOARD_COMPUTED
import com.onelastcut.core.model.EventType.CARD_ISSUED
import com.onelastcut.core.model.EventType.CLOTH_CONFIRMED
import com.onelastcut.core.model.EventType.CONSENT_TICKED
import com.onelastcut.core.model.EventType.CUT_RECORDED
import com.onelastcut.core.model.EventType.FLAW_ADDED
import com.onelastcut.core.model.EventType.INTAKE_CAPTURED
import com.onelastcut.core.model.EventType.OPTION_CHOSEN
import com.onelastcut.core.model.EventType.ORDER_COMPLETED
import com.onelastcut.core.model.EventType.ORDER_ENTERED
import com.onelastcut.core.model.EventType.ORDER_STOPPED
import com.onelastcut.core.model.EventType.REFUSED
import com.onelastcut.core.model.EventType.REPLANNED
import com.onelastcut.core.model.EventType.STALE_PLAN_REFUSED
import com.onelastcut.core.model.FlawId
import com.onelastcut.core.model.FlawPhase
import com.onelastcut.core.model.FlawSource
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.JoinId
import com.onelastcut.core.model.KeyId
import com.onelastcut.core.model.KeyLevel
import com.onelastcut.core.model.OrderEvent
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.OrderState
import com.onelastcut.core.model.Payload
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.RefusalReason
import com.onelastcut.core.model.RemoteChannel
import com.onelastcut.core.model.RepeatKind
import com.onelastcut.core.model.ReplanReason
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.StatedBasis
import com.onelastcut.core.model.StopReason
import com.onelastcut.core.model.SurveyId
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VariantId
import com.onelastcut.core.model.VecUm
import com.onelastcut.core.model.VerdictKind
import com.onelastcut.orders.ResumeStep.APPROVED
import com.onelastcut.orders.ResumeStep.AWAIT_APPROVAL
import com.onelastcut.orders.ResumeStep.AWAIT_REMOTE_REPLY
import com.onelastcut.orders.ResumeStep.CAPTURE_INTAKE
import com.onelastcut.orders.ResumeStep.CHECK_RETAKE
import com.onelastcut.orders.ResumeStep.CLOSED
import com.onelastcut.orders.ResumeStep.COMPUTE_BOARD
import com.onelastcut.orders.ResumeStep.CONFIRM_CLOTH
import com.onelastcut.orders.ResumeStep.CUTTING
import com.onelastcut.orders.ResumeStep.ENTER_ORDER
import com.onelastcut.orders.ResumeStep.RECHECK_FLAW
import com.onelastcut.orders.ResumeStep.RETAKE_PHOTO
import com.onelastcut.orders.ResumeStep.REVIEW_OPTIONS
import com.onelastcut.orders.ResumeStep.SHOW_APPROVAL
import com.onelastcut.orders.ResumeStep.UPDATE_OPTIONS
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.time.Instant
import org.junit.Test

class OrderReplayTest {
    @Test
    fun `fresh replay of each committed prefix gives the saved stage and cut progress`() {
        val steps = listOf(
            consent to CAPTURE_INTAKE, capture to CONFIRM_CLOTH, cloth to ENTER_ORDER,
            entry to COMPUTE_BOARD, board to REVIEW_OPTIONS, choice to SHOW_APPROVAL,
            shown to AWAIT_APPROVAL, approval to APPROVED, cut to CUTTING,
            completion to CLOSED,
        )
        val original = steps.map { it.first }
        steps.forEachIndexed { index, (_, stage) ->
            val prefix = original.take(index + 1)
            val first = project(prefix)
            val reopened = project(prefix.toList())
            assertEquals(first, reopened)
            assertEquals(index, reopened.headSeq)
            assertEquals(hash(index + 1), reopened.headHash)
            assertEquals(stage, reopened.resume)
            assertEquals(if (index >= 8) setOf(front) else emptySet(), reopened.piecesDone)
        }
    }

    @Test
    fun `consent and intake photo precede every other event type`() {
        val flaw = Payload.FlawAdded(
            FlawId("intake"), FlawPhase.INTAKE, FlawSource.TAILOR,
            PolygonUm(listOf(PointUm(Um(0), Um(0)), PointUm(Um(1000), Um(0)), PointUm(Um(0), Um(1000)))),
            "Hole on arrival",
        )
        val all = listOf(
            consent, capture, flaw, cloth, entry, board, choice, shown, approval,
            Payload.RefusedByCustomer(6, RefusalReason.OTHER, null, key),
            Payload.ApprovedRemotely("Phone reply", RemoteChannel.CALL, layout, cardHash, key),
            card, cut, Payload.Replanned(ReplanReason.OPTION_CHANGED, layout, 7, replanRefs),
            Payload.StalePlanRefused(Um(3001), Um(3000), clothHash, mapOf(BlobRole.CLOTH_NOW to newCloth)),
            completion, Payload.OrderStopped(StopReason.ABANDONED, null, null, key), marking, checked,
            disputed, remnant,
        )
        // The two other ways in: an import opens an order, and a manual intake stands in for the photo.
        val otherWaysIn = listOf(imported, manual)
        assertEquals(EventType.entries.toSet(), chain(all + otherWaysIn).map { it.event.type }.toSet())
        for (payload in all) {
            if (payload != consent) refused(emptyList(), payload)
            if (payload != capture) refused(listOf(consent), payload)
        }
        refused(listOf(consent), capture.copy(phase = CapturePhase.RECHECK))
        refused(intake, capture)
        assertEquals(CONFIRM_CLOTH, project(intake + flaw).resume)
        refused(intake + flaw, flaw)
        refused(intake, flaw.copy(phase = FlawPhase.CUTTING))
        assertEquals(ENTER_ORDER, project(intake + flaw + cloth).resume)
    }

    @Test
    fun `consent records meaningful notice version language retention and exact notice ref`() {
        val invalid = listOf(
            consent.copy(noticeVersion = 0), consent.copy(noticeVersion = -1),
            consent.copy(locale = ""), consent.copy(locale = " \t\n"),
            consent.copy(retentionMonths = 0), consent.copy(retentionMonths = -1),
            consent.copy(refs = emptyMap()),
            consent.copy(refs = consent.refs + (BlobRole.IMAGE to image)),
        )
        invalid.forEach { refused(emptyList(), it) }
        val minimum = consent.copy(noticeVersion = 1, locale = "hi", retentionMonths = 1)
        assertEquals(CAPTURE_INTAKE, project(listOf(minimum)).resume)
        assertEquals(CONFIRM_CLOTH, project(listOf(minimum, capture)).resume)
    }

    @Test
    fun `read staging works in either order but board requires both`() {
        assertEquals(OrderState.READ, project(intake + entry).state)
        assertEquals(CONFIRM_CLOTH, project(intake + entry).resume)
        assertEquals(OrderState.ORDERED, project(intake + entry + cloth).state)
        assertEquals(COMPUTE_BOARD, project(intake + entry + cloth).resume)
        refused(intake + entry, board)
        refused(intake + cloth, board)
        refused(intake + entry, entry)
        refused(intake + cloth, entry.copy(revision = 2))
    }

    @Test
    fun `projection does not retain aliases to committed piece IDs`() {
        val recorded = mutableSetOf(front)
        val snapshot = project(approved + cut.copy(pieceIds = recorded))
        recorded.clear()
        assertEquals(setOf(front), snapshot.piecesDone)
    }

    @Test
    fun `wrong envelope and missing refs fail without returning partial projection`() {
        assertEquals(ReplayResult.Rejected(0, ReplayFault.SEQUENCE), replayOrder(order, emptyList()))
        val events = chain(intake)
        fun altered(event: OrderEvent, fault: ReplayFault) {
            val changed = listOf(events.first(), events.last().copy(event = event))
            assertEquals(ReplayResult.Rejected(1, fault), replayOrder(order, changed))
        }
        val event = events.last().event
        altered(event.copy(seq = 2), ReplayFault.SEQUENCE)
        altered(event.copy(seq = 0), ReplayFault.SEQUENCE)
        altered(event.copy(orderId = OrderId("other")), ReplayFault.ORDER_ID)
        altered(event.copy(prevHash = hash(99)), ReplayFault.LINK)
        altered(event.copy(type = BOARD_COMPUTED), ReplayFault.PAYLOAD)
        altered(event.copy(refs = emptyMap()), ReplayFault.PAYLOAD)
        refused(emptyList(), capture)
        refused(listOf(consent), consent)
        refused(listOf(consent), capture.copy(refs = mapOf(BlobRole.RASTER to raster)))
        refused(listOf(consent), capture.copy(surveyHash = null))
        refused(intake + cloth + entry, board.copy(inputsHash = null))
    }

    @Test
    fun `only a live safe layout and current shown image can be approved`() {
        refused(decided, shown)
        refused(decided, choice.copy(verdictKind = VerdictKind.NO_FIT))
        refused(decided, choice.copy(basis = basis.copy(proof = Proof.NONE_ON_GRID)))
        refused(decided, choice.copy(verdictKind = VerdictKind.FITS_WITH_JOIN))
        refused(decided + choice, approval)
        refused(presented, approval.copy(shownImageHash = hash(99)))
        refused(presented, approval.copy(chosenLayoutHash = hash(99)))
        refused(presented, approval.copy(shownSeq = 5))
        refused(presented + shown, approval)
        refused(presented + choice, approval)
        refused(presented, approval.copy(keyLevel = null))
        assertEquals(APPROVED, project(presented + shown + approval.copy(shownSeq = 7)).resume)
        val joined = choice.copy(
            verdictKind = VerdictKind.FITS_WITH_JOIN, join = ChosenJoin(JoinId("join"), "underarm"),
        )
        refused(decided + joined + shown, approval)
        assertEquals(APPROVED, project(decided + joined + shown + approval.copy(joinAcknowledged = true)).resume)
    }

    @Test
    fun `refusal consumes the presentation and remote reply requires its proposal card`() {
        val refusal = Payload.RefusedByCustomer(6, RefusalReason.OTHER, null, key)
        val proposal = card.copy(forSeq = 6)
        val remote = Payload.ApprovedRemotely("Phone reply", RemoteChannel.CALL, layout, cardHash, key)
        assertEquals(REVIEW_OPTIONS, project(presented + refusal).resume)
        refused(presented + refusal, refusal)
        refused(presented + refusal, approval)
        refused(presented, remote)
        refused(presented, proposal.copy(forSeq = 5))
        refused(presented, proposal.copy(forSeq = 7))
        assertEquals(AWAIT_REMOTE_REPLY, project(presented + proposal).resume)
        assertNull(project(presented + proposal).approvalProvenance)
        refused(presented + proposal, remote.copy(note = " "))
        refused(presented + proposal, remote.copy(cardHash = hash(90)))
        refused(presented + proposal + shown, remote)
        refused(presented + proposal + refusal, remote)
        assertEquals(APPROVED, project(presented + proposal + remote).resume)
        assertEquals(APPROVED, project(presented + proposal + remote + card.copy(forSeq = 8)).resume)
    }

    @Test
    fun `approval projection distinguishes local from remote`() {
        val proposal = card.copy(forSeq = 6)
        val remote = Payload.ApprovedRemotely("Phone reply", RemoteChannel.CALL, layout, cardHash, key)
        val localOrder = project(presented + proposal + approval)
        val remoteOrder = project(presented + proposal + remote)
        assertEquals(localOrder.approvalSeq, remoteOrder.approvalSeq)
        assertEquals(ApprovalProvenance.Local, localOrder.approvalProvenance)
        assertEquals(ApprovalProvenance.Remote(remote.channel, remote.note), remoteOrder.approvalProvenance)
        assertNotEquals(localOrder, remoteOrder)
    }

    @Test
    fun `remote approval projection preserves channel and note`() {
        val proposal = card.copy(forSeq = 6)
        val remote = Payload.ApprovedRemotely("Phone reply", RemoteChannel.CALL, layout, cardHash, key)
        val original = project(presented + proposal + remote)
        assertEquals(ApprovalProvenance.Remote(remote.channel, remote.note), original.approvalProvenance)
        for (channel in RemoteChannel.entries.filter { it != remote.channel }) {
            val changed = project(presented + proposal + remote.copy(channel = channel))
            assertEquals(ApprovalProvenance.Remote(channel, remote.note), changed.approvalProvenance)
            assertNotEquals(original, changed)
        }
        val note = " Customer confirmed by phone\n"
        val changed = project(presented + proposal + remote.copy(note = note))
        assertEquals(ApprovalProvenance.Remote(remote.channel, note), changed.approvalProvenance)
        assertNotEquals(original, changed)
    }

    @Test
    fun `remote approval refuses stale layout and proposal card independently`() {
        val proposal = card.copy(forSeq = 6)
        val remote = Payload.ApprovedRemotely("Phone reply", RemoteChannel.CALL, layout, cardHash, key)
        val current = presented + proposal
        val changed = current + choice.copy(refs = mapOf(BlobRole.LAYOUT to remaining)) +
            shown.copy(chosenLayoutHash = remaining) +
            proposal.copy(forSeq = 9, refs = mapOf(BlobRole.CARD to hash(90)))
        val wrongLayout = remote.copy(chosenLayoutHash = remaining)
        refused(current, wrongLayout)
        markingAllowed(current + wrongLayout, false)
        val staleLayout = remote.copy(cardHash = hash(90))
        refused(changed, staleLayout)
        markingAllowed(changed + staleLayout, false, remaining)
        val staleCard = remote.copy(chosenLayoutHash = remaining)
        refused(changed, staleCard)
        markingAllowed(changed + staleCard, false, remaining)
        val fresh = staleCard.copy(cardHash = hash(90))
        assertEquals(APPROVED, project(changed + fresh).resume)
        markingAllowed(changed + fresh, true, remaining)
    }

    @Test
    fun `replan clears approval provenance for local and remote approvals`() {
        val proposal = card.copy(forSeq = 6)
        val remote = Payload.ApprovedRemotely("Phone reply", RemoteChannel.CALL, layout, cardHash, key)
        val replan = Payload.Replanned(ReplanReason.OPTION_CHANGED, layout, 8, replanRefs)
        val localOrder = project(presented + proposal + approval + replan)
        val remoteOrder = project(presented + proposal + remote + replan)
        assertEquals(localOrder, remoteOrder)
        assertNull(remoteOrder.approvalSeq)
        assertNull(remoteOrder.approvalProvenance)
    }

    @Test
    fun `order revision and replanning invalidate earlier approvals but preserve committed cuts`() {
        val revised = entry.copy(revision = 2, reason = EntryReason.CHANGED)
        assertEquals(COMPUTE_BOARD, project(presented + revised).resume)
        refused(presented, revised.copy(revision = 3))
        refused(presented + revised + board + choice, approval)
        val afterCut = approved + cut
        val replan = Payload.Replanned(ReplanReason.OPTION_CHANGED, remaining, 7, replanRefs)
        refused(afterCut, replan.copy(previousApprovalSeq = 6))
        refused(afterCut, replan.copy(previousLayoutHash = layout))
        val replanned = project(afterCut + replan)
        assertEquals(REVIEW_OPTIONS, replanned.resume)
        assertNull(replanned.approvalSeq)
        assertNull(replanned.layoutHash)
        assertEquals(setOf(front), replanned.piecesDone)
        refused(afterCut + replan, cut)
        refused(afterCut + replan + choice, approval)
        val again = afterCut + replan + choice + shown
        assertEquals(CUTTING, project(again + approval.copy(shownSeq = 11)).resume)
    }

    @Test
    fun `stale plan stays locked through retake until cut result or replan`() {
        val stale = Payload.StalePlanRefused(Um(3001), Um(3000), clothHash, mapOf(BlobRole.CLOTH_NOW to newCloth))
        val retake = capture.copy(phase = CapturePhase.RECHECK)
        val changed = Payload.Replanned(ReplanReason.CLOTH_CHANGED, layout, 7, replanRefs)
        refused(presented, retake)
        refused(approved, stale.copy(plannedClothHash = newCloth))
        refused(approved, stale.copy(residual = Um(3000)))
        val locked = approved + stale
        assertEquals(RETAKE_PHOTO, project(locked).resume)
        refused(locked, cut)
        refused(locked, changed)
        assertEquals(CHECK_RETAKE, project(locked + retake).resume)
        // A match without a cut has no event in v1. Replaying the prefix must not unlock it.
        assertEquals(CHECK_RETAKE, project((locked + retake).toList()).resume)
        refused(locked + retake, cut.copy(pieceIds = emptySet()))
        refused(locked + retake, cut.copy(refs = cut.refs + (BlobRole.RASTER to hash(99))))
        assertEquals(CUTTING, project(locked + retake + cut).resume)
        val replanned = project(locked + retake + changed)
        assertEquals(REVIEW_OPTIONS, replanned.resume)
        assertNull(replanned.approvalSeq)
    }

    @Test
    fun `ordinary cutting recheck holds until real cut or replan without stale refusal`() {
        val recheck = capture.copy(phase = CapturePhase.RECHECK)
        val pending = approved + recheck
        val changed = Payload.Replanned(ReplanReason.OPTION_CHANGED, layout, 7, replanRefs)
        assertEquals(CHECK_RETAKE, project(pending).resume)
        assertEquals(emptySet(), project(pending).piecesDone)
        refused(pending, cut.copy(pieceIds = emptySet()))
        refused(pending, cut.copy(refs = cut.refs + (BlobRole.RASTER to hash(99))))
        assertEquals(CUTTING, project(pending + cut).resume)
        assertEquals(REVIEW_OPTIONS, project(pending + changed).resume)
        val nextRaster = hash(98)
        val second = recheck.copy(refs = recheck.refs + (BlobRole.RASTER to nextRaster))
        refused(pending + second, cut)
        val latestCut = cut.copy(refs = cut.refs + (BlobRole.RASTER to nextRaster))
        assertEquals(CUTTING, project(pending + second + latestCut).resume)
    }

    @Test
    fun `retaking a stale photo does not clear a flaw that still needs replanning`() {
        val stale = Payload.StalePlanRefused(Um(3001), Um(3000), clothHash, mapOf(BlobRole.CLOTH_NOW to newCloth))
        val retake = capture.copy(phase = CapturePhase.RECHECK)
        val flaw = Payload.FlawAdded(
            FlawId("new"), FlawPhase.CUTTING, FlawSource.TAILOR,
            PolygonUm(listOf(PointUm(Um(0), Um(0)), PointUm(Um(1000), Um(0)), PointUm(Um(0), Um(1000)))), null,
        )
        val changed = Payload.Replanned(
            ReplanReason.FLAW_FOUND, layout, 7,
            mapOf(BlobRole.CLOTH to newCloth, BlobRole.BOARD to hash(44)),
        )
        for (locked in listOf(approved + flaw + stale, approved + stale + flaw)) {
            assertEquals(RETAKE_PHOTO, project(locked).resume)
            refused(locked, changed)
            assertEquals(RECHECK_FLAW, project(locked + retake).resume)
            refused(locked + retake, cut)
            assertEquals(REVIEW_OPTIONS, project(locked + retake + changed).resume)
        }
        val lateFlaw = approved + stale + retake + flaw
        assertEquals(RECHECK_FLAW, project(lateFlaw).resume)
        refused(lateFlaw, cut)
        assertEquals(REVIEW_OPTIONS, project(lateFlaw + changed).resume)
        for (ordinary in listOf(approved + retake + flaw, approved + flaw + retake)) {
            assertEquals(RECHECK_FLAW, project(ordinary).resume)
            refused(ordinary, cut)
            assertEquals(REVIEW_OPTIONS, project(ordinary + changed).resume)
        }
        refused(approved + stale + retake, changed.copy(reason = ReplanReason.OPTION_CHANGED))
        refused(approved + stale + retake + retake, changed.copy(reason = ReplanReason.OPTION_CHANGED))
    }

    @Test
    fun `cut progress cannot regress or count a piece twice and terminal orders only issue historical cards`() {
        refused(approved, completion)
        refused(approved, cut.copy(pieceIds = emptySet()))
        refused(approved + cut, cut)
        refused(approved + cut, completion.copy(piecesDone = setOf(PieceId("back"))))
        val done = approved + cut + completion
        refused(done, cut)
        refused(done, completion)
        refused(done, card.copy(forSeq = 9))
        assertEquals(OrderState.DONE, project(done + card).state)
        val stop = Payload.OrderStopped(StopReason.ABANDONED, null, null, key)
        refused(listOf(consent), stop)
        listOf(intake, decided.dropLast(1), decided, approved).forEach { prefix ->
            val stopped = prefix + stop
            assertEquals(OrderState.STOPPED, project(stopped).state)
            assertEquals(CLOSED, project(stopped).resume)
            refused(stopped, stop)
            refused(stopped, choice)
        }
    }

    @Test
    fun `no fit closure needs a current decided board with recorded no fit evidence`() {
        val ready = intake + cloth + entry
        val unresolved = board.copy(asOrdered = VerdictKind.UNRESOLVED, proof = Proof.INCOMPLETE, variantCount = 0)
        val noFit = board.copy(asOrdered = VerdictKind.NO_FIT, proof = Proof.NONE_ANYWHERE)
        val stop = Payload.OrderStopped(StopReason.NO_FIT, basis.copy(proof = Proof.NONE_ANYWHERE), Um(300), key)
        refused(intake, stop)
        refused(ready, stop)
        refused(ready + unresolved, stop)
        refused(decided, stop)
        refused(ready, noFit.copy(proof = Proof.NONE_ON_GRID))
        refused(ready + unresolved, stop.copy(basis = basis.copy(proof = Proof.INCOMPLETE)))
        assertEquals(OrderState.STOPPED, project(ready + noFit + stop).state)
        val revised = entry.copy(revision = 2, reason = EntryReason.CHANGED)
        refused(ready + noFit + revised, stop)
        val flaw = Payload.FlawAdded(
            FlawId("weak"), FlawPhase.INTAKE, FlawSource.TAILOR,
            PolygonUm(listOf(PointUm(Um(0), Um(0)), PointUm(Um(1000), Um(0)), PointUm(Um(0), Um(1000)))), null,
        )
        refused(ready + noFit + flaw, stop)
        val replan = Payload.Replanned(ReplanReason.OPTION_CHANGED, layout, 7, replanRefs)
        val approvedAlternative = ready + listOf(noFit, choice, shown, approval)
        refused(approvedAlternative + replan, stop)
        assertEquals(OrderState.STOPPED, project(approvedAlternative + replan + revised + noFit + stop).state)
    }

    @Test
    fun `new flaws must match phase and do not leave an old approval presentable`() {
        val flaw = Payload.FlawAdded(
            FlawId("weak"), FlawPhase.INTAKE, FlawSource.TAILOR,
            PolygonUm(listOf(PointUm(Um(0), Um(0)), PointUm(Um(1000), Um(0)), PointUm(Um(0), Um(1000)))), null,
        )
        assertEquals(CONFIRM_CLOTH, project(intake + flaw).resume)
        refused(listOf(consent), flaw)
        refused(intake + flaw, flaw)
        refused(intake, flaw.copy(phase = FlawPhase.CUTTING))
        refused(presented + flaw, approval)
        refused(presented + flaw, choice)
        assertEquals(UPDATE_OPTIONS, project(presented + flaw).resume)
        val revised = entry.copy(revision = 2, reason = EntryReason.CHANGED)
        assertEquals(REVIEW_OPTIONS, project(presented + flaw + revised + board).resume)
        refused(approved, flaw)
        val cuttingFlaw = approved + flaw.copy(phase = FlawPhase.CUTTING)
        assertEquals(RECHECK_FLAW, project(cuttingFlaw).resume)
        refused(cuttingFlaw, cut)
        val replan = Payload.Replanned(ReplanReason.FLAW_FOUND, layout, 7, replanRefs)
        assertEquals(REVIEW_OPTIONS, project(cuttingFlaw + replan).resume)
    }

    @Test
    fun `marking selection is absent before approval after layout changes and after close`() {
        val flow = approved + cut + completion
        flow.indices.forEach { index ->
            markingAllowed(flow.take(index + 1), index == 7)
        }
        markingAllowed(emptyList(), false)
        markingAllowed(listOf(capture), false)
        markingAllowed(approved + Payload.OrderStopped(StopReason.ABANDONED, null, null, key), false)
        markingAllowed(approved + card, true)
        val malformed = chain(approved).toMutableList()
        malformed[3] = malformed[3].copy(event = malformed[3].event.copy(seq = 99))
        assertIs<ReplayResult.Rejected>(replayOrder(order, malformed))
        assertIs<ReplayResult.Rejected>(replayOrder(OrderId("other"), chain(approved)))
    }

    @Test
    fun `selection binds exact approval and layout not latest card or unapproved remainder`() {
        val unchangedCut = cut.copy(refs = cut.refs + (BlobRole.LAYOUT to layout))
        val sameLayout = assertIs<ReplayMarkingSelection>(
            project(approved + unchangedCut + card).markingSelection,
        )
        assertEquals(order, sameLayout.orderId)
        assertEquals(JournalHead(9, hash(10)), sameLayout.head)
        assertEquals(JournalHead(7, hash(8)), sameLayout.approval)
        assertEquals(ApprovalProvenance.Local, sameLayout.provenance)
        assertEquals(layout, sameLayout.layoutHash)
        assertEquals(newCloth, sameLayout.clothHash)

        val restored = unchangedCut.copy(pieceIds = setOf(PieceId("back")), maxDeviation = emptyMap())
        assertNull(project(approved + cut + restored).markingSelection)

        val replan = Payload.Replanned(ReplanReason.OPTION_CHANGED, remaining, 7, replanRefs)
        val newChoice = choice.copy(refs = mapOf(BlobRole.LAYOUT to remaining))
        val newShown = shown.copy(chosenLayoutHash = remaining)
        val proposal = card.copy(forSeq = 11)
        val remote = Payload.ApprovedRemotely("Phone reply", RemoteChannel.CALL, remaining, cardHash, key)
        val proposed = approved + cut + replan + newChoice + newShown + proposal
        assertNull(project(proposed).markingSelection)
        val selected = assertIs<ReplayMarkingSelection>(project(proposed + remote).markingSelection)
        assertEquals(JournalHead(13, hash(14)), selected.approval)
        assertEquals(ApprovalProvenance.Remote(remote.channel, remote.note), selected.provenance)
        assertEquals(remaining, selected.layoutHash)
    }

    @Test
    fun `marking selection needs fresh local or remote approval after each replan`() {
        val refusal = Payload.RefusedByCustomer(6, RefusalReason.OTHER, null, key)
        val proposal = card.copy(forSeq = 6)
        val remote = Payload.ApprovedRemotely("Phone reply", RemoteChannel.CALL, layout, cardHash, key)
        markingAllowed(presented + proposal, false)
        markingAllowed(presented + refusal, false)
        markingAllowed(presented + proposal + remote, true)
        val revised = entry.copy(revision = 2, reason = EntryReason.CHANGED)
        markingAllowed(presented + revised, false)
        markingAllowed(presented + revised + board + choice + shown, false)
        markingAllowed(presented + revised + board + choice + shown + approval.copy(shownSeq = 10), true)
        for (reason in ReplanReason.entries) {
            val replan = Payload.Replanned(reason, layout, 7, replanRefs)
            val changed = approved + replan
            markingAllowed(changed, false)
            markingAllowed(changed + choice, false)
            markingAllowed(changed + choice + shown, false)
            markingAllowed(changed + choice + shown + approval, false)
            markingAllowed(changed + choice + shown + approval.copy(shownSeq = 10), true)
            markingAllowed(changed + choice + shown + proposal.copy(forSeq = 10), false)
            markingAllowed(changed + choice + shown + proposal.copy(forSeq = 10) + remote, true)
        }
    }

    @Test
    fun `stale checks rechecks and new flaws block instructions despite historical approval`() {
        val stale = Payload.StalePlanRefused(Um(3001), Um(3000), clothHash, mapOf(BlobRole.CLOTH_NOW to newCloth))
        val retake = capture.copy(phase = CapturePhase.RECHECK)
        val flaw = Payload.FlawAdded(
            FlawId("new"), FlawPhase.CUTTING, FlawSource.TAILOR,
            PolygonUm(listOf(PointUm(Um(0), Um(0)), PointUm(Um(1000), Um(0)), PointUm(Um(0), Um(1000)))), null,
        )
        for (held in listOf(approved + stale, approved + stale + retake, approved + retake, approved + flaw)) {
            markingAllowed(held, false)
            markingAllowed(held + card, false)
        }
        markingAllowed(approved + retake + cut, false)
        markingAllowed(approved + stale + retake + cut, false)
        val unchangedCut = cut.copy(refs = cut.refs + (BlobRole.LAYOUT to layout))
        markingAllowed(approved + retake + unchangedCut, true)
        markingAllowed(approved + stale + retake + unchangedCut, true)
        markingAllowed(approved + flaw + retake, false)
    }

    @Test
    fun `a manual intake confirms the cloth and leads to the same checks as a photo`() {
        assertEquals(ENTER_ORDER, project(listOf(consent, manual)).resume)
        assertEquals(ENTER_ORDER, project(listOf(imported, manual)).resume)
        refused(emptyList(), manual)
        refused(listOf(consent), manual.copy(length = Um(0)))
        refused(listOf(consent), manual.copy(refs = emptyMap()))
        refused(listOf(consent), manual.copy(source = ClothSizeSource.PHOTO_ESTIMATE))
        refused(listOf(consent), manual.copy(source = ClothSizeSource.PHOTO_CORRECTED))
        val scanned = manual.refs + mapOf(BlobRole.STILL to hash(30), BlobRole.SCAN to hash(41))
        for (source in ClothSizeSource.entries) project(listOf(consent, manual.copy(source = source, refs = scanned)))
        project(listOf(consent, manual, entry, board, choice, shown, approval.copy(shownSeq = 5)))
    }

    @Test
    fun `a later manual intake drops the board, the choice and the approval`() {
        val changed = approved + manual.copy(length = Um(900_000))
        val after = project(changed)
        assertEquals(OrderState.READ, after.state)
        assertEquals(ENTER_ORDER, after.resume)
        assertNull(after.layoutHash)
        assertNull(after.boardHash)
        assertNull(after.approvalSeq)
        markingAllowed(changed, false)
        refused(changed, marking)
        refused(changed, choice)
        refused(changed, approval)
        val again = changed + entry.copy(revision = 2, reason = EntryReason.CHANGED) + board + choice + shown
        markingAllowed(again, false)
        refused(again, marking)
        markingAllowed(again + approval.copy(shownSeq = 12), true)
    }

    @Test
    fun `a manual intake cannot replace the cloth once a piece is cut or a check is open`() {
        val flaw = Payload.FlawAdded(
            FlawId("new"), FlawPhase.CUTTING, FlawSource.TAILOR,
            PolygonUm(listOf(PointUm(Um(0), Um(0)), PointUm(Um(1000), Um(0)), PointUm(Um(0), Um(1000)))), null,
        )
        refused(approved + cut, manual)
        refused(approved + capture.copy(phase = CapturePhase.RECHECK), manual)
        refused(approved + flaw, manual)
        refused(approved + cut + completion, manual)
    }

    @Test
    fun `marking is recorded only under a standing approval and is not a cut`() {
        refused(decided, marking)
        refused(presented, marking)
        refused(approved, marking.copy(step = -1))
        val marked = project(approved + marking + marking.copy(step = 9, finished = true))
        assertEquals(APPROVED, marked.resume)
        assertEquals(emptySet(), marked.piecesDone)
        refused(approved + marking, completion)
        refused(approved + cut, marking)
    }

    @Test
    fun `a checked cut keeps the approval and counts each piece once`() {
        val after = project(approved + checked)
        assertEquals(setOf(front), after.piecesDone)
        assertEquals(ResumeStep.CUTTING, after.resume)
        markingAllowed(approved + checked, true)
        project(approved + checked + marking + completion)
        project(approved + marking + checked + checked.copy(pieceIds = setOf(PieceId("back"))))
        refused(presented, checked)
        refused(approved, checked.copy(pieceIds = emptySet()))
        refused(approved, checked.copy(refs = emptyMap()))
        refused(approved, checked.copy(source = ClothSizeSource.PHOTO_ESTIMATE))
        refused(approved, checked.copy(maxDeviation = mapOf(PieceId("back") to Um(1))))
        refused(approved, checked.copy(maxDeviation = mapOf(front to Um(-1))))
        refused(approved + checked, checked)
        refused(approved + checked, manual)
        refused(approved + cut, checked.copy(pieceIds = setOf(PieceId("back"))))
        refused(approved + capture.copy(phase = CapturePhase.RECHECK), checked)
    }

    @Test
    fun `a remnant drops the approval, keeps the cuts and leads to a new approval`() {
        val left = approved + remnant
        val after = project(left)
        assertEquals(OrderState.READ, after.state)
        assertEquals(ENTER_ORDER, after.resume)
        assertEquals(setOf(front), after.piecesDone)
        assertEquals(newCloth, after.clothHash)
        assertNull(after.approvalSeq)
        assertNull(after.layoutHash)
        for (stopped in listOf(marking, checked, remnant, approval, manual, choice)) refused(left, stopped)
        val again = entry.copy(revision = 2, reason = EntryReason.CHANGED, done = setOf(front))
        refused(left, again.copy(done = emptySet()))
        // Another cloth cannot slip in, and sizes that were never planned can still change.
        refused(left, cloth)
        project(left + again + again.copy(revision = 3) + board)
        val planned = left + again + board + choice + shown
        markingAllowed(planned, false)
        markingAllowed(planned + approval.copy(shownSeq = 12), true)
    }

    @Test
    fun `a photo that disputes the plan stops marking until a photo or a new plan answers it`() {
        val open = approved + disputed
        val shots = mapOf(BlobRole.CLOTH to newCloth, BlobRole.STILL to hash(71), BlobRole.SCAN to hash(72))
        for (stopped in listOf(marking, completion, manual, checked, remnant)) refused(open, stopped)
        markingAllowed(open, false)
        project(open + disputed)
        markingAllowed(open + checked.copy(source = ClothSizeSource.PHOTO_ESTIMATE, refs = shots), true)
        project(open + remnant.copy(source = ClothSizeSource.PHOTO_ESTIMATE, refs = shots))
        refused(presented, disputed)
        refused(approved, disputed.copy(claimed = emptySet()))
    }

    @Test
    fun `a spoiled piece is not done, and its cloth stays cut`() {
        val spoiled = remnant.copy(pieceIds = emptySet(), maxDeviation = emptyMap())
        assertEquals(emptySet(), project(approved + spoiled).piecesDone)
        refused(approved + spoiled, manual)
        project(approved + spoiled + entry.copy(revision = 2, reason = EntryReason.CHANGED))
    }

    @Test
    fun `an import can only open an order and never carries an approval`() {
        assertEquals(CAPTURE_INTAKE, project(listOf(imported)).resume)
        assertNull(project(listOf(imported.copy(approvedMs = 5))).approvalSeq)
        refused(listOf(consent), imported)
        refused(listOf(imported), imported)
        refused(listOf(imported), marking)
        refused(emptyList(), imported.copy(refs = emptyMap()))
    }

    private fun markingAllowed(payloads: List<Payload>, expected: Boolean, expectedLayout: Sha256 = layout) {
        val replay = replayOrder(order, chain(payloads))
        val selection = (replay as? ReplayResult.Projected)?.order?.markingSelection
        assertEquals(if (expected) expectedLayout else null, selection?.layoutHash, "Selection for $payloads")
    }

    private fun project(payloads: List<Payload>) =
        assertIs<ReplayResult.Projected>(replayOrder(order, chain(payloads))).order

    private fun refused(prefix: List<Payload>, suffix: Payload) {
        val result = assertIs<ReplayResult.Rejected>(
            replayOrder(order, chain(prefix + suffix)), "$suffix after $prefix",
        )
        assertEquals(prefix.size, result.seq)
    }

    private fun chain(payloads: List<Payload>): List<ReplayInput> = payloads.mapIndexed { seq, payload ->
        val type = when (payload) {
            is Payload.ConsentTicked -> CONSENT_TICKED
            is Payload.IntakeCaptured -> INTAKE_CAPTURED
            is Payload.FlawAdded -> FLAW_ADDED
            is Payload.ClothConfirmed -> CLOTH_CONFIRMED
            is Payload.OrderEntered -> ORDER_ENTERED
            is Payload.BoardComputed -> BOARD_COMPUTED
            is Payload.OptionChosen -> OPTION_CHOSEN
            is Payload.ApprovalShown -> APPROVAL_SHOWN
            is Payload.Approved -> EventType.APPROVED
            is Payload.RefusedByCustomer -> REFUSED
            is Payload.ApprovedRemotely -> APPROVED_REMOTELY
            is Payload.CardIssued -> CARD_ISSUED
            is Payload.CutRecorded -> CUT_RECORDED
            is Payload.Replanned -> REPLANNED
            is Payload.StalePlanRefused -> STALE_PLAN_REFUSED
            is Payload.OrderCompleted -> ORDER_COMPLETED
            is Payload.OrderStopped -> ORDER_STOPPED
            is Payload.ManualIntake -> EventType.MANUAL_INTAKE
            is Payload.MarkingProgressed -> EventType.MARKING_PROGRESSED
            is Payload.CutChecked -> EventType.CUT_CHECKED
            is Payload.CutDisputed -> EventType.CUT_DISPUTED
            is Payload.RemnantIntake -> EventType.REMNANT_INTAKE
            is Payload.OrderImported -> EventType.ORDER_IMPORTED
        }
        // Test placeholders model opaque identifiers only. They are not canonical hashes or verified signatures.
        val event = OrderEvent(
            order, seq, type, Instant.fromEpochMilliseconds(1000L - seq), hash(50 + seq), hash(seq), hash(seq + 1),
            payload.keyLevel?.let { KeyId("0000000000000001") }, payload.keyLevel?.let { Bytes(byteArrayOf(0)) },
            payload.refs.toMap(),
        )
        ReplayInput(event, payload)
    }

    private val order = OrderId("fixture")
    private val front = PieceId("front")
    private val key = KeyLevel.TRUSTED_ENVIRONMENT
    private val raster = hash(21)
    private val clothHash = hash(22)
    private val newCloth = hash(23)
    private val layout = hash(24)
    private val remaining = hash(25)
    private val image = hash(26)
    private val cardHash = hash(27)
    private val basis = StatedBasis(
        Um(5000), setOf(Turn.DEG_0), Um(6000), Um(3000), Proof.SAFE_LAYOUT, 0, FoldScheme.FLAT, Um(800),
        CaptureMode.MANUAL, false, true,
    )
    private val consent = Payload.ConsentTicked(1, "en", 12, mapOf(BlobRole.NOTICE to hash(28)))
    private val capture = Payload.IntakeCaptured(
        CapturePhase.INTAKE, CaptureId("capture"), CaptureMode.MANUAL,
        SurveyId("survey"), Um(500), Um(6000), true, false, 500, emptyList(), emptyList(), hash(29),
        mapOf(BlobRole.STILL to hash(30), BlobRole.RASTER to raster),
    )
    private val cloth = Payload.ClothConfirmed(
        CaptureMode.MANUAL, 0, false, RepeatKind.NONE, mapOf(BlobRole.CLOTH to clothHash),
    )
    private val options = EnteredOptions(
        Um(100000), emptyList(), emptySet(), emptySet(), setOf(FoldScheme.FLAT), false, CurveMode.ENVELOPE, emptySet(),
        emptyList(),
    )
    private val entry = Payload.OrderEntered(
        1, EntryReason.INITIAL, "blouse", mapOf("B" to Um(920000)), options, emptyMap(), emptySet(),
    )
    private val board = Payload.BoardComputed(
        VerdictKind.FITS, Proof.SAFE_LAYOUT, 1, "1", hash(31),
        mapOf(BlobRole.CLOTH to clothHash, BlobRole.PIECES to hash(32), BlobRole.BOARD to hash(33)),
    )
    private val choice = Payload.OptionChosen(
        VariantId("as_ordered"), VerdictKind.FITS, null, Um(900), basis, null, mapOf(BlobRole.LAYOUT to layout),
    )
    private val shown = Payload.ApprovalShown(layout, "en", mapOf(BlobRole.IMAGE to image))
    private val approval = Payload.Approved(6, image, layout, ApproverMethod.TAP, false, null, key)
    private val card = Payload.CardIssued(7, "Shop", "Order 42", mapOf(BlobRole.CARD to cardHash))
    private val cut = Payload.CutRecorded(
        setOf(front), false, VecUm(Um(0), Um(0)), 0, mapOf(front to Um(0)),
        mapOf(BlobRole.RASTER to raster, BlobRole.CLOTH to newCloth, BlobRole.LAYOUT to remaining),
    )
    private val manual = Payload.ManualIntake(
        ClothSizeSource.TAPE, Um(1_800_000), Um(1_300_000), mapOf(BlobRole.CLOTH to clothHash),
    )
    private val marking = Payload.MarkingProgressed(0, finished = false)
    private val checked = Payload.CutChecked(
        setOf(front), ClothSizeSource.TAPE, emptyMap(), mapOf(BlobRole.CLOTH to newCloth),
    )
    private val disputed = Payload.CutDisputed(
        setOf(front), mapOf(BlobRole.STILL to hash(71), BlobRole.SCAN to hash(72)),
    )
    private val remnant = Payload.RemnantIntake(
        setOf(front), ClothSizeSource.TAPE, mapOf(front to Um(0)), mapOf(BlobRole.CLOTH to newCloth),
    )
    private val imported = Payload.OrderImported(1, null, null, false, mapOf(BlobRole.IMPORTED to hash(42)))
    private val replanRefs = mapOf(BlobRole.CLOTH to newCloth, BlobRole.BOARD to hash(44))
    private val completion = Payload.OrderCompleted(setOf(front), null, key)
    private val intake = listOf(consent, capture)
    private val decided = intake + listOf(cloth, entry, board)
    private val presented = decided + listOf(choice, shown)
    private val approved = presented + approval

    private fun hash(i: Int) = Sha256(i.toString(16).padStart(64, '0'))
}
