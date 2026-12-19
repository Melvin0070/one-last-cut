package com.onelastcut.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.onelastcut.core.model.OrderEvent
import com.onelastcut.core.model.OrderState
import com.onelastcut.core.model.OrderSummary
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal enum class WalkRoute { HOME, KIT, ORDER, TIMELINE, LOG }

internal data class WalkState(
    val summary: OrderSummary? = null,
    val events: List<OrderEvent> = emptyList(),
    val next: WalkStep? = null,
    val route: WalkRoute = WalkRoute.HOME,
    val consentChecked: Boolean = false,
) {
    val orderId get() = summary?.id
    val closed get() = summary?.state == OrderState.DONE || summary?.state == OrderState.STOPPED
    val canStop get() = next != null && summary?.state in stoppable

    fun allows(step: WalkStep, reply: WalkReply) = route == WalkRoute.ORDER && next == step && when (step) {
        WalkStep.CONSENT -> summary == null && consentChecked && reply == WalkReply.CONTINUE
        WalkStep.CUSTOMER_RESPONSE -> summary?.state == OrderState.DECIDED
        WalkStep.NO_APPROVABLE_OPTION -> false
        WalkStep.CUT, WalkStep.FINISH -> summary?.state == OrderState.CUTTING && reply == WalkReply.CONTINUE
        else -> summary != null && reply == WalkReply.CONTINUE
    }

    private companion object {
        val stoppable = setOf(OrderState.READ, OrderState.ORDERED, OrderState.DECIDED, OrderState.CUTTING)
    }
}

class WalkViewModel(app: Application) : AndroidViewModel(app) {
    private val olc = app as OneLastCutApp
    private val graph = olc.graph
    private val current = MutableStateFlow(WalkState())
    private var walk = OrderWalk(graph)
    private var running: Job? = null
    private var watching: Job? = null
    private var pending: CompletableDeferred<WalkReply>? = null

    internal val state: StateFlow<WalkState> = current
    internal val runLog = OrderRunLog(graph.runLog)
    internal val usesDiskForSkeletonLog = olc.usesDiskForSkeletonLog
    internal val skeletonLogWriteFailed = olc.skeletonLogWriteFailed

    internal fun respond(step: WalkStep, reply: WalkReply = WalkReply.CONTINUE) {
        val snapshot = current.value
        if (!snapshot.allows(step, reply)) return
        val response = pending ?: return
        current.value = snapshot.copy(next = null)
        response.complete(reply)
    }

    internal fun setConsent(checked: Boolean) {
        current.update {
            if (it.route == WalkRoute.ORDER &&
                it.next == WalkStep.CONSENT
            ) {
                it.copy(consentChecked = checked)
            } else {
                it
            }
        }
    }

    internal fun openOrder() {
        val snapshot = current.value
        if (snapshot.route != WalkRoute.HOME) return
        if (running == null) {
            startWalk()
        } else {
            current.value = snapshot.copy(route = if (snapshot.closed) WalkRoute.TIMELINE else WalkRoute.ORDER)
        }
    }

    internal fun newOrder() {
        if (current.value.route == WalkRoute.HOME && current.value.closed && running?.isCompleted == true) startWalk()
    }

    internal fun openKit() = navigate(WalkRoute.HOME, WalkRoute.KIT)

    internal fun openTimeline() {
        if (current.value.orderId != null) navigate(WalkRoute.ORDER, WalkRoute.TIMELINE)
    }

    internal fun openLog() {
        if (current.value.orderId != null) navigate(WalkRoute.TIMELINE, WalkRoute.LOG)
    }

    internal fun back() = current.update {
        it.copy(
            route = when (it.route) {
                WalkRoute.HOME, WalkRoute.ORDER, WalkRoute.KIT -> WalkRoute.HOME
                WalkRoute.TIMELINE -> if (it.closed) WalkRoute.HOME else WalkRoute.ORDER
                WalkRoute.LOG -> WalkRoute.TIMELINE
            },
        )
    }

    private fun navigate(from: WalkRoute, to: WalkRoute) = current.update {
        if (it.route ==
            from
        ) {
            it.copy(route = to)
        } else {
            it
        }
    }

    internal fun stop() {
        if (!current.value.canStop || current.value.route != WalkRoute.ORDER) return
        current.update { it.copy(next = null) }
        val active = running
        running = viewModelScope.launch {
            active?.cancelAndJoin()
            walk.stop()
        }
    }

    private fun startWalk() {
        watching?.cancel()
        walk = OrderWalk(graph)
        val active = walk
        current.value = WalkState(route = WalkRoute.ORDER)
        watching = viewModelScope.launch {
            val id = active.orderId.filterNotNull().first()
            combine(graph.orders.order(id), graph.orders.timeline(id), ::Pair).collect { (summary, events) ->
                current.update {
                    val updated = it.copy(summary = summary, events = events)
                    if (updated.closed &&
                        it.route == WalkRoute.ORDER
                    ) {
                        updated.copy(route = WalkRoute.TIMELINE)
                    } else {
                        updated
                    }
                }
            }
        }
        running = viewModelScope.launch {
            active.runInteractive { step ->
                val response = CompletableDeferred<WalkReply>()
                pending = response
                current.update { it.copy(next = step) }
                try {
                    response.await()
                } finally {
                    pending = null
                }
            }
        }
    }
}
