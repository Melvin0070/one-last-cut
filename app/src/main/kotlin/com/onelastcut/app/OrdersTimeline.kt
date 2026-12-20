package com.onelastcut.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.onelastcut.core.model.OrderEvent
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.OrderStore
import com.onelastcut.core.model.OrderSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the shop is about to delete. Nothing is deleted until [OrdersTimeline.confirmDelete]. */
internal sealed interface DeleteRequest {
    data class One(val order: OrderSummary) : DeleteRequest
    data class All(val count: Int) : DeleteRequest
}

internal data class OrdersTimelineState(
    val orders: List<OrderSummary> = emptyList(),
    val selected: OrderId? = null,
    val events: List<OrderEvent> = emptyList(),
    val confirm: DeleteRequest? = null,
    val deleting: Boolean = false,
    val failed: Boolean = false,
)

/**
 * The order list, one order's timeline, and deletion of one order or all of them. Built only on [OrderStore]: the
 * store's `delete` removes the order's rows and files, and "delete all" is `delete` for every order the store lists.
 */
internal class OrdersTimeline(private val store: OrderStore, private val scope: CoroutineScope) {
    private val current = MutableStateFlow(OrdersTimelineState())
    val state: StateFlow<OrdersTimelineState> = current.asStateFlow()
    private var watchingEvents: Job? = null
    private val pendingAll = linkedSetOf<OrderId>()

    init {
        scope.launch {
            store.orders().collect { orders ->
                current.update { s ->
                    val stillThere = s.selected?.takeIf { id -> orders.any { it.id == id } }
                    s.copy(
                        orders = orders, selected = stillThere,
                        events = if (stillThere ==
                            null
                        ) {
                            emptyList()
                        } else {
                            s.events
                        },
                    )
                }
            }
        }
    }

    fun select(id: OrderId?) {
        watchingEvents?.cancel()
        current.update { it.copy(selected = id, events = emptyList()) }
        if (id == null) return
        watchingEvents = scope.launch {
            store.timeline(id).collect { events ->
                current.update {
                    if (it.selected ==
                        id
                    ) {
                        it.copy(events = events)
                    } else {
                        it
                    }
                }
            }
        }
    }

    fun askDeleteOne(id: OrderId) {
        val order = current.value.orders.firstOrNull { it.id == id } ?: return
        current.update { if (it.deleting) it else it.copy(confirm = DeleteRequest.One(order), failed = false) }
    }

    fun askDeleteAll() {
        val count = current.value.orders.size
        if (count == 0) return
        current.update { if (it.deleting) it else it.copy(confirm = DeleteRequest.All(count), failed = false) }
    }

    fun cancelDelete() = current.update { if (it.deleting) it else it.copy(confirm = null) }

    fun confirmDelete(): Job? {
        val request = current.value.confirm ?: return null
        if (current.value.deleting) return null
        current.update { it.copy(deleting = true, failed = false) }
        return scope.launch {
            val ok = try {
                when (request) {
                    is DeleteRequest.One -> delete(request.order.id)
                    // Read the list again at the tap so an order opened since the dialog is not left behind.
                    is DeleteRequest.All -> {
                        pendingAll.addAll(store.orders().first().map { it.id })
                        for (id in pendingAll.toList()) {
                            delete(id)
                            pendingAll.remove(id)
                        }
                    }
                }
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            current.update { it.copy(deleting = false, confirm = if (ok) null else it.confirm, failed = !ok) }
        }
    }

    private suspend fun delete(id: OrderId) {
        if (current.value.selected == id) select(null)
        store.delete(id)
    }
}

class OrdersTimelineViewModel(app: Application) : AndroidViewModel(app) {
    internal val timeline = OrdersTimeline((app as OneLastCutApp).graph.orders, viewModelScope)
}
