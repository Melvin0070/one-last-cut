package com.onelastcut.app

import android.app.Application
import android.content.Context
import com.onelastcut.core.model.ApproverMethod
import com.onelastcut.core.model.BlobRole
import com.onelastcut.core.model.BlobSource
import com.onelastcut.core.model.Bytes
import com.onelastcut.core.model.CaptureMode
import com.onelastcut.core.model.ChainStatus
import com.onelastcut.core.model.ClothSizeOutcome
import com.onelastcut.core.model.ClothSizeSource
import com.onelastcut.core.model.EnteredOptions
import com.onelastcut.core.model.EntryReason
import com.onelastcut.core.model.EventDraft
import com.onelastcut.core.model.EventType
import com.onelastcut.core.model.FlawId
import com.onelastcut.core.model.FlawPhase
import com.onelastcut.core.model.FlawSource
import com.onelastcut.core.model.KeyLevel
import com.onelastcut.core.model.LogEntry
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.OrderSummary
import com.onelastcut.core.model.Payload
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.RefusalReason
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.StageTime
import com.onelastcut.core.model.StaleResult
import com.onelastcut.core.model.StatedBasis
import com.onelastcut.core.model.StoredDoc
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VariantId
import com.onelastcut.core.model.VerdictKind
import com.onelastcut.orders.ApprovalCheck
import com.onelastcut.orders.DurableRunLog
import com.onelastcut.orders.RecordedEvent
import com.onelastcut.orders.RoomOrderStore
import com.onelastcut.orders.SigningKey
import com.onelastcut.orders.canonicalDocument
import com.onelastcut.orders.openOrderStore
import com.onelastcut.orders.openRunLog
import com.onelastcut.vision.reading.MobileSamCall
import java.io.File
import java.math.BigDecimal
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToLong
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Builds the next event from those already recorded. */
private typealias OrderStep = (List<RecordedEvent>) -> EventDraft

/** An order whose record could not be read. [saved] is true for a file from before the order store, which is kept. */
internal data class UnreadableOrder(val id: String, val reference: String, val saved: Boolean)

internal class StudioOrders(
    val tickets: List<LiveTicket>,
    val unreadable: List<UnreadableOrder>,
    /** Unfinished orders moved in this load whose earlier approval has to be given again. */
    val approvalsToRepeat: Int,
)

/** What the customer was asked to agree to, exactly as shown. */
internal class StudioNotice(val locale: String, val text: String, val retentionMonths: Int)

/**
 * The studio's orders on the hash-chained store (decision 0026). A [LiveTicket] is a view of the events: [save] writes
 * the events that lead to it and [load] rebuilds it from them. A draft holds typed but unconfirmed input. It can move
 * an order back to an earlier step, never forward, so it cannot stand in for a choice or an approval.
 */
