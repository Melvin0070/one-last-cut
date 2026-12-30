package com.onelastcut.core.model.fakes

import com.onelastcut.core.model.Appended
import com.onelastcut.core.model.BlobRole
import com.onelastcut.core.model.BlobSource
import com.onelastcut.core.model.Bytes
import com.onelastcut.core.model.CapturePhase
import com.onelastcut.core.model.CardDoc
import com.onelastcut.core.model.ChainStatus
import com.onelastcut.core.model.ChainWarning
import com.onelastcut.core.model.EventDraft
import com.onelastcut.core.model.EventType
import com.onelastcut.core.model.FileRef
import com.onelastcut.core.model.KeyLevel
import com.onelastcut.core.model.OrderEvent
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.OrderState
import com.onelastcut.core.model.OrderStore
import com.onelastcut.core.model.OrderSummary
import com.onelastcut.core.model.Payload
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.StoredDoc
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The record is in memory and its documents are files under [filesDir]. It enforces the state machine and hashes
 * documents, but chain hashes are only sequence numbers and nothing is signed.
 */
class FakeOrderStore(private val filesDir: File) : OrderStore {
    private data class Entry(
        val orderNo: Int,
        val events: List<OrderEvent> = emptyList(),
        val label: String? = null,
        val payloads: List<Payload> = emptyList(),
        val docs: Map<Sha256, StoredDoc> = emptyMap(),
    )

    private val lock = Mutex()
    private val entries = MutableStateFlow(emptyMap<OrderId, Entry>())
    private var lastOrderNo = 0
    private val root = filesDir.resolve("fake-orders")

    override suspend fun open(consent: EventDraft): OrderId = lock.withLock {
        val id = OrderId(UUID.randomUUID().toString())
        add(id, Entry(++lastOrderNo), consent)
        id
    }

    override suspend fun append(orderId: OrderId, draft: EventDraft): Appended = lock.withLock {
        add(orderId, entry(orderId), draft)
    }

    override suspend fun delete(orderId: OrderId) = lock.withLock {
        entries.update { it - orderId }
        folder(orderId).deleteRecursively()
        Unit
    }

    /** Does to one document what compaction does after a closed order has aged. */
    suspend fun prune(orderId: OrderId, hash: Sha256, at: Instant) = lock.withLock {
        val entry = entry(orderId)
        check(hash in entry.docs) { "No document $hash" }
        folder(orderId).resolve(hash.hex).delete()
        entries.update { it + (orderId to entry.copy(docs = entry.docs + (hash to StoredDoc.Pruned(at)))) }
    }

    override suspend fun setLabel(orderId: OrderId, label: String?) = lock.withLock {
        val entry = entry(orderId)
        entries.update { it + (orderId to entry.copy(label = label)) }
    }

    /** The bytes are not the real canonical form. */
    override suspend fun cardDoc(orderId: OrderId, forSeq: Int): CardDoc {
        val entry = entry(orderId)
        return entry.card(forSeq, FAKE_SHOP, entry.printedLabel())
    }

    override fun orders(): Flow<List<OrderSummary>> =
        entries.map { all -> all.map { (id, entry) -> entry.summary(id) }.sortedByDescending { it.updated } }

    override fun order(orderId: OrderId): Flow<OrderSummary> =
        entries.mapNotNull { it[orderId]?.summary(orderId) }.distinctUntilChanged()

    override fun timeline(orderId: OrderId): Flow<List<OrderEvent>> =
        entries.map { it[orderId]?.events.orEmpty() }.distinctUntilChanged()

    override suspend fun payload(orderId: OrderId, seq: Int): Payload =
        checkNotNull(entry(orderId).payloads.getOrNull(seq)) { "No event $seq" }

    override suspend fun read(orderId: OrderId, hash: Sha256): StoredDoc =
        checkNotNull(entry(orderId).docs[hash]) { "No document $hash" }

    override suspend fun verify(orderId: OrderId, deep: Boolean): ChainStatus {
        val events = entry(orderId).events
        return ChainStatus.Ok(events.last().eventHash, 0, listOf(ChainWarning.UNSIGNED_APPROVAL))
    }

    /** Orders do not outlive the process but their files do. */
    override suspend fun recover() = lock.withLock {
        val live = entries.value.keys.map { it.value }
        root.listFiles().orEmpty().filter { it.name !in live }.forEach { it.deleteRecursively() }
    }

