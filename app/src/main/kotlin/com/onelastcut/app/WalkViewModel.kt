package com.onelastcut.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.onelastcut.core.model.OrderEvent
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.OrderState
import com.onelastcut.core.model.fakes.replay
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class WalkState(val order: OrderState?, val events: List<OrderEvent>, val next: WalkStep?) {
    val closed get() = order == OrderState.DONE || order == OrderState.STOPPED
    val canStop get() = next != null && order != null && order != OrderState.INTAKE
}

class WalkViewModel(app: Application) : AndroidViewModel(app) {
    private val graph = (app as OneLastCutApp).graph
    private val taps = Channel<Unit>(Channel.RENDEZVOUS)
    private val current = MutableStateFlow(WalkState(null, emptyList(), null))
    private var walk = newWalk()
    private var running: Job? = null
    private var watching: Job? = null

    val state: StateFlow<WalkState> = current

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
            walk.second.stop()
        }
    }

    fun restart() {
        watching?.cancel()
        walk = newWalk()
        current.value = WalkState(null, emptyList(), null)
        watching = viewModelScope.launch {
            graph.orders.timeline(walk.first).collect { events ->
                current.update { it.copy(order = replay(events.map { e -> e.type }), events = events) }
            }
        }
        running = viewModelScope.launch {
            walk.second.run { step ->
                current.update { it.copy(next = step) }
                taps.receive()
                current.update { it.copy(next = null) }
            }
        }
    }

    private fun newWalk(): Pair<OrderId, OrderWalk> {
        val id = OrderId(UUID.randomUUID().toString())
        return id to OrderWalk(graph, id)
    }
}
