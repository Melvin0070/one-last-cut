package com.onelastcut.app

import com.onelastcut.core.model.Appended
import com.onelastcut.core.model.ApproverMethod
import com.onelastcut.core.model.BlobRole
import com.onelastcut.core.model.BlobSource
import com.onelastcut.core.model.Bytes
import com.onelastcut.core.model.CaptureConfig
import com.onelastcut.core.model.CaptureMode
import com.onelastcut.core.model.CapturePhase
import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.DraftResult
import com.onelastcut.core.model.EnteredNudge
import com.onelastcut.core.model.EnteredOptions
import com.onelastcut.core.model.EntryReason
import com.onelastcut.core.model.EventDraft
import com.onelastcut.core.model.EventType
import com.onelastcut.core.model.GateState
import com.onelastcut.core.model.Layout
import com.onelastcut.core.model.LogEntry
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.OrderEvent
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.OrderOptions
import com.onelastcut.core.model.Payload
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.ReadEdit
import com.onelastcut.core.model.ReadHints
import com.onelastcut.core.model.RectifiedPlan
import com.onelastcut.core.model.RefusalReason
import com.onelastcut.core.model.Refused
import com.onelastcut.core.model.RepeatKind
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.StaleResult
import com.onelastcut.core.model.StatedBasis
import com.onelastcut.core.model.Still
import com.onelastcut.core.model.StopReason
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VariantId
import com.onelastcut.core.model.VecUm
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.model.VerdictKind
import com.onelastcut.core.model.fakes.FAKE_SHOP
import java.util.Locale
import kotlin.math.roundToLong
import kotlin.time.Clock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.last

enum class WalkStep {
    CONSENT,
    CAPTURE,
    READ,
    ENTER_ORDER,
    DECIDE,
    APPROVE,
    CUSTOMER_RESPONSE,
    NO_APPROVABLE_OPTION,
    CUT,
    FINISH,
}

internal enum class WalkReply { CONTINUE, REFUSE }

/**
 * Exercises the app routes against canned inputs. It does not authorize real marking or cutting.
 */
class OrderWalk(private val graph: AppGraph, private val clock: Clock = Clock.System) {
    private val opened = MutableStateFlow<OrderId?>(null)

    /** Null until the customer's consent opens the order. */
    val orderId: StateFlow<OrderId?> = opened

    /** Suspends in [awaitGo] before each step. */
    suspend fun run(awaitGo: suspend (WalkStep) -> Unit) = runInteractive {
        awaitGo(it)
        WalkReply.CONTINUE
    }

    internal suspend fun runInteractive(awaitReply: suspend (WalkStep) -> WalkReply) {
        suspend fun awaitGo(step: WalkStep) {
            awaitReply(step)
        }
        graph.orders.recover()
        graph.runLog.record(LogEntry.BackendSelfTest(clock.now(), null, null, graph.models.selfTest()))

        awaitGo(WalkStep.CONSENT)
        val consent = Payload.ConsentTicked(1, "en-IN", retentionMonths = 12)
        val notice = mapOf(BlobRole.NOTICE to BlobSource.InMemory(Bytes("Canned notice".toByteArray())))
        opened.value = graph.orders.open(EventDraft(EventType.CONSENT_TICKED, clock.now(), consent, notice))

        val (still, plan) = photograph(WalkStep.CAPTURE, ::awaitGo)
        append(EventType.INTAKE_CAPTURED, intake(still, plan))

        awaitGo(WalkStep.READ)
        val cloth = read(plan, previous = null)
        val partial = orderPartial(still, plan, cloth)
        append(
            EventType.CLOTH_CONFIRMED,
            Payload.ClothConfirmed(cloth.captureMode, cloth.corrections, partial, cloth.repeat.kind()),
        )

        awaitGo(WalkStep.ENTER_ORDER)
        val order = graph.order
        val pieces = when (val draft = graph.drafter.draft(order)) {
            is DraftResult.Drafted -> draft.pieces
            is DraftResult.Invalid -> error("The bundled order no longer drafts: ${draft.errors}")
        }
        append(EventType.ORDER_ENTERED, entered(order))

        awaitGo(WalkStep.DECIDE)
        val board = graph.planner.board(cloth, order, plan.baseGuard).last()
        append(
            EventType.BOARD_COMPUTED,
            Payload.BoardComputed(
                board.asOrdered.kind(), board.asOrdered.basis.proof, board.variants.size, graph.plannerVersion,
            ),
        )

        val candidate = board.variants.firstOrNull { it.verdict is Verdict.Fits && it.variant.join == null }
        if (candidate == null) {
            awaitGo(WalkStep.NO_APPROVABLE_OPTION)
            return
        }
        val fit = candidate.verdict as Verdict.Fits
        while (true) {
            awaitGo(WalkStep.APPROVE)
            val (shown, layoutHash) = showApproval(candidate.variant.id, fit, plan, cloth, partial)
            if (awaitReply(WalkStep.CUSTOMER_RESPONSE) == WalkReply.REFUSE) {
                append(EventType.REFUSED, Payload.RefusedByCustomer(shown.event.seq, RefusalReason.OTHER, null))
                continue
            }
            val approved = append(
                EventType.APPROVED,
                Payload.Approved(
                    shown.event.seq, shown.refs.getValue(BlobRole.IMAGE),
                    layoutHash, ApproverMethod.TAP, false, note = null,
                ),
            )
            issueCard(approved.event)
            break
        }

        // Resolve the second fixture photo before simulated marking, so a refusal has no cut side effects.
        // This sequence supplies neither post-cut evidence nor authorization for a real cut.
        val (_, recheck) = photograph(WalkStep.CUT, ::awaitGo)
        val marking = graph.guidance.marking(cloth, fit.layout, pieces)
        marking.steps.forEach { graph.speaker.say(it.text, Locale.ENGLISH) }
        graph.cutLines.use(graph.piecesFor(order, candidate.variant))
        val after = read(recheck, previous = cloth, planned = fit.layout)
        val cuts = graph.cutVerifier.check(fit.layout, cloth, after)
        val cutIds = cuts.map { it.pieceId }.toSet()
        // The stale check wants the plan's outline minus the pieces cut (capture and measurement, section 9).
        val expected = cloth.copy(
            holes = cloth.holes +
                fit.layout.placements.filter { it.pieceId in cutIds }.mapNotNull { graph.cutLines.hole(it, cloth) },
        )
        val stale = graph.staleCheck.compare(expected, after, plan.baseGuard)
        check(stale is StaleResult.Same) { "The canned cloth does not move" }
        append(
            EventType.CUT_RECORDED,
            Payload.CutRecorded(
                pieceIds = cuts.map { it.pieceId }.toSet(),
                slid = false,
                slide = VecUm(Um(0), Um(0)),
                rotMicroDeg = 0,
                maxDeviation = cuts.associate { it.pieceId to maxOf(it.maxInward.value, it.maxOutward.value).um() },
            ),
        )

        awaitGo(WalkStep.FINISH)
        append(EventType.ORDER_COMPLETED, Payload.OrderCompleted(pieces.map { it.id }.toSet(), null))
    }

