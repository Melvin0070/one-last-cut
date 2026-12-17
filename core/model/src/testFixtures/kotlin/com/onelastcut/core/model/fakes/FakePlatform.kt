package com.onelastcut.core.model.fakes

import com.onelastcut.core.model.Backend
import com.onelastcut.core.model.BackendReport
import com.onelastcut.core.model.DeviceFacts
import com.onelastcut.core.model.InferenceFacts
import com.onelastcut.core.model.InferenceResult
import com.onelastcut.core.model.InferenceTimings
import com.onelastcut.core.model.LogEntry
import com.onelastcut.core.model.ModelId
import com.onelastcut.core.model.ModelRuntime
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.RunLog
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.Speaker
import com.onelastcut.core.model.SpokenText
import com.onelastcut.core.model.Tensor
import java.util.Locale
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** Echoes its inputs as outputs, so a caller's tensor plumbing can be tested but not its post-processing. */
class FakeModelRuntime : ModelRuntime {
    override suspend fun selfTest(): BackendReport = Canned.backendReport
    override suspend fun warm(model: ModelId) = Unit
    override suspend fun run(model: ModelId, inputs: Map<String, Tensor>) = InferenceResult(
        outputs = inputs,
        facts = InferenceFacts(
            modelSha256 = Sha256("0".repeat(64)),
            runtimeVersion = "fake",
            delegateVersion = null,
            requested = listOf(Backend.CPU),
            actual = Backend.CPU,
            delegateStatus = "ok",
            fallback = null,
            nodesDelegated = 0,
            nodesTotal = 0,
            cacheHit = false,
            timings = InferenceTimings(0.0, 0.0, 0.0, 0.0),
            device = DeviceFacts(null, null, null, null, "demo-soc", "demo-phone", 16_384),
        ),
    )
    override fun release(model: ModelId) = Unit
}

/** Silent; `said` is what would have been spoken. */
class FakeSpeaker : Speaker {
    private val spoken = mutableListOf<SpokenText>()
    val said: List<SpokenText> get() = spoken.toList()

    override fun say(step: SpokenText, locale: Locale) {
        spoken += step
    }
}

class FakeRunLog : RunLog {
    private val entries = MutableStateFlow(emptyList<LogEntry>())

    override fun record(entry: LogEntry) = entries.update { it + entry }
    override fun forOrder(orderId: OrderId): Flow<List<LogEntry>> =
        entries.map { all -> all.filter { it.orderId == orderId } }
}
