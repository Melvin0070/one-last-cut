package com.onelastcut.app

import com.onelastcut.core.model.CurveMode
import com.onelastcut.core.model.EnteredNudge
import com.onelastcut.core.model.EventType
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.ModelId
import com.onelastcut.core.model.Nudge
import com.onelastcut.core.model.OrderOptions
import com.onelastcut.core.model.OrderState
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VecMm
import com.onelastcut.core.model.VecUm
import com.onelastcut.core.model.fakes.Canned
import com.onelastcut.core.model.fakes.FakeOptionPlanner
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
                OrderState.DECIDED, OrderState.CUTTING, OrderState.CUTTING,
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
    fun `customer gets a separate response screen before approval and simulated cutting`() = runTest {
        val awaitingResponse = mutableListOf<WalkStep>()
        walk.run { step ->
            val id = walk.orderId.value ?: return@run
            val events = graph.orders.timeline(id).first().map { it.type }
            if (EventType.APPROVAL_SHOWN in events && EventType.APPROVED !in events) {
                assertEquals(OrderState.DECIDED, state())
                awaitingResponse += step
            }
        }
        assertEquals(1, awaitingResponse.size)
    }

    @Test
    fun `board without an eligible option never creates an approval or a cut`() = runTest {
        val graph = AppGraph(
            filesDir,
            planner = FakeOptionPlanner(Canned.board.copy(variants = emptyList())),
            plannerVersion = "fake",
        )
        val walk = OrderWalk(graph)
        val steps = mutableListOf<WalkStep>()
        walk.run { steps += it }
        val id = checkNotNull(walk.orderId.value)
        assertEquals(WalkStep.NO_APPROVABLE_OPTION, steps.last())
        assertEquals(EventType.BOARD_COMPUTED, graph.orders.timeline(id).first().last().type)
        assertEquals(OrderState.DECIDED, graph.orders.order(id).first().state)
    }

    @Test
    fun `the order entered event carries the tailor nudge in micrometres`() {
        val nudge = Nudge(PieceId("front"), "CP", VecMm(Mm(3.175), Mm(-6.35)))
        val options = OrderOptions(
            Mm(200.0), emptyList(), emptySet(), emptySet(), setOf(FoldScheme.FLAT), false,
            CurveMode.ENVELOPE, emptySet(), listOf(nudge),
        )
        val entered = with(walk) { options.entered() }
        assertEquals(listOf(EnteredNudge(PieceId("front"), "CP", VecUm(Um(3_175), Um(-6_350)))), entered.nudges)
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