    private suspend fun showApproval(
        variantId: VariantId,
        fit: Verdict.Fits,
        plan: RectifiedPlan,
        cloth: ClothRecord,
        partial: Boolean,
    ): Pair<Appended, Sha256> {
        val chosen = append(
            EventType.OPTION_CHOSEN,
            Payload.OptionChosen(
                variantId, VerdictKind.FITS, null, fit.minClearance, statedBasis(fit, plan, cloth, partial), null,
            ),
            docs = mapOf(BlobRole.LAYOUT to BlobSource.InMemory(Bytes(fit.layout.toString().toByteArray()))),
        )
        val layoutHash = chosen.refs.getValue(BlobRole.LAYOUT)
        val preview = graph.previews.render(plan, fit.layout)
        return append(
            EventType.APPROVAL_SHOWN,
            Payload.ApprovalShown(layoutHash, "en-IN"),
            docs = mapOf(BlobRole.IMAGE to BlobSource.OnDisk(preview.onCloth)),
        ) to layoutHash
    }

    /** Nothing is drawn: T-606 renders the card and its PDF with the document's hash in the QR. */
    private suspend fun issueCard(approval: OrderEvent) {
        val card = graph.orders.cardDoc(approval.orderId, approval.seq)
        val order = graph.orders.order(approval.orderId).first()
        val issued = append(
            EventType.CARD_ISSUED,
            Payload.CardIssued(approval.seq, FAKE_SHOP, order.label ?: "Order ${order.orderNo}"),
        )
        check(issued.refs[BlobRole.CARD] == card.hash) { "The store issued a different card" }
    }

    suspend fun stop() {
        append(EventType.ORDER_STOPPED, Payload.OrderStopped(StopReason.TAILOR_STOPPED, null, null))
    }

    private suspend fun append(type: EventType, payload: Payload, docs: Map<String, BlobSource> = emptyMap()) =
        graph.orders.append(checkNotNull(opened.value), EventDraft(type, clock.now(), payload, docs))

    private suspend fun photograph(step: WalkStep, awaitGo: suspend (WalkStep) -> Unit): Pair<Still, RectifiedPlan> {
        val orderId = checkNotNull(opened.value)
        var attempt = 0
        while (true) {
            awaitGo(step)
            val still = capture(orderId, ++attempt) ?: continue
            val result = graph.rectifier.rectify(still, graph.survey)
            val plan = result as? RectifiedPlan
            graph.runLog.record(
                LogEntry.Rectify(
                    clock.now(), orderId, still.meta.captureId, plan?.audit,
                    // Refused rectification has no guard. The non-null field is unused without a plan.
                    plan?.baseGuard ?: Mm(0.0), plan?.partial ?: (still.partial != null), result as? Refused,
                ),
            )
            if (plan != null) return still to plan
        }
    }

