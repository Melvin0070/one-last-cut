package com.onelastcut.app

import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.OptionBoard
import com.onelastcut.core.model.OptionPlanner
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.model.fakes.Canned
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class OptionsViewModelTest {
    @Test
    fun `failure after a snapshot clears the board and can be retried`() = withMain { scheduler ->
        var calls = 0
        val model = model {
            if (calls++ == 0) {
                flow {
                    emit(Canned.board)
                    error("Injected stream failure")
                }
            } else {
                flowOf(Canned.board)
            }
        }
        model.start()
        scheduler.runCurrent()
        assertTrue(model.state.value.failed)
        assertFalse(model.state.value.computing)
        assertNull(model.state.value.board)
        model.retry()
        scheduler.runCurrent()
        assertFalse(model.state.value.failed)
        assertFalse(model.state.value.computing)
        assertEquals(Canned.board, model.state.value.board)
    }

    @Test
    fun `empty stream reports unavailable instead of checking forever`() = withMain { scheduler ->
        val model = model { emptyFlow() }
        model.start()
        scheduler.runCurrent()
        assertTrue(model.state.value.failed)
        assertFalse(model.state.value.computing)
        assertNull(model.state.value.board)
    }

    @Test
    fun `retry during collection cancels old stream without clearing new results`() = withMain { scheduler ->
        var calls = 0
        var stopped = false
        val partial = Canned.board.copy(variants = emptyList())
        val model = model {
            if (calls++ == 0) {
                flow {
                    try {
                        emit(partial)
                        awaitCancellation()
                    } finally {
                        stopped = true
                    }
                }
            } else {
                flowOf(Canned.board)
            }
        }
        model.start()
        scheduler.runCurrent()
        assertTrue(model.state.value.computing)
        assertEquals(partial, model.state.value.board)
        model.retry()
        scheduler.runCurrent()
        assertTrue(stopped)
        assertEquals(Canned.board, model.state.value.board)
        assertFalse(model.state.value.computing)
        assertFalse(model.state.value.failed)
    }

    @Test
    fun `selection and comparison reject unverified fits`() = withMain { scheduler ->
        val board = Canned.board
        val first = board.variants.first()
        val fit = first.verdict as Verdict.Fits
        val unproven = first.copy(verdict = fit.copy(basis = fit.basis.copy(proof = Proof.INCOMPLETE)))
        val model = model { flowOf(board.copy(variants = listOf(unproven) + board.variants.drop(1))) }
        model.start()
        scheduler.runCurrent()
        assertFalse(model.select(unproven.variant.id))
        assertTrue(model.select(board.variants[1].variant.id))
        model.compare(unproven.variant.id)
        assertNull(model.state.value.compareWith)
    }

    private fun model(snapshots: () -> Flow<OptionBoard>) = OptionsViewModel(object : OptionPlanner {
        override fun board(cloth: ClothRecord, order: Order, guard: Mm): Flow<OptionBoard> = snapshots()
    })

    private fun withMain(block: (TestCoroutineScheduler) -> Unit) {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            block(dispatcher.scheduler)
        } finally {
            Dispatchers.resetMain()
        }
    }
}
