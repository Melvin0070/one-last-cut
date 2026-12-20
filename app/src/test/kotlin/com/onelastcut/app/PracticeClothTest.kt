package com.onelastcut.app

import com.onelastcut.core.model.CaptureConfig
import com.onelastcut.core.model.CaptureController
import com.onelastcut.core.model.CaptureResult
import com.onelastcut.core.model.GateState
import com.onelastcut.core.model.fakes.FakeOrderStore
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class PracticeClothTest {
    private val filesDir = createTempDirectory().toFile()

    /** Fails the test if anything opens the camera. */
    private object NoCamera : CaptureController {
        override val gates: Flow<GateState> = emptyFlow()
        override fun start(config: CaptureConfig) = error("practice opened the camera")
        override suspend fun capture(): CaptureResult = error("practice opened the camera")
        override fun stop() = Unit
    }

    private val orders = FakeOrderStore(filesDir)
    private val graph = AppGraph(filesDir, capture = NoCamera, orders = orders)

    /** The real planner searches off the main thread, so each step is awaited before it is asserted. */
    private fun PracticeViewModel.settled(action: () -> Unit) {
        action()
        runBlocking { withTimeout(30_000) { state.first { it.step != PracticeStep.WORKING } } }
    }

    @AfterTest
    fun cleanUp() {
        Dispatchers.resetMain()
        filesDir.deleteRecursively()
    }

    @Test
    fun `every practice screen is reachable with no camera and no customer order`() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val model = PracticeViewModel(graph)
        val seen = mutableListOf(model.state.value.step)
        fun step(action: () -> Unit) {
            model.settled(action)
            seen += model.state.value.step
        }
        step(model::start)
        step(model::confirmReading)
        step(model::checkCloth)
        val option = model.state.value.approvable.first()
        step { model.choose(option) }
        step { model.respond(approved = false) }
        step { model.choose(option) }
        step { model.respond(approved = true) }
        step(model::photoAfterCut)
        assertEquals(
            listOf(
                PracticeStep.CHOOSE, PracticeStep.READING, PracticeStep.PIECES, PracticeStep.BOARD,
                PracticeStep.APPROVAL, PracticeStep.BOARD, PracticeStep.APPROVAL, PracticeStep.MARKING,
                PracticeStep.RECHECK,
            ),
            seen,
        )
        assertIs<RecheckOutcome.StillFits>(model.state.value.recheck?.outcome)
        assertTrue(runBlocking { orders.orders().first() }.isEmpty(), "practice must not save a customer order")
        step(model::backToBoard)
        assertEquals(PracticeStep.BOARD, model.state.value.step)
    }

    @Test
    fun `marking cannot start without the customer's approval`() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val model = PracticeViewModel(graph)
        model.settled(model::start)
        model.settled(model::confirmReading)
        model.settled(model::checkCloth)
        model.settled(model::photoAfterCut)
        assertEquals(PracticeStep.BOARD, model.state.value.step)
        model.choose(model.state.value.approvable.first())
        model.settled(model::photoAfterCut)
        assertEquals(PracticeStep.APPROVAL, model.state.value.step)
    }

    @Test
    fun `options that need a join or do not fit cannot be approved in practice`() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val model = PracticeViewModel(graph)
        model.settled(model::start)
        model.settled(model::confirmReading)
        model.settled(model::checkCloth)
        val board = checkNotNull(model.state.value.board)
        board.variants.filterNot { it in model.state.value.approvable }.forEach {
            model.choose(it)
            assertEquals(PracticeStep.BOARD, model.state.value.step)
        }
    }
}