    private suspend fun capture(orderId: OrderId, attempt: Int): Still? {
        graph.capture.start(CaptureConfig.Full)
        val result = try {
            graph.capture.capture()
        } finally {
            graph.capture.stop()
        }
        val still = result as? Still
        graph.runLog.record(
            LogEntry.CaptureGate(
                clock.now(), orderId, still?.meta?.captureId,
                // A refusal carries no shutter snapshot. Do not substitute readings from the canned success.
                still?.meta?.gatesAtShutter ?: GateState(emptyList(), emptySet(), ready = false),
                result as? Refused, attempt, autoShutterMs = null,
            ),
        )
        return still
    }

    private suspend fun read(plan: RectifiedPlan, previous: ClothRecord?, planned: Layout? = null): ClothRecord {
        val hints = ReadHints(CaptureMode.AI, previous, matPresent = true, plannedLayout = planned)
        val session = graph.readers.getValue(CaptureMode.AI).open(plan, hints)
        return try {
            val read = session.result.value as ClothRecord
            // A plain cloth has no border band to confirm.
            val border = read.borders.firstOrNull() ?: return read
            session.apply(ReadEdit.ConfirmBorder(border.edge, border.width)) as ClothRecord
        } finally {
            session.close()
        }
    }

    private fun intake(still: Still, plan: RectifiedPlan) = Payload.IntakeCaptured(
        phase = CapturePhase.INTAKE,
        captureId = still.meta.captureId,
        captureMode = CaptureMode.AI,
        surveyId = plan.surveyId,
        mmPerPx = plan.mmPerPx.um(),
        baseGuard = plan.baseGuard.um(),
        accuracyMeasured = plan.accuracyMeasured,
        partial = plan.partial || still.partial != null,
        rmsPxMilli = (plan.audit.rmsPx * 1000).toInt(),
        sizeErrPpm = plan.audit.perTag.map { tag -> (tag.edgeErrorPercent.max() * 10_000).toInt() },
        posErr = plan.audit.perTag.mapNotNull { it.centreErrorMm?.um() },
    )

    private fun entered(order: Order) = Payload.OrderEntered(
        revision = 1,
        reason = EntryReason.INITIAL,
        templateId = order.templateId,
        measurements = order.measurements.mapValues { it.value.um() },
        options = order.options.entered(),
        allowances = order.allowances.byClass.mapValues { it.value.um() },
        done = order.done,
    )

    internal fun OrderOptions.entered() = EnteredOptions(
        sleeveLength = sleeveLength.um(),
        acceptableSleeveLengths = acceptableSleeveLengths.map { it.um() },
        borderEdges = borderEdges,
        optionalPieces = optionalPieces,
        foldSchemes = foldSchemes,
        boxMode = boxMode,
        curveMode = curveMode,
        allowedJoins = allowedJoins,
        nudges = nudges.map { EnteredNudge(it.pieceId, it.pointId, VecUm(it.by.dx.um(), it.by.dy.um())) },
    )

    private fun statedBasis(fit: Verdict.Fits, plan: RectifiedPlan, cloth: ClothRecord, partial: Boolean) = StatedBasis(
        grid = fit.basis.grid,
        turns = fit.basis.turns,
        guard = fit.basis.guard,
        pieceGap = fit.basis.pieceGap,
        proof = Proof.SAFE_LAYOUT,
        joinsTried = fit.basis.joinsTried,
        foldScheme = fit.scheme,
        residualRms = (plan.audit.rmsPx * plan.mmPerPx).um(),
        captureMode = cloth.captureMode,
        partial = partial,
        accuracyMeasured = plan.accuracyMeasured,
    )

    private fun Verdict.kind() = when (this) {
        is Verdict.Fits -> VerdictKind.FITS
        is Verdict.FitsWithJoin -> VerdictKind.FITS_WITH_JOIN
        is Verdict.Tight -> VerdictKind.TIGHT
        is Verdict.NoFit -> VerdictKind.NO_FIT
        is Verdict.Unresolved -> VerdictKind.UNRESOLVED
    }

    private fun PrintRepeat.kind() = when (this) {
        is PrintRepeat.Regular -> RepeatKind.REGULAR
        PrintRepeat.Irregular -> RepeatKind.IRREGULAR
        PrintRepeat.None -> RepeatKind.NONE
    }

    private fun Mm.um() = value.um()
    private fun Double.um() = Um((this * 1000).roundToLong())
}

/**
 * US-107: an order is partial when any stage says so. The tailor's declaration on the still, the rectified plan and
 * the cloth reading can each only add the flag, so it is never dropped between capture, verdict and approval card.
 */
internal fun orderPartial(still: Still, plan: RectifiedPlan, cloth: ClothRecord): Boolean =
    still.partial != null || plan.partial || cloth.partial