    private fun BlobSource.read() = when (this) {
        is BlobSource.InMemory -> bytes.value
        is BlobSource.OnDisk -> filesDir.resolve(file.path).readBytes()
    }

    private fun folder(id: OrderId) = root.resolve(id.value)

    private fun entry(id: OrderId) = checkNotNull(entries.value[id]) { "No order $id" }

    private fun add(id: OrderId, entry: Entry, draft: EventDraft): Appended {
        val types = entry.events.map { it.type }
        val legal = replay(types + draft.type) != null && draft.phaseFits(replay(types))
        check(legal) { "${draft.type} cannot follow $types" }
        val seq = entry.events.size
        val payload = draft.payload
        if (payload is Payload.ApprovedRemotely) {
            check(payload.cardHash in entry.proposalCards()) { "No proposal card was issued with ${payload.cardHash}" }
        }
        val contents = draft.docs.mapValues { it.value.read() }.toMutableMap()
        if (payload is Payload.CardIssued) {
            contents[BlobRole.CARD] = entry.card(payload.forSeq, payload.shopName, payload.orderLabel).canonical.value
        }
        val refs = payload.refs + contents.mapValues { sha256(it.value) }
        val event = OrderEvent(
            orderId = id,
            seq = seq,
            type = draft.type,
            time = draft.time,
            payloadHash = fakeHash(seq + 1),
            prevHash = fakeHash(seq),
            eventHash = fakeHash(seq + 1),
            kid = null,
            signature = null,
            refs = refs,
        )
        val stored = contents.entries.associate { (role, bytes) ->
            val hash = refs.getValue(role)
            val file = folder(id).apply { mkdirs() }.resolve(hash.hex)
            file.writeBytes(bytes)
            hash to StoredDoc.Present(FileRef(file.relativeTo(filesDir).path))
        }
        val updated = entry.copy(
            events = entry.events + event,
            payloads = entry.payloads + payload.filled(refs),
            docs = entry.docs + stored,
        )
        entries.update { it + (id to updated) }
        return Appended(event, refs)
    }

    private fun Entry.card(forSeq: Int, shopName: String, orderLabel: String): CardDoc {
        val event = checkNotNull(events.getOrNull(forSeq)) { "No event $forSeq" }
        check(event.type in cardEvents) { "${event.type} has no card" }
        val bytes = "fake card|$orderNo|${event.type}|${event.eventHash.hex}|$shopName|$orderLabel".toByteArray()
        return CardDoc(Bytes(bytes), sha256(bytes))
    }

    private fun Entry.proposalCards() = payloads.filterIsInstance<Payload.CardIssued>()
        .filter { events[it.forSeq].type == EventType.APPROVAL_SHOWN }
        .map { it.refs.getValue(BlobRole.CARD) }

    private fun EventDraft.phaseFits(state: OrderState?): Boolean {
        val phase = (payload as? Payload.IntakeCaptured)?.phase ?: return true
        return (phase == CapturePhase.RECHECK) == (state == OrderState.CUTTING)
    }

    private fun Entry.printedLabel() = label ?: "Order $orderNo"

    private fun Entry.summary(id: OrderId) = OrderSummary(
        id, orderNo, checkNotNull(replay(events.map { it.type })), label, events.last().seq, events.last().time,
    )
}

const val FAKE_SHOP = "Demo shop"

private val cardEvents =
    setOf(EventType.APPROVAL_SHOWN, EventType.APPROVED, EventType.APPROVED_REMOTELY, EventType.REFUSED)