internal class StudioStore(
    private val store: RoomOrderStore,
    /** Watch entries through this instance. Room does not tell a second one on the same file about new rows. */
    val runLog: DurableRunLog,
    private val filesDir: File,
    private val files: TicketFiles,
    private val notice: () -> StudioNotice,
) {
    val cards = ApprovalCards(store, filesDir) { rebuild(store.order(it).first()).approved != null }

    @Serializable
    private data class Draft(
        val headSeq: Int,
        val step: LiveStep,
        val input: TapeInput,
        val photo: OrderPhoto?,
        val scan: ClothScan?,
        val tapeOnly: Boolean,
    )

    @Serializable
    private data class ScanRecord(val photo: OrderPhoto, val scan: ClothScan?)

    @Serializable
    private data class BoardRecord(val options: List<LiveOption>)

    @Serializable
    private data class PlacedPiece(val id: String, val outline: PolygonUm)

    @Serializable
    private data class PiecesRecord(val asOrdered: List<PlacedPiece>, val shorterSleeve: List<PlacedPiece>)

    suspend fun load(): StudioOrders = withContext(Dispatchers.IO) {
        store.recover()
        var repeats = 0
        val unreadable = mutableListOf<UnreadableOrder>()
        for (id in files.savedIds()) {
            val moved = attempt { import(id) }
            if (moved == null) unreadable += UnreadableOrder(id, id.take(SHORT_ID), saved = true)
            if (moved == true) repeats++
        }
        val stored = store.orders().first()
        files.removeOrphans(stored.map { it.id.value }.toSet() + unreadable.map { it.id })
        val tickets = stored.filter { row -> unreadable.none { it.id == row.id.value } }.mapNotNull { row ->
            attempt { rebuild(row) } ?: null.also {
                unreadable += UnreadableOrder(row.id.value, row.name(), saved = false)
            }
        }
        StudioOrders(tickets.sortedByDescending { it.created }, unreadable, repeats)
    }

    private suspend fun <T : Any> attempt(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** Null when every step, hash, signature and stored document of the order still matches what was recorded. */
    suspend fun fault(id: String): ChainStatus.Broken? = withContext(Dispatchers.IO) {
        store.verify(OrderId(id), deep = true) as? ChainStatus.Broken
    }

    /** The store names the order, so the returned ticket has a different id. */
    suspend fun create(ticket: LiveTicket): LiveTicket = withContext(Dispatchers.IO) {
        check(!ticket.practice)
        val agreed = checkNotNull(ticket.consentAt)
        val shown = notice()
        val id = store.open(
            EventDraft(
                EventType.CONSENT_TICKED, Instant.fromEpochMilliseconds(agreed),
                Payload.ConsentTicked(NOTICE_VERSION, shown.locale, shown.retentionMonths),
                mapOf(BlobRole.NOTICE to BlobSource.InMemory(Bytes(shown.text.toByteArray()))),
            ),
        )
        store.setLabel(id, ticket.reference)
        val named = ticket.copy(id = id.value, created = agreed)
        putDraft(named, headSeq = 0)
        named
    }

    /** [refused] marks a move back to the layouts as the customer's answer, not the tailor going back. */
    suspend fun save(next: LiveTicket, refused: Boolean = false): Unit = withContext(Dispatchers.IO) {
        check(!next.practice)
        val id = OrderId(next.id)
        val history = checkNotNull(store.history(id))
        val have = project(next.id, next.reference, history)
        val steps: List<OrderStep> = when (next.step) {
            LiveStep.PHOTO, LiveStep.CLOTH -> emptyList()
            LiveStep.SIZE -> if (have.sameCloth(next) && have.approved == null) emptyList() else clothSteps(next)
            LiveStep.LAYOUT -> layoutSteps(history, have, next, refused)
            LiveStep.CUSTOMER -> choiceSteps(next)
            LiveStep.CHECK -> if (have.approved != null) emptyList() else listOf<OrderStep>({ approval(it, next) })
            LiveStep.MARK, LiveStep.DONE -> listOf<OrderStep>({ marking(next) })
        }
        val key = store.signingKey()
        val after = write(id, history, steps)
        logKey(id, key, approving = have.approved == null && next.step == LiveStep.CHECK)
        val atLayouts = next.step == LiveStep.LAYOUT && project(next.id, next.reference, after).step != LiveStep.LAYOUT
        if (next.step < LiveStep.LAYOUT || atLayouts) {
            putDraft(next, after.last().event.seq)
        } else {
            store.setDraft(id, null, Clock.System.now())
        }
    }

    /** The order's row goes last, so an interrupted deletion can be asked for again. */
    suspend fun delete(id: String): Unit = withContext(Dispatchers.IO) {
        runLog.delete(OrderId(id))
        files.deleteFolder(id)
        if (store.orders().first().any { it.id.value == id }) store.delete(OrderId(id))
    }

    suspend fun deleteAll(): Unit = withContext(Dispatchers.IO) {
        runLog.deleteAll()
        files.deleteEverything()
        store.deleteAll()
    }

    /**
     * Records a check after a cut. With [holds] the approval stands; otherwise the order goes back to planning on what
     * is left. [still] is null after a tape check.
     */
    suspend fun saveCheck(
        ticket: LiveTicket,
        report: RecheckReport.Checked,
        spoiled: Set<String>,
        still: OrderPhoto?,
    ): Unit = withContext(Dispatchers.IO) {
        check(!ticket.practice)
        val id = OrderId(ticket.id)
        val history = checkNotNull(store.history(id))
        val refs = buildMap<String, BlobSource> {
            put(BlobRole.CLOTH, BlobSource.InMemory(canonicalDocument(json.encodeToString(report.record(spoiled)))))
            still?.let { putAll(photoRefs(ticket, it)) }
        }
        val done = report.usable(spoiled).map(::PieceId).toSet()
        val deviation = report.deviation(spoiled)
        val draft = if (report.holds(spoiled)) {
            val payload = Payload.CutChecked(done, report.source, deviation)
            EventDraft(EventType.CUT_CHECKED, Clock.System.now(), payload, refs)
        } else {
            val payload = Payload.RemnantIntake(done, report.source, deviation)
            EventDraft(EventType.REMNANT_INTAKE, Clock.System.now(), payload, refs)
        }
        write(id, history, listOf<OrderStep>({ draft }))
    }

    /** Records at once that a photo shows a change, so that leaving the check or losing the app cannot undo it. */
    suspend fun saveDispute(ticket: LiveTicket, claim: CutClaim, still: OrderPhoto): Unit =
        withContext(Dispatchers.IO) {
            val id = OrderId(ticket.id)
            val payload = Payload.CutDisputed(claim.pieces.map(::PieceId).toSet())
            val draft = EventDraft(EventType.CUT_DISPUTED, Clock.System.now(), payload, photoRefs(ticket, still))
            write(id, checkNotNull(store.history(id)), listOf<OrderStep>({ draft }))
        }

    private fun photoRefs(ticket: LiveTicket, photo: OrderPhoto): Map<String, BlobSource> {
        val seen = json.encodeToString(ScanRecord(photo, null)).encodeToByteArray()
        return mapOf(
            BlobRole.STILL to BlobSource.InMemory(Bytes(files.photo(ticket.copy(photo = photo)).readBytes())),
            BlobRole.SCAN to BlobSource.InMemory(Bytes(seen)),
        )
    }

    /** Records a check after a cut as it was shown, whether or not the tailor acts on it. */
    fun logCheck(ticket: LiveTicket, claim: CutClaim, report: RecheckReport, shape: StaleResult? = null) {
        val now = Clock.System.now()
        val id = OrderId(ticket.id)
        if (shape != null) runLog.record(LogEntry.StaleCheck(now, id, null, shape, Mm(HALF_GUARD_MM)))
        val source = when (report) {
            is RecheckReport.Checked -> report.source
            is RecheckReport.CannotTell ->
                if (report.reason.byTape) ClothSizeSource.TAPE else ClothSizeSource.PHOTO_ESTIMATE
        }
        val holds = report is RecheckReport.Checked && report.holds(emptySet())
        val outcome = if (holds) ClothSizeOutcome.CONFIRMED else ClothSizeOutcome.REFUSED
        runLog.record(LogEntry.ClothSize(now, id, null, source, outcome, report.logged(claim)))
    }

    /** The marks are finished and nobody checked the cloth after these cuts. */
    fun logUnchecked(ticket: LiveTicket, pieces: List<String>) = runLog.record(
        LogEntry.ClothSize(
            Clock.System.now(), OrderId(ticket.id), null, ticket.sizeSource, ClothSizeOutcome.REFUSED,
            "Finished without a cut check of ${pieces.joinToString()}",
        ),
    )

    /** Records a new key that is not in StrongBox, whichever step made it, and an approval left unsigned. */
    private suspend fun logKey(id: OrderId, before: SigningKey?, approving: Boolean) {
        val key = store.signingKey()
        if (key?.fallback != null && key.kid != before?.kid) {
            runLog.record(LogEntry.ApprovalKey(Clock.System.now(), id, null, key.kid, key.level, key.fallback))
        }
        if (approving && store.approval(id) is ApprovalCheck.Unsigned) {
            runLog.record(LogEntry.ApprovalKey(Clock.System.now(), id, null, null, KeyLevel.NONE, store.signingFault))
        }
    }

    /** Records where a cloth size came from, a scan that gave none, or a move to the tape. */
    fun logSize(ticket: LiveTicket, outcome: ClothSizeOutcome, detail: String? = null) {
        val sample = ticket.scan?.pixels?.sample ?: 1
        val cause = when (outcome) {
            ClothSizeOutcome.REFUSED ->
                detail
                    ?: ticket.scan?.run {
                        listOfNotNull(message, cause, openings(), check?.logged()).joinToString(". ")
                    }
            ClothSizeOutcome.SWITCHED_TO_TAPE -> detail ?: "Tape chosen at the camera"
            ClothSizeOutcome.ESTIMATED -> listOfNotNull(
                if (sample > 1) "Photo read at 1/$sample size" else null, ticket.scan?.openings(),
                ticket.scan?.check?.logged(), detail,
            ).joinToString(". ").ifEmpty { null }
            ClothSizeOutcome.CONFIRMED -> ticket.planBasis()
        }
        val source = when (outcome) {
            // A refused scan is still an attempt to size from the photo.
            ClothSizeOutcome.REFUSED -> ClothSizeSource.PHOTO_ESTIMATE
            ClothSizeOutcome.SWITCHED_TO_TAPE -> ClothSizeSource.TAPE
            else -> ticket.sizeSource
        }
        runLog.record(LogEntry.ClothSize(Clock.System.now(), OrderId(ticket.id), null, source, outcome, cause))
    }

    fun logInference(ticket: LiveTicket, call: MobileSamCall) = runLog.record(
        LogEntry.Inference(
            Clock.System.now(), OrderId(ticket.id), ticket.photo?.shot?.meta?.captureId, CaptureMode.AI, call.stage,
            call.model, call.preprocessMs, call.postprocessMs, call.prompts, call.facts, call.figures,
        ),
    )

    /** The order now open, which a change of heat is logged with. Null between orders, and for the practice order. */
    @Volatile
    var working: OrderId? = null

    fun logHeat(change: HeatChange) = runLog.record(
        LogEntry.Heat(
            Clock.System.now(), working, null, change.from, change.to, change.reading.status,
            change.reading.headroom?.toDouble(),
        ),
    )

    fun logStages(ticket: LiveTicket, stages: List<StageTime>) {
        if (stages.isEmpty() || ticket.practice) return
        runLog.record(LogEntry.StageTimes(Clock.System.now(), OrderId(ticket.id), null, stages))
    }

    private suspend fun write(
        id: OrderId,
        before: List<RecordedEvent>,
        steps: List<OrderStep>,
    ): List<RecordedEvent> {
        var history = before
        for (step in steps) {
            store.append(id, step(history))
            history = checkNotNull(store.history(id))
        }
        return history
    }

    private suspend fun putDraft(ticket: LiveTicket, headSeq: Int) {
        val draft = Draft(headSeq, ticket.step, ticket.input, ticket.photo, ticket.scan, ticket.tapeOnly)
        store.setDraft(OrderId(ticket.id), json.encodeToString(draft), Clock.System.now())
    }

    /**
     * Moves one order saved before the store held it. The file goes only after the stored chain verifies, so a crash or
     * a failure leaves it in place and the next load carries on from the last event written. Returns whether an approval
     * in it has to be given again.
     */
    private suspend fun import(saved: String): Boolean {
        val raw = files.savedBytes(saved)
        val old = files.decode(saved, raw)
        check(old.step == LiveStep.PHOTO || old.hasSource)
        if (old.photo != null) files.photo(old)
        val id = OrderId(old.id)
        val finished = old.step == LiveStep.DONE
        val kept = old.options.isNotEmpty() && old.input.order(false) != null &&
            old.options.all { it.fit == null || LivePlanning.replay(old.input, it) != null }
        val opening = EventDraft(
            EventType.ORDER_IMPORTED, Clock.System.now(),
            Payload.OrderImported(old.created, old.consentAt, old.approved, kept),
            mapOf(BlobRole.IMPORTED to BlobSource.InMemory(Bytes(raw))),
        )
        val steps = buildList<OrderStep> {
            if (finished || old.step < LiveStep.SIZE) return@buildList
            addAll(clothSteps(old))
            if (kept) addAll(planSteps(old))
        }
        if (store.orders().first().none { it.id == id }) store.openImported(id, opening)
        store.setLabel(id, old.reference)
        val before = checkNotNull(store.history(id))
        val after = write(id, before, steps.drop(before.size - 1))
        if (!finished && (old.step < LiveStep.LAYOUT || !kept)) {
            putDraft(if (old.step < LiveStep.LAYOUT) old else old.revise(LiveStep.SIZE), after.last().event.seq)
        }
        check(store.verify(id, deep = true) is ChainStatus.Ok)
        rebuild(store.order(id).first())
        files.removeSaved(saved)
        return !finished && old.approved != null
    }

    private fun clothSteps(ticket: LiveTicket) = buildList<OrderStep> {
        add {
            val docs = buildMap<String, BlobSource> {
                val size = ticket.input.copy(values = emptyMap(), alternate = "")
                put(BlobRole.CLOTH, BlobSource.InMemory(canonicalDocument(json.encodeToString(size))))
                ticket.photo?.let { photo ->
                    val scan = json.encodeToString(ScanRecord(photo, ticket.scan)).encodeToByteArray()
                    put(BlobRole.STILL, BlobSource.InMemory(Bytes(files.photo(ticket).readBytes())))
                    put(BlobRole.SCAN, BlobSource.InMemory(Bytes(scan)))
                }
            }
            val intake = Payload.ManualIntake(
                ticket.sizeSource, millimetres(ticket.input.length), millimetres(ticket.input.width),
            )
            EventDraft(EventType.MANUAL_INTAKE, Clock.System.now(), intake, docs)
        }
        // Measured from the upper-left corner of the sized rectangle, like the tailor's own box below.
        val corner = ticket.scan?.origin
        for (gap in ticket.scan?.skipped.orEmpty()) {
            // Without a photographed plan the tailor's box below stands for the damage.
            if (corner == null || ticket.input.photo == null || !gap.blocks) continue
            add {
                val area = gap.area
                val outline = PhotoArea(
                    Um(area.left.value - corner.x.value), Um(area.top.value - corner.y.value),
                    Um(area.right.value - corner.x.value), Um(area.bottom.value - corner.y.value),
                ).ring()
                val flaw = Payload.FlawAdded(
                    FlawId(UUID.randomUUID().toString()), FlawPhase.INTAKE, FlawSource.TAILOR, outline, null,
                )
                EventDraft(EventType.FLAW_ADDED, Clock.System.now(), flaw)
            }
        }
        val box = ticket.input.flaw ?: return@buildList
        add {
            val (left, right) = millimetres(box.left) to millimetres(box.right)
            val (top, bottom) = millimetres(box.top) to millimetres(box.bottom)
            val outline = PolygonUm(
                listOf(PointUm(left, top), PointUm(right, top), PointUm(right, bottom), PointUm(left, bottom)),
            )
            val flaw = Payload.FlawAdded(
                FlawId(UUID.randomUUID().toString()), FlawPhase.INTAKE, FlawSource.TAILOR, outline, null,
            )
            EventDraft(EventType.FLAW_ADDED, Clock.System.now(), flaw)
        }
    }

    private fun layoutSteps(
        history: List<RecordedEvent>,
        have: LiveTicket,
        next: LiveTicket,
        refused: Boolean,
    ): List<OrderStep> {
        if (refused) return listOf<OrderStep>({ refusal(it) })
        val last = history.last().payload
        val same = history.lastOf<Payload.OrderEntered>()?.sizes() == entry(emptyList(), next).sizes()
        if (same && have.options == next.options.map { it.hashable() }) return emptyList()
        return when {
            last !is Payload.OrderEntered || next.input.remnant != null -> if (same && last is Payload.OrderEntered) {
                planSteps(next).drop(1)
            } else {
                planSteps(next)
            }
            // The app died between the sizes and their plan. Only a new intake lets different sizes in.
            same -> planSteps(next).drop(1)
            else -> clothSteps(next) + planSteps(next)
        }
    }

    private fun planSteps(ticket: LiveTicket) = listOf<OrderStep>(
        { EventDraft(EventType.ORDER_ENTERED, Clock.System.now(), entry(it, ticket)) },
        { board(it, ticket) },
    )

    private fun choiceSteps(ticket: LiveTicket) = listOf<OrderStep>(
        { choice(ticket) },
        { presentation(it, ticket) },
    )

    private fun entry(history: List<RecordedEvent>, ticket: LiveTicket): Payload.OrderEntered {
        val order = checkNotNull(ticket.input.order(false))
        val prior = history.lastOf<Payload.OrderEntered>()
        val options = order.options
        return Payload.OrderEntered(
            revision = (prior?.revision ?: 0) + 1,
            reason = if (prior == null) EntryReason.INITIAL else EntryReason.CHANGED,
            templateId = order.templateId,
            measurements = order.measurements.mapValues { it.value.value.toUm() },
            options = EnteredOptions(
                options.sleeveLength.value.toUm(), listOfNotNull(quarterInput(ticket.input.alternate)?.um),
                options.borderEdges, options.optionalPieces, options.foldSchemes, options.boxMode, options.curveMode,
                options.allowedJoins, emptyList(),
            ),
            allowances = order.allowances.byClass.mapValues { it.value.value.toUm() },
            done = ticket.input.remnant?.cut?.map { PieceId(it.id) }?.toSet() ?: order.done,
        )
    }

    private fun board(history: List<RecordedEvent>, ticket: LiveTicket): EventDraft {
        fun placed(shorter: Boolean) = ticket.options.firstOrNull { it.shorter == shorter && it.fit != null }
            ?.let { checkNotNull(LivePlanning.replay(ticket.input, it)) }.orEmpty()
            .map { PlacedPiece(it.id, it.outline) }
        val verdict = ticket.options.first { !it.shorter }.decision.kind()
        val pieces = PiecesRecord(placed(false), placed(true))
        val board = BoardRecord(ticket.options.map { it.hashable() })
        val cloth = history.last { it.payload is Payload.ManualIntake || it.payload is Payload.RemnantIntake }
            .event.refs.getValue(BlobRole.CLOTH)
        return EventDraft(
            EventType.BOARD_COMPUTED, Clock.System.now(),
            Payload.BoardComputed(
                verdict, verdict.proof(), ticket.options.size, ENGINE, refs = mapOf(BlobRole.CLOTH to cloth),
            ),
            mapOf(
                BlobRole.PIECES to BlobSource.InMemory(canonicalDocument(json.encodeToString(pieces))),
                BlobRole.BOARD to BlobSource.InMemory(canonicalDocument(json.encodeToString(board))),
            ),
        )
    }

    private fun choice(ticket: LiveTicket): EventDraft {
        val option = checkNotNull(ticket.chosen)
        val fit = checkNotNull(option.fit)
        val basis = StatedBasis(
            fit.basis.grid, fit.basis.turns, fit.basis.guard, fit.basis.pieceGap, fit.basis.proof,
            fit.basis.joinsTried, fit.scheme,
            // Nothing was rectified, so there is no residual to state. accuracyMeasured says so.
            residualRms = Um(0), captureMode = CaptureMode.MANUAL, partial = false, accuracyMeasured = false,
        )
        val payload = Payload.OptionChosen(
            if (option.shorter) SHORTER_SLEEVE else AS_ORDERED, VerdictKind.FITS, null, fit.minClearance, basis, null,
        )
        val layout = canonicalDocument(json.encodeToString(fit.layout))
        return EventDraft(
            EventType.OPTION_CHOSEN, Clock.System.now(), payload,
            mapOf(BlobRole.LAYOUT to BlobSource.InMemory(layout)),
        )
    }

    private fun presentation(history: List<RecordedEvent>, ticket: LiveTicket): EventDraft {
        val shapes = checkNotNull(LivePlanning.replay(ticket.input, checkNotNull(ticket.chosen)))
        return EventDraft(
            EventType.APPROVAL_SHOWN, Clock.System.now(),
            Payload.ApprovalShown(history.last().event.refs.getValue(BlobRole.LAYOUT), notice().locale),
            mapOf(BlobRole.IMAGE to BlobSource.InMemory(layoutImage(ticket.input, shapes))),
        )
    }

    private fun approval(history: List<RecordedEvent>, ticket: LiveTicket): EventDraft {
        val shown = history.last { it.payload is Payload.ApprovalShown }
        val at = Instant.fromEpochMilliseconds(checkNotNull(ticket.approved))
        val payload = Payload.Approved(
            shown.event.seq, shown.event.refs.getValue(BlobRole.IMAGE),
            (shown.payload as Payload.ApprovalShown).chosenLayoutHash, ApproverMethod.TAP,
            joinAcknowledged = false, note = null,
        )
        return EventDraft(EventType.APPROVED, at, payload)
    }

    private fun refusal(history: List<RecordedEvent>): EventDraft {
        val shown = history.last { it.payload is Payload.ApprovalShown }.event.seq
        val payload = Payload.RefusedByCustomer(shown, RefusalReason.OTHER, null)
        return EventDraft(EventType.REFUSED, Clock.System.now(), payload)
    }

    private fun marking(ticket: LiveTicket) = EventDraft(
        EventType.MARKING_PROGRESSED, Clock.System.now(),
        Payload.MarkingProgressed(ticket.point, finished = ticket.step == LiveStep.DONE),
    )

    private suspend fun rebuild(row: OrderSummary): LiveTicket {
        val history = checkNotNull(store.history(row.id))
        val recorded = project(row.id.value, row.name(), history)
        val draft = store.draft(row.id)?.let { json.decodeFromString<Draft>(it) } ?: return recorded
        // A step written after the draft replaces it. A shared card is not one.
        if (draft.headSeq < history.last { it.payload !is Payload.CardIssued }.event.seq ||
            draft.step > LiveStep.LAYOUT
        ) {
            return recorded
        }
        val back = recorded.revise(draft.step).copy(
            input = draft.input, photo = draft.photo, scan = draft.scan, tapeOnly = draft.tapeOnly,
        )
        return if (draft.step == LiveStep.LAYOUT) back.copy(options = recorded.options) else back
    }

    private suspend fun project(id: String, reference: String, history: List<RecordedEvent>): LiveTicket {
        val order = OrderId(id)
        var ticket = LiveTicket(reference, id)
        for ((event, payload) in history) {
            val at = event.time.toEpochMilliseconds()
            ticket = when (payload) {
                is Payload.ConsentTicked -> ticket.copy(created = at, consentAt = at)
                is Payload.OrderImported -> {
                    val old = files.decode(id, document(order, event.refs.getValue(BlobRole.IMPORTED)))
                    // The old file is all there is for a finished order. An unfinished one goes on from its events.
                    if (old.step ==
                        LiveStep.DONE
                    ) {
                        old
                    } else {
                        ticket.copy(created = old.created, consentAt = old.consentAt)
                    }
                }
                is Payload.ManualIntake -> {
                    val size = json.decodeFromString<TapeInput>(text(order, event.refs.getValue(BlobRole.CLOTH)))
                    val scan = event.refs[BlobRole.SCAN]?.let { json.decodeFromString<ScanRecord>(text(order, it)) }
                    ticket.revise(LiveStep.SIZE).copy(
                        input = size.copy(values = ticket.input.values, alternate = ticket.input.alternate),
                        photo = scan?.photo, scan = scan?.scan, tapeOnly = scan == null,
                    )
                }
                is Payload.OrderEntered -> ticket.revise(LiveStep.SIZE).copy(
                    input = ticket.input.copy(
                        values = OrderField.entries.mapNotNull { field ->
                            payload.measurements[field.key]?.let { field to it.inches() }
                        }.toMap(),
                        alternate = payload.options.acceptableSleeveLengths.firstOrNull()?.inches().orEmpty(),
                    ),
                )
                is Payload.BoardComputed -> {
                    val board = json.decodeFromString<BoardRecord>(text(order, event.refs.getValue(BlobRole.BOARD)))
                    ticket.revise(LiveStep.LAYOUT).copy(options = board.options)
                }
                is Payload.OptionChosen -> ticket.copy(
                    step = LiveStep.LAYOUT,
                    selection = ticket.options.indexOfFirst { it.shorter == (payload.variantId == SHORTER_SLEEVE) },
                )
                is Payload.ApprovalShown -> ticket.copy(step = LiveStep.CUSTOMER)
                is Payload.Approved -> ticket.copy(step = LiveStep.CHECK, approved = at, point = 0)
                is Payload.RefusedByCustomer -> ticket.copy(step = LiveStep.LAYOUT, selection = null)
                is Payload.MarkingProgressed -> ticket.copy(
                    step = if (payload.finished) LiveStep.DONE else LiveStep.CHECK, point = payload.step,
                )
                is Payload.CutChecked -> ticket.afterCut(remnant(order, event.refs))
                is Payload.CutDisputed -> ticket.copy(disputed = true)
                is Payload.RemnantIntake -> ticket.toReplan(remnant(order, event.refs))
                is Payload.FlawAdded, is Payload.CardIssued -> ticket
                else -> error("The studio does not write ${event.type}")
            }
        }
        // Chosen but never shown, so nobody has seen it yet.
        return if (ticket.step == LiveStep.LAYOUT) ticket.copy(selection = null) else ticket
    }

    private suspend fun remnant(order: OrderId, refs: Map<String, Sha256>) =
        json.decodeFromString<RemnantRecord>(text(order, refs.getValue(BlobRole.CLOTH)))

    private suspend fun document(id: OrderId, hash: Sha256): ByteArray =
        File(filesDir, (store.read(id, hash) as StoredDoc.Present).file.path).readBytes()

    private suspend fun text(id: OrderId, hash: Sha256) = document(id, hash).decodeToString()

    private fun OrderSummary.name() = label ?: "#$orderNo"

    private fun LiveTicket.sameCloth(other: LiveTicket) = step >= LiveStep.SIZE && photo == other.photo &&
        scan == other.scan && input.copy(values = emptyMap(), alternate = "") ==
        other.input.copy(values = emptyMap(), alternate = "")

    private inline fun <reified P : Payload> List<RecordedEvent>.lastOf() = lastOrNull {
        it.payload is P
    }?.payload as P?

    private fun Payload.OrderEntered.sizes() = Triple(templateId, measurements, options)

    private fun millimetres(text: String) = Um(text.toLong() * 1000)

    private fun Double.toUm() = Um((this * 1000).roundToLong())

    private fun Um.inches() = BigDecimal(value).divide(UM_PER_INCH).stripTrailingZeros().toPlainString()

    companion object {
        private const val NOTICE_VERSION = 2
        private const val ENGINE = "studio-1"
        private const val SHORT_ID = 8
        private const val HALF_GUARD_MM = 5.0
        private val AS_ORDERED = VariantId("as_ordered")
        private val SHORTER_SLEEVE = VariantId("shorter_sleeve")
        private val UM_PER_INCH = BigDecimal(25_400)

        // Canonical documents leave nulls out and add a version.
        private val json = Json {
            encodeDefaults = true
            explicitNulls = false
            ignoreUnknownKeys = true
        }

        fun open(app: Application, scope: CoroutineScope): StudioStore {
            val failed = MutableStateFlow(false)
            val log = openRunLog(app, scope) { failed.value = true }
            return StudioStore(
                // The studio takes no surveyed photo and asks for no shop name.
                openOrderStore(app, { null }, { "" }, (app as OneLastCutApp).approvalKeys), log, app.filesDir,
                TicketFiles(File(app.noBackupFilesDir, "tape-orders")), { studioNotice(app) },
            ).also { it.logFailures = failed.asStateFlow() }
        }
    }

    /** Turns true once a run-log entry could not be written. The order itself is not affected. */
    var logFailures: StateFlow<Boolean> = MutableStateFlow(false)
        private set
}

internal const val STUDIO_RETENTION_MONTHS = 12

private fun studioNotice(app: Context): StudioNotice {
    val config = android.content.res.Configuration(app.resources.configuration)
    app.getSharedPreferences("studio", Context.MODE_PRIVATE).getString("language", null)
        ?.let { config.setLocale(Locale.forLanguageTag(it)) }
    val shown = app.createConfigurationContext(config)
    val text = shown.getString(R.string.live_consent) + "\n" +
        shown.getString(R.string.studio_retention, STUDIO_RETENTION_MONTHS)
    return StudioNotice(config.locales[0].toLanguageTag(), text, STUDIO_RETENTION_MONTHS)
}

/** Where the confirmed cloth size came from. The receipt states the same three cases. */
internal val LiveTicket.sizeSource: ClothSizeSource
    get() = when {
        scan?.grain == null -> ClothSizeSource.TAPE
        scan.applyTo(input) == input -> ClothSizeSource.PHOTO_ESTIMATE
        else -> ClothSizeSource.PHOTO_CORRECTED
    }

/** What the order's sizes rest on, for every label from the layouts to the receipt. */
internal enum class SizeBasis { TAPE, ESTIMATE, CORRECTED, AUDITED }

internal val LiveTicket.basis: SizeBasis
    get() = when {
        scan?.grain == null -> SizeBasis.TAPE
        scan.applyTo(input) != input -> SizeBasis.CORRECTED
        input.photo?.outline != null -> SizeBasis.AUDITED
        else -> SizeBasis.ESTIMATE
    }

private fun ClothScan.openings(): String? {
    if (skipped.isEmpty()) return null
    val clear = skipped.count { it.answer == GapAnswer.NOT_A_HOLE }
    val damage = skipped.count { it.answer == GapAnswer.DAMAGE }
    return "Openings: ${skipped.size}, not a hole: $clear, damage: $damage"
}

private fun LiveTicket.planBasis(): String? {
    val openings = scan?.openings()
    val check = scan?.check?.logged()
    val photo = input.photo ?: return listOfNotNull(openings, check).joinToString(". ").ifEmpty { null }
    val sheet = checkNotNull(LivePlanning.sheet(input))
    fun mm(size: Um) = size.value / 1000
    val planned = if (photo.outline == null) {
        "Planned on the entered rectangle"
    } else {
        "Planned on the audited outline, squared to ${mm(sheet.length)} x ${mm(sheet.width)} mm"
    }
    return listOfNotNull("$planned, ${mm(sheet.margin)} mm kept from edges", openings, check).joinToString(". ")
}

// Search effort differs between phones and runs, so it never goes into a hashed document.
private fun LiveOption.hashable() = copy(fit = fit?.copy(basis = fit.basis.copy(nodes = 0, millis = 0)))

private fun LiveDecision.kind() = when (this) {
    LiveDecision.ROWS, LiveDecision.GRID -> VerdictKind.FITS
    LiveDecision.SHORT, LiveDecision.NARROW, LiveDecision.AREA, LiveDecision.NO_FIT -> VerdictKind.NO_FIT
    LiveDecision.TIGHT -> VerdictKind.TIGHT
    LiveDecision.DRAFT, LiveDecision.UNKNOWN, LiveDecision.ESTIMATE, LiveDecision.BOXED -> VerdictKind.UNRESOLVED
}

private fun VerdictKind.proof() = when (this) {
    VerdictKind.FITS, VerdictKind.FITS_WITH_JOIN -> Proof.SAFE_LAYOUT
    VerdictKind.TIGHT -> Proof.NONE_ON_GRID
    VerdictKind.NO_FIT -> Proof.NONE_ANYWHERE
    VerdictKind.UNRESOLVED -> Proof.INCOMPLETE
}
