package com.onelastcut.app

import com.onelastcut.core.model.Backend
import com.onelastcut.core.model.BackendReport
import com.onelastcut.core.model.LogEntry
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** The self-test of the installed model, asked for on the phone check. [fault] is null when both models can run. */
internal data class ModelTest(
    val fault: CheckFault?,
    val cause: String? = null,
    val backends: BackendRun? = null,
    val report: BackendReport? = null,
)

internal sealed interface ModelTestState {
    data object NotRun : ModelTestState
    data object Running : ModelTestState
    data class Done(val test: ModelTest) : ModelTestState
}

/** What the phone check shows and offers about the model. */
internal class ModelTester(
    private val checker: ClothChecker,
    val preference: BackendPreference,
    val inBuild: Set<Backend>,
    private val scope: CoroutineScope,
    private val record: (LogEntry) -> Unit,
) {
    private val current = MutableStateFlow<ModelTestState>(ModelTestState.NotRun)
    val state = current.asStateFlow()

    /** Runs past the screen that asked: a native call cannot be stopped, and its result is still worth showing. */
    fun start() {
        val before = current.value
        if (before == ModelTestState.Running || !current.compareAndSet(before, ModelTestState.Running)) return
        scope.launch { run() }
    }

    private suspend fun run() {
        var result: ModelTestState = ModelTestState.NotRun
        // Written first, because a native crash leaves nothing else.
        record(LogEntry.BackendPath(Clock.System.now(), null, null, STARTED))
        try {
            val test = checker.selfTest()
            val now = Clock.System.now()
            test.report?.let { record(LogEntry.BackendSelfTest(now, null, null, it)) }
            result = ModelTestState.Done(test)
            record(LogEntry.BackendPath(now, null, null, result.exported()))
        } finally {
            current.value = result
        }
    }
}

private const val STARTED = "AI model: self-test started"

internal fun ModelTestState.exported(): String = when (this) {
    ModelTestState.NotRun -> "AI model: self-test not run"
    ModelTestState.Running -> "AI model: self-test still running"
    is ModelTestState.Done -> {
        val said = listOfNotNull(test.fault?.name ?: "self-test passed", test.cause, test.backends?.logged())
        "AI model (test model, not approved): " + said.joinToString(". ")
    }
}
