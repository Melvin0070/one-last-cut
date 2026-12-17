package com.onelastcut.core.model

import java.util.Locale
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

// Every interface is declared here so that one test fixture can fake them all. The module that implements each one
// is named in the system architecture, "Modules".

interface CaptureController {
    val gates: Flow<GateState>
    fun start(config: CaptureConfig)
    suspend fun capture(): CaptureResult
    fun stop()
}

interface Rectifier {
    /** Picks the measured profile for this device from the survey. */
    fun rectify(still: Still, survey: TableSurvey): RectifyResult
}

interface ClothReader {
    suspend fun open(plan: RectifiedPlan, hints: ReadHints): ReadSession
}

/** Keeps the image embedding between edits, so it must be closed. */
interface ReadSession {
    val result: StateFlow<ReadResult>
    suspend fun apply(edit: ReadEdit): ReadResult
    fun close()
}

interface CutVerifier {
    fun check(planned: Layout, before: ClothRecord, after: ClothRecord): List<CutCheck>
}

interface Drafter {
    fun draft(order: Order): DraftResult
}

/** Cancellable. Running out of budget is [Verdict.Unresolved], not an exception. */
interface LayoutSolver {
    suspend fun decide(problem: Problem, budget: Budget): Verdict
}

/** Emits a fuller board each time a variant resolves. */
interface OptionPlanner {
    fun board(cloth: ClothRecord, order: Order, guard: Mm): Flow<OptionBoard>
}

interface PreviewRenderer {
    fun render(plan: RectifiedPlan, layout: Layout): PreviewSet
}

interface GuidanceBuilder {
    fun marking(cloth: ClothRecord, layout: Layout, pieces: List<Piece>): MarkingPlan
}

interface StalePlanCheck {
    fun compare(planned: ClothRecord, now: ClothRecord, guard: Mm): StaleResult
}

interface ModelRuntime {
    suspend fun selfTest(): BackendReport
    suspend fun warm(model: ModelId)

    /** Logs nothing: the caller writes the [LogEntry.Inference]. */
    suspend fun run(model: ModelId, inputs: Map<String, Tensor>): InferenceResult
    fun release(model: ModelId)
}

interface Speaker {
    fun say(step: SpokenText, locale: Locale)
}

/** Owns the chain head, the hashes and the signing key, and rejects an illegal state transition. */
interface OrderStore {
    /** Creates the order. `consent` is its first event, so it must be [EventType.CONSENT_TICKED]. */
    suspend fun open(consent: EventDraft): OrderId
    fun orders(): Flow<List<OrderSummary>>
    fun order(orderId: OrderId): Flow<OrderSummary>
    suspend fun delete(orderId: OrderId)

    /** The label is outside the chain and can change at any time. */
    suspend fun setLabel(orderId: OrderId, label: String?)

    /**
     * Builds the card for the event at `forSeq` from the record and the current label and shop name. If its hash is
     * that of a card already issued, share that one again; otherwise append [EventType.CARD_ISSUED].
     *
     * The type of that event decides the kind of card: [EventType.APPROVED] and [EventType.APPROVED_REMOTELY] give an
     * approval card, [EventType.REFUSED] a refusal card, [EventType.APPROVAL_SHOWN] a proposal card. Any other throws.
     */
    suspend fun cardDoc(orderId: OrderId, forSeq: Int): CardDoc
    suspend fun append(orderId: OrderId, draft: EventDraft): Appended
    fun timeline(orderId: OrderId): Flow<List<OrderEvent>>

    /** The payload as stored, with every hash the store filled in. */
    suspend fun payload(orderId: OrderId, seq: Int): Payload

    /** Throws for a hash the order does not refer to. */
    suspend fun read(orderId: OrderId, hash: Sha256): StoredDoc
    suspend fun verify(orderId: OrderId, deep: Boolean = false): ChainStatus

    /** Runs before any screen at start, to clear what a crash left behind. */
    suspend fun recover()
}

interface RunLog {
    fun record(entry: LogEntry)
    fun forOrder(orderId: OrderId): Flow<List<LogEntry>>
}
