package com.onelastcut.app

import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.fakes.FakeRunLog
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SyntheticSampleNavigationTest {
    @Test
    fun `consent does not approve and proven no fit cannot enter review`() {
        exercise(SyntheticSample.DEFAULT_BUDGET) { model ->
            model.openApproval(SyntheticFixture.REMNANT)
            model.respond(approved = true)
            assertEquals(SampleStage.RESULTS, model.state.value.stage)
            assertNull(model.state.value.approvalResult)

            model.openApproval(SyntheticFixture.SLEEVE_5)
            assertEquals(SampleStage.APPROVAL, model.state.value.stage)
            assertTrue(model.state.value.approvalResult!!.canRehearseApproval)
            model.respond(approved = false)
            assertEquals(SampleStage.REFUSED, model.state.value.stage)
            model.respond(approved = true)
            assertEquals(SampleStage.REFUSED, model.state.value.stage)
            model.back()
            model.openApproval(SyntheticFixture.SLEEVE_5)
            model.respond(approved = true)
            assertEquals(SampleStage.APPROVED, model.state.value.stage)
            model.back()
            model.restart()
            assertEquals(SampleStage.CONSENT, model.state.value.stage)
            assertFalse(model.state.value.consentChecked)
            assertTrue(model.state.value.results.isEmpty())
        }
    }

    @Test
    fun `budget exhaustion never opens review for either sample`() {
        exercise(Budget(0, 0)) { model ->
            for (fixture in SyntheticFixture.entries) {
                model.openApproval(fixture)
                model.respond(approved = true)
                assertEquals(SampleStage.RESULTS, model.state.value.stage)
                assertNull(model.state.value.approvalResult)
            }
        }
    }

    @Test
    fun `unexpected runner failure cannot approve and allows a fresh solve`() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            var calls = 0
            val model = SyntheticSampleViewModel {
                if (calls++ == 0) error("Injected runner failure")
                emptyList()
            }
            model.openSample()
            model.setConsent(true)
            model.acceptConsent()
            model.runSolver()
            dispatcher.scheduler.runCurrent()
            assertEquals(SampleStage.FAILED, model.state.value.stage)
            model.openApproval(SyntheticFixture.SLEEVE_5)
            model.respond(approved = true)
            assertNull(model.state.value.approvalResult)
            assertEquals(SampleStage.FAILED, model.state.value.stage)
            model.runSolver()
            dispatcher.scheduler.runCurrent()
            assertEquals(2, calls)
            assertEquals(SampleStage.RESULTS, model.state.value.stage)
        } finally {
            Dispatchers.resetMain()
        }
    }

    private fun exercise(budget: Budget, checkResults: (SyntheticSampleViewModel) -> Unit) {
        val results =
            runBlocking { SyntheticSample.solve(FakeRunLog(), OrderId("navigation"), budget) }
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            var calls = 0
            val model = SyntheticSampleViewModel {
                calls++
                results
            }
            model.openSample()
            model.runSolver()
            model.acceptConsent()
            assertEquals(SampleStage.CONSENT, model.state.value.stage)
            assertEquals(0, calls)
            model.setConsent(true)
            model.acceptConsent()
            assertEquals(SampleStage.READY, model.state.value.stage)
            model.runSolver()
            assertEquals(SampleStage.SOLVING, model.state.value.stage)
            model.runSolver()
            dispatcher.scheduler.runCurrent()
            assertEquals(1, calls)
            assertEquals(SampleStage.RESULTS, model.state.value.stage)
            checkResults(model)
        } finally {
            Dispatchers.resetMain()
        }
    }
}
