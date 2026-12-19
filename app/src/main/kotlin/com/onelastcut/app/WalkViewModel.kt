package com.onelastcut.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.onelastcut.core.model.OrderEvent
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.OrderState
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class WalkState(
    val order: OrderState?,
    val events: List<OrderEvent>,
    val next: WalkStep?,
    val orderId: OrderId? = null,
) {
    val closed get() = order == OrderState.DONE || order == OrderState.STOPPED
    val canStop get() = next != null && order != null && order != OrderState.INTAKE
}

class WalkViewModel(app: Application) : AndroidViewModel(app) {
    private val olc = app as OneLastCutApp
    private val graph = olc.graph
    private val taps = Channel<Unit>(Channel.RENDEZVOUS)
    private val current = MutableStateFlow(WalkState(null, emptyList(), null))
    private var walk = OrderWalk(graph)
    private var running: Job? = null
    private var watching: Job? = null

    val state: StateFlow<WalkState> = current
    internal val runLog = OrderRunLog(graph.runLog)
    internal val usesDiskForSkeletonLog = olc.usesDiskForSkeletonLog
    internal val skeletonLogWriteFailed = olc.skeletonLogWriteFailed

    init {
        restart()
    }

    fun next() {
        taps.trySend(Unit)
    }

    fun stop() {
        if (!current.value.canStop) return
        current.update { it.copy(next = null) }
        viewModelScope.launch {
            running?.cancelAndJoin()
            walk.stop()
        }
    }

    fun restart() {
        watching?.cancel()
        walk = OrderWalk(graph)
        current.value = WalkState(null, emptyList(), null)
        watching = viewModelScope.launch {
            val id = walk.orderId.filterNotNull().first()
            combine(graph.orders.order(id), graph.orders.timeline(id), ::Pair).collect { (order, events) ->
                current.update { it.copy(order = order.state, events = events, orderId = id) }
            }
        }
        running = viewModelScope.launch {
            walk.run { step ->
                current.update { it.copy(next = step) }
                taps.receive()
                current.update { it.copy(next = null) }
            }
        }
    }
}
