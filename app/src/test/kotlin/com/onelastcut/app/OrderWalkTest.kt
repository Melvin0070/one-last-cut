package com.onelastcut.app

import com.onelastcut.core.model.ModelId
import com.onelastcut.core.model.OrderState
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest

class OrderWalkTest {
    private val filesDir = createTempDirectory().toFile()
    private val graph = AppGraph(filesDir)
    private val walk = OrderWalk(graph)

    @AfterTest
    fun deleteFiles() {
        filesDir.deleteRecursively()
    }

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
        val rows = OrderRunLog(graph.runLog).availableRows(checkNotNull(walk.orderId.value))
        assertEquals(
            listOf(R.string.log_capture_gate, R.string.log_rectify, R.string.log_capture_gate, R.string.log_rectify),
            rows.map { it.kind },
        )
        assertEquals(List(4) { R.string.log_passed }, rows.map { it.status })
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
