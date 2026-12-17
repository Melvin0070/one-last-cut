package com.onelastcut.app

import com.onelastcut.core.model.ModelId
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.OrderState
import com.onelastcut.core.model.fakes.replay
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest

class OrderWalkTest {
    private val graph = AppGraph()
    private val id = OrderId("o1")

    private suspend fun state() = replay(graph.orders.timeline(id).first().map { it.type })

    @Test
    fun `the walk passes through every working state to done`() = runTest {
        val seen = mutableListOf<OrderState?>()
        OrderWalk(graph, id).run { seen += state() }
        assertEquals(
            listOf(
                null, OrderState.INTAKE, OrderState.READ, OrderState.READ, OrderState.ORDERED, OrderState.DECIDED,
                OrderState.CUTTING, OrderState.CUTTING,
            ),
            seen,
        )
        assertEquals(OrderState.DONE, state())
    }

    @Test
    fun `the tailor can stop a decided order`() = runTest {
        val walk = OrderWalk(graph, id)
        launch { walk.run { if (it == WalkStep.APPROVE) throw CancellationException("stopped") } }.join()
        walk.stop()
        assertEquals(OrderState.STOPPED, state())
    }

    @Test
    fun `the graph reports a backend for both round 2 models`() = runTest {
        val chosen = graph.models.selfTest().chosen
        assertNotNull(chosen[ModelId.MOBILESAM_ENC])
        assertNotNull(chosen[ModelId.MOBILESAM_DEC])
    }
}
