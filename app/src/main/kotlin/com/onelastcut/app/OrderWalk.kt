package com.onelastcut.app

import com.onelastcut.core.model.ApproverMethod
import com.onelastcut.core.model.BlobRole
import com.onelastcut.core.model.BlobSource
import com.onelastcut.core.model.Bytes
import com.onelastcut.core.model.CaptureConfig
import com.onelastcut.core.model.CaptureMode
import com.onelastcut.core.model.CapturePhase
import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.DraftResult
import com.onelastcut.core.model.EnteredOptions
import com.onelastcut.core.model.EntryReason
import com.onelastcut.core.model.EventDraft
import com.onelastcut.core.model.EventType
import com.onelastcut.core.model.FileRef
import com.onelastcut.core.model.KeyLevel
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
import com.onelastcut.core.model.RepeatKind
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.StaleResult
import com.onelastcut.core.model.StatedBasis
import com.onelastcut.core.model.Still
import com.onelastcut.core.model.StopReason
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VecUm
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.model.VerdictKind
import com.onelastcut.core.model.fakes.Canned
import com.onelastcut.core.model.fakes.FAKE_SHOP
import java.util.Locale
import kotlin.math.roundToLong
import kotlin.time.Clock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.last

enum class WalkStep { CONSENT, CAPTURE, READ, ENTER_ORDER, DECIDE, APPROVE, CUT, FINISH }

/**
 * Takes one canned order through every state using only the interfaces in [AppGraph], to prove the modules meet.
 * T-701 replaces this and its screen with the real navigation.
 */
class OrderWalk(private val graph: AppGraph, private val clock: Clock = Clock.System) {
    private val opened = MutableStateFlow<OrderId?>(null)

    /** Null until the customer's consent opens the order. */
    val orderId: StateFlow<OrderId?> = opened

