package com.onelastcut.core.model.fakes

import com.onelastcut.core.model.ChainStatus
import com.onelastcut.core.model.ChainWarning
import com.onelastcut.core.model.EventDraft
import com.onelastcut.core.model.EventType
import com.onelastcut.core.model.OrderEvent
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.OrderState
import com.onelastcut.core.model.OrderStore
import com.onelastcut.core.model.Sha256
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** In memory. It enforces the state machine, but its hashes are only sequence numbers and nothing is signed. */
class FakeOrderStore : OrderStore {
    private val lock = Mutex()
    private val timelines = ConcurrentHashMap<OrderId, MutableStateFlow<List<OrderEvent>>>()

    override suspend fun append(orderId: OrderId, draft: EventDraft): OrderEvent = lock.withLock {
        val timeline = flowFor(orderId)
        val events = timeline.value
        checkNotNull(replay(events.map { it.type } + draft.type)) {
            "${draft.type} cannot follow ${events.map { it.type }}"
        }
        val event = OrderEvent(
            orderId = orderId,
            seq = events.size,
            type = draft.type,
            time = draft.time,
            payloadHash = fakeHash(events.size + 1),
            prevHash = fakeHash(events.size),
            eventHash = fakeHash(events.size + 1),
            kid = null,
            signature = null,
        )
        timeline.value = events + event
        event
    }

    override fun timeline(orderId: OrderId): Flow<List<OrderEvent>> = flowFor(orderId)

    override suspend fun verify(orderId: OrderId, deep: Boolean): ChainStatus =
        ChainStatus.Ok(fakeHash(flowFor(orderId).value.size), 0, listOf(ChainWarning.UNSIGNED_APPROVAL))

    override suspend fun recover() = Unit

    private fun flowFor(orderId: OrderId) = timelines.getOrPut(orderId) { MutableStateFlow(emptyList()) }
}

private fun fakeHash(n: Int) = Sha256(n.toString(16).padStart(64, '0'))

/** The state after `events`, or null if they are empty or one of them is illegal where it stands. */
fun replay(events: List<EventType>): OrderState? {
    var state: OrderState? = null
    events.forEachIndexed { i, event -> state = step(state, event, events.take(i)) ?: return null }
    return state
}

private fun step(state: OrderState?, event: EventType, before: List<EventType>): OrderState? = when (event) {
    EventType.CONSENT_TICKED -> OrderState.INTAKE.takeIf { state == null }
    EventType.INTAKE_CAPTURED -> OrderState.READ.takeIf { state == OrderState.INTAKE }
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
