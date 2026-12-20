package com.onelastcut.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.fakes.FakeRunLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal enum class SampleRoute { HOME, SAMPLE, KIT }

internal enum class SampleStage {
    CONSENT,
    READY,
    SOLVING,
    FAILED,
    RESULTS,
    APPROVAL,
    APPROVED,
    REFUSED,
    MARKING_REHEARSAL,
}

internal data class SampleState(
    val route: SampleRoute = SampleRoute.HOME,
    val stage: SampleStage = SampleStage.CONSENT,
    val consentChecked: Boolean = false,
    val results: List<SyntheticResult> = emptyList(),
    val selected: SyntheticFixture? = null,
) {
    val approvalResult get() = results.singleOrNull { it.fixture == selected && it.canRehearseApproval }
}

internal class SyntheticSampleViewModel(
    private val solveSample: suspend () -> List<SyntheticResult>,
) : ViewModel() {
    constructor() : this({
        // A fresh process-local log per run. Never open the skeleton order or diagnostics stores.
        SyntheticSample.solve(FakeRunLog(), OrderId("synthetic-demo"))
    })

    private val current = MutableStateFlow(SampleState())
    val state = current.asStateFlow()

    fun openSample() = transition(SampleRoute.HOME) { it.copy(route = SampleRoute.SAMPLE) }

    fun openKit() = transition(SampleRoute.HOME) { it.copy(route = SampleRoute.KIT) }

    fun back() {
        val snapshot = current.value
        when {
            snapshot.route != SampleRoute.SAMPLE -> current.value = snapshot.copy(route = SampleRoute.HOME)
            snapshot.stage == SampleStage.MARKING_REHEARSAL ->
                current.value =
                    snapshot.copy(stage = SampleStage.APPROVED)
            snapshot.stage in approvalStages -> showResults()
            else -> current.value = snapshot.copy(route = SampleRoute.HOME)
        }
    }

    fun setConsent(checked: Boolean) = atStage(SampleStage.CONSENT) { it.copy(consentChecked = checked) }

    fun acceptConsent() = atStage(SampleStage.CONSENT) {
        if (it.consentChecked) it.copy(stage = SampleStage.READY) else it
    }

    fun runSolver() {
        val snapshot = current.value
        if (snapshot.route != SampleRoute.SAMPLE ||
            (snapshot.stage != SampleStage.READY && snapshot.stage != SampleStage.FAILED)
        ) {
            return
        }
        current.value = snapshot.copy(stage = SampleStage.SOLVING)
        viewModelScope.launch {
            try {
                val results = solveSample()
                current.value = current.value.copy(stage = SampleStage.RESULTS, results = results)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: RuntimeException) {
                current.value = current.value.copy(stage = SampleStage.FAILED, results = emptyList(), selected = null)
            }
        }
    }

    fun openApproval(fixture: SyntheticFixture) = atStage(SampleStage.RESULTS) { snapshot ->
        if (snapshot.results.any { it.fixture == fixture && it.canRehearseApproval }) {
            snapshot.copy(stage = SampleStage.APPROVAL, selected = fixture)
        } else {
            snapshot
        }
    }

    fun respond(approved: Boolean) = atStage(SampleStage.APPROVAL) {
        if (it.approvalResult ==
            null
        ) {
            it
        } else {
            it.copy(stage = if (approved) SampleStage.APPROVED else SampleStage.REFUSED)
        }
    }

    fun openMarkingRehearsal() = atStage(SampleStage.APPROVED) {
        if (it.approvalResult != null) it.copy(stage = SampleStage.MARKING_REHEARSAL) else it
    }

    fun showResults() = transition(SampleRoute.SAMPLE) {
        if (it.stage in approvalStages) it.copy(stage = SampleStage.RESULTS, selected = null) else it
    }

    fun restart() = atStage(SampleStage.RESULTS) { SampleState(route = SampleRoute.SAMPLE) }

    private inline fun atStage(stage: SampleStage, change: (SampleState) -> SampleState) =
        transition(SampleRoute.SAMPLE) { if (it.stage == stage) change(it) else it }

    private inline fun transition(route: SampleRoute, change: (SampleState) -> SampleState) {
        val snapshot = current.value
        if (snapshot.route == route) current.value = change(snapshot)
    }

    private companion object {
        val approvalStages = setOf(SampleStage.APPROVAL, SampleStage.APPROVED, SampleStage.REFUSED)
    }
}