    /** Suspends in [awaitGo] before each step. */
    suspend fun run(awaitGo: suspend (WalkStep) -> Unit) {
        graph.orders.recover()
        graph.runLog.record(LogEntry.BackendSelfTest(clock.now(), null, null, graph.models.selfTest()))

        awaitGo(WalkStep.CONSENT)
        val consent = Payload.ConsentTicked(1, noticeTextHash, "en-IN", retentionMonths = 12)
        opened.value = graph.orders.open(EventDraft(EventType.CONSENT_TICKED, clock.now(), consent))

        awaitGo(WalkStep.CAPTURE)
        val (still, plan) = photograph()
        append(EventType.INTAKE_CAPTURED, intake(still, plan))

        awaitGo(WalkStep.READ)
        val cloth = read(plan, previous = null)
        append(
            EventType.CLOTH_CONFIRMED,
            Payload.ClothConfirmed(cloth.captureMode, cloth.corrections, cloth.partial, cloth.repeat.kind()),
        )

        awaitGo(WalkStep.ENTER_ORDER)
        val order = Canned.order
        val pieces = (graph.drafter.draft(order) as DraftResult.Drafted).pieces
        append(EventType.ORDER_ENTERED, entered(order))

        awaitGo(WalkStep.DECIDE)
        val board = graph.planner.board(cloth, order, plan.baseGuard).last()
        append(
            EventType.BOARD_COMPUTED,
            Payload.BoardComputed(
                board.asOrdered.kind(), board.asOrdered.basis.proof, board.variants.size, "fake",
            ),
        )

        awaitGo(WalkStep.APPROVE)
        val (variant, verdict) = board.variants.first { it.verdict is Verdict.Fits }
        val fit = verdict as Verdict.Fits
        val chosen = append(
            EventType.OPTION_CHOSEN,
            Payload.OptionChosen(
                variant.id, VerdictKind.FITS, null, fit.minClearance, statedBasis(fit, plan, cloth), null,
            ),
            docs = mapOf(BlobRole.LAYOUT to BlobSource.InMemory(Bytes(fit.layout.toString().toByteArray()))),
        )
        val layoutHash = chosen.refs.getValue(BlobRole.LAYOUT)
        val preview = graph.previews.render(plan, fit.layout)
        val shown = append(
            EventType.APPROVAL_SHOWN,
            Payload.ApprovalShown(layoutHash, "en-IN"),
            docs = mapOf(BlobRole.IMAGE to BlobSource.OnDisk(preview.onCloth)),
        )
        val approved = append(
            EventType.APPROVED,
            Payload.Approved(
                shown.event.seq, shown.refs.getValue(BlobRole.IMAGE), layoutHash, ApproverMethod.TAP, false,
                KeyLevel.NONE, null,
            ),
        )
        issueCard(approved.event)

        awaitGo(WalkStep.CUT)
        val marking = graph.guidance.marking(cloth, fit.layout, pieces)
        marking.steps.forEach { graph.speaker.say(it.text, Locale.ENGLISH) }
        val after = read(photograph().second, previous = cloth)
        val stale = graph.staleCheck.compare(cloth, after, plan.baseGuard)
        check(stale is StaleResult.Same) { "The canned cloth does not move" }
        val cuts = graph.cutVerifier.check(fit.layout, cloth, after)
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

    /** Nothing is drawn: T-606 renders the card and its PDF with the document's hash in the QR. */
    private suspend fun issueCard(approval: OrderEvent) {
        graph.orders.cardDoc(approval.orderId, approval.seq)
        val order = graph.orders.order(approval.orderId).first()
        append(
            EventType.CARD_ISSUED,
            Payload.CardIssued(approval.seq, FAKE_SHOP, order.label ?: "Order ${order.orderNo}"),
            docs = mapOf(
                BlobRole.PNG to BlobSource.OnDisk(FileRef("fakes/card.png")),
                BlobRole.PDF to BlobSource.OnDisk(FileRef("fakes/card.pdf")),
            ),
        )
    }

    suspend fun stop() {
        append(EventType.ORDER_STOPPED, Payload.OrderStopped(StopReason.TAILOR_STOPPED, null, null))
    }

    private suspend fun append(type: EventType, payload: Payload, docs: Map<String, BlobSource> = emptyMap()) =
        graph.orders.append(checkNotNull(opened.value), EventDraft(type, clock.now(), payload, docs))

    private suspend fun photograph(): Pair<Still, RectifiedPlan> {
        graph.capture.start(CaptureConfig.Full)
        val still = try {
            graph.capture.capture() as Still
        } finally {
            graph.capture.stop()
        }
        return still to graph.rectifier.rectify(still, graph.survey) as RectifiedPlan
    }

    private suspend fun read(plan: RectifiedPlan, previous: ClothRecord?): ClothRecord {
        val hints = ReadHints(CaptureMode.AI, previous, matPresent = true, plannedLayout = null)
        val session = graph.readers.getValue(CaptureMode.AI).open(plan, hints)
        return try {
            val border = (session.result.value as ClothRecord).borders.first()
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
        partial = plan.partial,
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

    private fun OrderOptions.entered() = EnteredOptions(
        sleeveLength = sleeveLength.um(),
        acceptableSleeveLengths = acceptableSleeveLengths.map { it.um() },
        borderEdges = borderEdges,
        optionalPieces = optionalPieces,
        foldSchemes = foldSchemes,
        boxMode = boxMode,
        curveMode = curveMode,
        allowedJoins = allowedJoins,
        nudges = emptyList(),
    )

    private fun statedBasis(fit: Verdict.Fits, plan: RectifiedPlan, cloth: ClothRecord) = StatedBasis(
        grid = fit.basis.grid,
        turns = fit.basis.turns,
        guard = fit.basis.guard,
        pieceGap = fit.basis.pieceGap,
        proof = Proof.SAFE_LAYOUT,
        joinsTried = fit.basis.joinsTried,
        foldScheme = fit.scheme,
        residualRms = (plan.audit.rmsPx * plan.mmPerPx).um(),
        captureMode = cloth.captureMode,
        partial = plan.partial,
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

    // The contract does not yet say who hashes the notice text.
    private val noticeTextHash = Sha256("0".repeat(64))
}