/** The payload with the fields a store fills in. Nothing is signed, so the key level is always `NONE`. */
private fun Payload.filled(refs: Map<String, Sha256>): Payload = when (this) {
    is Payload.ConsentTicked -> copy(refs = refs)
    is Payload.IntakeCaptured -> copy(surveyHash = fakeHash(0), refs = refs)
    is Payload.ClothConfirmed -> copy(refs = refs)
    is Payload.BoardComputed -> copy(inputsHash = fakeHash(0), refs = refs)
    is Payload.OptionChosen -> copy(refs = refs)
    is Payload.ApprovalShown -> copy(refs = refs)
    is Payload.ApprovedRemotely -> copy(keyLevel = KeyLevel.NONE, refs = refs)
    is Payload.CardIssued -> copy(refs = refs)
    is Payload.CutRecorded -> copy(refs = refs)
    is Payload.Replanned -> copy(refs = refs)
    is Payload.StalePlanRefused -> copy(refs = refs)
    is Payload.Approved -> copy(keyLevel = KeyLevel.NONE)
    is Payload.RefusedByCustomer -> copy(keyLevel = KeyLevel.NONE)
    is Payload.OrderCompleted -> copy(keyLevel = KeyLevel.NONE)
    is Payload.OrderStopped -> copy(keyLevel = KeyLevel.NONE)
    is Payload.ManualIntake -> copy(refs = refs)
    is Payload.OrderImported -> copy(refs = refs)
    is Payload.CutChecked -> copy(refs = refs)
    is Payload.CutDisputed -> copy(refs = refs)
    is Payload.RemnantIntake -> copy(refs = refs)
    is Payload.FlawAdded, is Payload.OrderEntered, is Payload.MarkingProgressed -> this
}.also { check(it.refs == refs) { "${javaClass.simpleName} refers to no documents" } }

private fun fakeHash(n: Int) = Sha256(n.toString(16).padStart(64, '0'))

private fun sha256(bytes: ByteArray) =
    Sha256(MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) })

/** The state after `events`, or null if they are empty or one of them is illegal where it stands. */
fun replay(events: List<EventType>): OrderState? {
    var state: OrderState? = null
    events.forEachIndexed { i, event -> state = step(state, event, events.take(i)) ?: return null }
    return state
}

private fun step(state: OrderState?, event: EventType, before: List<EventType>): OrderState? = when (event) {
    EventType.CONSENT_TICKED -> OrderState.INTAKE.takeIf { state == null }
    EventType.INTAKE_CAPTURED -> when (state) {
        OrderState.INTAKE -> OrderState.READ
        OrderState.CUTTING -> OrderState.CUTTING
        else -> null
    }
    EventType.FLAW_ADDED -> state.takeIf { it in open }
    EventType.CLOTH_CONFIRMED -> when {
        state != OrderState.READ -> null
        EventType.ORDER_ENTERED in before -> OrderState.ORDERED
        else -> OrderState.READ
    }
    EventType.ORDER_ENTERED -> when (state) {
        OrderState.READ -> if (before.any { it == EventType.CLOTH_CONFIRMED || it == EventType.MANUAL_INTAKE }) {
            OrderState.ORDERED
        } else {
            OrderState.READ
        }
        OrderState.DECIDED -> OrderState.ORDERED
        else -> null
    }
    EventType.BOARD_COMPUTED -> OrderState.DECIDED.takeIf { state == OrderState.ORDERED }
    EventType.OPTION_CHOSEN, EventType.APPROVAL_SHOWN, EventType.REFUSED ->
        state.takeIf { it == OrderState.DECIDED }
    EventType.APPROVED, EventType.APPROVED_REMOTELY -> OrderState.CUTTING.takeIf { state == OrderState.DECIDED }
    EventType.CARD_ISSUED -> state
    EventType.CUT_RECORDED, EventType.STALE_PLAN_REFUSED -> state.takeIf { it == OrderState.CUTTING }
    EventType.REPLANNED -> OrderState.DECIDED.takeIf { state == OrderState.CUTTING }
    EventType.ORDER_COMPLETED -> OrderState.DONE.takeIf { state == OrderState.CUTTING }
    EventType.ORDER_STOPPED -> OrderState.STOPPED.takeIf { state in open }
    EventType.MANUAL_INTAKE -> OrderState.READ.takeIf {
        (state == OrderState.INTAKE || state in open) && before.none { it in cuts }
    }
    EventType.MARKING_PROGRESSED -> state.takeIf { it == OrderState.CUTTING }
    EventType.ORDER_IMPORTED -> OrderState.INTAKE.takeIf { state == null }
    EventType.CUT_CHECKED, EventType.CUT_DISPUTED -> state.takeIf { it == OrderState.CUTTING }
    EventType.REMNANT_INTAKE -> OrderState.READ.takeIf { state == OrderState.CUTTING }
}

private val cuts = setOf(EventType.CUT_RECORDED, EventType.CUT_CHECKED, EventType.REMNANT_INTAKE)

private val open = setOf(OrderState.READ, OrderState.ORDERED, OrderState.DECIDED, OrderState.CUTTING)
