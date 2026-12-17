package com.onelastcut.app

import com.onelastcut.core.model.ModelId
import com.onelastcut.core.model.OrderState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest

class OrderWalkTest {
    private val graph = AppGraph()
    private val walk = OrderWalk(graph)

    private suspend fun state() = walk.orderId.value?.let { graph.orders.order(it).first().state }

    @Test
    fun `the walk passes through every working state to done`() = runTest {
        val seen = mutableListOf<OrderState?>()
        walk.run { seen += state() }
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
