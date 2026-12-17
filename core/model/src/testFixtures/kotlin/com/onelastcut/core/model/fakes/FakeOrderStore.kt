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
import com.onelastcut.core.model.OrderEvent
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.OrderState
import com.onelastcut.core.model.OrderStore
import com.onelastcut.core.model.OrderSummary
import com.onelastcut.core.model.Payload
import com.onelastcut.core.model.Sha256
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * In memory. It enforces the state machine and hashes documents it is given in memory, but chain hashes are only
 * sequence numbers and nothing is signed.
 */
class FakeOrderStore : OrderStore {
    private data class Entry(
        val orderNo: Int,
        val events: List<OrderEvent> = emptyList(),
        val label: String? = null,
        val payloads: List<Payload> = emptyList(),
        val files: Map<Sha256, FileRef> = emptyMap(),
    )

    private val lock = Mutex()
    private val entries = MutableStateFlow(emptyMap<OrderId, Entry>())
    private var lastOrderNo = 0

    override suspend fun open(consent: EventDraft): OrderId = lock.withLock {
        val id = OrderId(UUID.randomUUID().toString())
        add(id, Entry(++lastOrderNo), consent)
        id
    }

    override suspend fun append(orderId: OrderId, draft: EventDraft): Appended = lock.withLock {
        add(orderId, entry(orderId), draft)
    }

    override suspend fun delete(orderId: OrderId) = lock.withLock { entries.update { it - orderId } }

    override suspend fun setLabel(orderId: OrderId, label: String?) = lock.withLock {
        val entry = entry(orderId)
        entries.update { it + (orderId to entry.copy(label = label)) }
    }

    /** The bytes are not the real canonical form. */
    override suspend fun cardDoc(orderId: OrderId, forSeq: Int): CardDoc {
        val entry = entry(orderId)
        check(forSeq in entry.events.indices) { "No event $forSeq" }
        return fakeCard(entry.orderNo, forSeq, FAKE_SHOP, entry.printedLabel())
    }

    override fun orders(): Flow<List<OrderSummary>> =
        entries.map { all -> all.map { (id, entry) -> entry.summary(id) }.sortedByDescending { it.updated } }

    override fun order(orderId: OrderId): Flow<OrderSummary> =
        entries.mapNotNull { it[orderId]?.summary(orderId) }.distinctUntilChanged()

    override fun timeline(orderId: OrderId): Flow<List<OrderEvent>> =
        entries.map { it[orderId]?.events.orEmpty() }.distinctUntilChanged()

    override suspend fun payload(orderId: OrderId, seq: Int): Payload =
        checkNotNull(entry(orderId).payloads.getOrNull(seq)) { "No event $seq" }

    /** A document given in memory gets a path, but no file is written there. */
    override suspend fun read(orderId: OrderId, hash: Sha256): FileRef =
        checkNotNull(entry(orderId).files[hash]) { "No document $hash" }

    override suspend fun verify(orderId: OrderId, deep: Boolean): ChainStatus {
        val events = entry(orderId).events
        return ChainStatus.Ok(events.last().eventHash, 0, listOf(ChainWarning.UNSIGNED_APPROVAL))
    }

    override suspend fun recover() = Unit

    private fun entry(id: OrderId) = checkNotNull(entries.value[id]) { "No order $id" }

    private fun add(id: OrderId, entry: Entry, draft: EventDraft): Appended {
        val types = entry.events.map { it.type }
        val legal = replay(types + draft.type) != null && draft.phaseFits(replay(types))
        check(legal) { "${draft.type} cannot follow $types" }
        val seq = entry.events.size
        val docs = draft.docs + draft.card(entry.orderNo)
        val hashes = docs.mapValues { it.value.hash() }
        val refs = draft.payload.refs + hashes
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
        val files = docs.entries.associate { (role, source) ->
            val hash = hashes.getValue(role)
            hash to ((source as? BlobSource.OnDisk)?.file ?: FileRef("orders/${id.value}/blobs/${hash.hex}"))
        }
        val updated = entry.copy(
            events = entry.events + event,
            payloads = entry.payloads + draft.payload.filled(refs),
            files = entry.files + files,
        )
        entries.update { it + (id to updated) }
        return Appended(event, refs)
    }

    private fun EventDraft.card(orderNo: Int): Map<String, BlobSource> {
        val issued = payload as? Payload.CardIssued ?: return emptyMap()
        val doc = fakeCard(orderNo, issued.forSeq, issued.shopName, issued.orderLabel)
        return mapOf(BlobRole.CARD to BlobSource.InMemory(doc.canonical))
    }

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

private fun fakeCard(orderNo: Int, forSeq: Int, shopName: String, orderLabel: String): CardDoc {
    val bytes = "fake card|$orderNo|$forSeq|$shopName|$orderLabel".toByteArray()
    return CardDoc(Bytes(bytes), sha256(bytes))
}

/** The payload with the hashes a store fills in. */
private fun Payload.filled(refs: Map<String, Sha256>): Payload = when (this) {
    is Payload.ConsentTicked -> copy(refs = refs)
    is Payload.IntakeCaptured -> copy(surveyHash = fakeHash(0), refs = refs)
    is Payload.ClothConfirmed -> copy(refs = refs)
    is Payload.BoardComputed -> copy(inputsHash = fakeHash(0), refs = refs)
    is Payload.OptionChosen -> copy(refs = refs)
    is Payload.ApprovalShown -> copy(refs = refs)
    is Payload.ApprovedRemotely -> copy(refs = refs)
    is Payload.CardIssued -> copy(refs = refs)
    is Payload.CutRecorded -> copy(refs = refs)
    is Payload.Replanned -> copy(refs = refs)
    is Payload.StalePlanRefused -> copy(refs = refs)
    is Payload.FlawAdded,
    is Payload.OrderEntered,
    is Payload.Approved,
    is Payload.RefusedByCustomer,
    is Payload.OrderCompleted,
    is Payload.OrderStopped,
    -> this.also { check(refs.isEmpty()) { "${javaClass.simpleName} refers to no documents" } }
}

private fun fakeHash(n: Int) = Sha256(n.toString(16).padStart(64, '0'))

/** A file is hashed by its path, because the fakes name files that do not exist. */
private fun BlobSource.hash() = when (this) {
    is BlobSource.InMemory -> sha256(bytes.value)
    is BlobSource.OnDisk -> sha256(file.path.toByteArray())
}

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
        OrderState.READ -> if (EventType.CLOTH_CONFIRMED in before) OrderState.ORDERED else OrderState.READ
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
}

private val open = setOf(OrderState.READ, OrderState.ORDERED, OrderState.DECIDED, OrderState.CUTTING)
