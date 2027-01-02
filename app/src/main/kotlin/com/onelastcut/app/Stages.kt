package com.onelastcut.app

import androidx.tracing.Trace
import com.onelastcut.core.model.BackendReport
import com.onelastcut.core.model.InferenceResult
import com.onelastcut.core.model.ModelId
import com.onelastcut.core.model.ModelRuntime
import com.onelastcut.core.model.StageTime
import com.onelastcut.core.model.Tensor
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The work a system trace shows by name, and the run log by time (docs/architecture/07). */
internal enum class Stage(val section: String) {
    ANALYSE("OLC/capture"),
    PREVIEW("OLC/preview"),
    STILL("OLC/still"),
    RECTIFY("OLC/rectify"),
    COLOUR("OLC/colour"),
    MODEL_LOAD("OLC/load"),
    ENCODE("OLC/encode"),
    DECODE("OLC/decode"),
    COMPARE("OLC/compare"),
    SOLVE("OLC/solve"),
    MARKING("OLC/marking"),
    DRAW("OLC/draw"),
    CARD("OLC/card"),
}

/** Work that suspends can resume on another thread, so it needs [beginAsync]. Everything else nests on its thread. */
internal interface SectionTracer {
    fun begin(name: String) = Unit
    fun end() = Unit
    fun beginAsync(name: String, cookie: Int) = Unit
    fun endAsync(name: String, cookie: Int) = Unit
}

internal object SystemTracer : SectionTracer {
    override fun begin(name: String) = Trace.beginSection(name)
    override fun end() = Trace.endSection()
    override fun beginAsync(name: String, cookie: Int) = Trace.beginAsyncSection(name, cookie)
    override fun endAsync(name: String, cookie: Int) = Trace.endAsyncSection(name, cookie)
}

/** Times each stage for the run log and names it in system traces. It keeps durations only, nothing about an order. */
internal class StageTimer(private val nanos: () -> Long = System::nanoTime) {
    /** Off until the app sets it: plain JVM tests have no system trace. */
    @Volatile
    var tracer: SectionTracer = object : SectionTracer {}

    private val cookies = AtomicInteger()
    private val taken = LinkedHashMap<Stage, ArrayDeque<Long>>()
    private val mutableLast = MutableStateFlow(emptyMap<String, StageTime>())

    /** The newest figures of every stage that has run. */
    val last = mutableLast.asStateFlow()

    fun <T> time(stage: Stage, work: () -> T): T {
        val began = nanos()
        tracer.begin(stage.section)
        try {
            return work()
        } finally {
            tracer.end()
            add(stage, nanos() - began)
        }
    }

    suspend fun <T> timeSuspending(stage: Stage, work: suspend () -> T): T {
        val began = nanos()
        val cookie = cookies.incrementAndGet()
        tracer.beginAsync(stage.section, cookie)
        try {
            return work()
        } finally {
            tracer.endAsync(stage.section, cookie)
            add(stage, nanos() - began)
        }
    }

    @Synchronized
    private fun add(stage: Stage, took: Long) {
        val runs = taken.getOrPut(stage) { ArrayDeque() }
        if (runs.size == KEPT) runs.removeFirst()
        runs.addLast(took)
    }

    /** Everything since the last call, in the order of the work. */
    @Synchronized
    fun drain(): List<StageTime> {
        val times = Stage.entries.mapNotNull { stage -> taken[stage]?.let { stageTime(stage.section, it) } }
        taken.clear()
        mutableLast.value += times.associateBy { it.stage }
        return times
    }

    private companion object {
        /** A minute of camera frames fits. A longer aim keeps the newest. */
        const val KEPT = 1_000
    }
}

internal fun stageTime(name: String, nanos: Collection<Long>): StageTime {
    val sorted = nanos.sorted()
    return StageTime(name, sorted.size, sorted.percentile(50) / 1e6, sorted.percentile(95) / 1e6, sorted.last() / 1e6)
}

/** The nearest rank. The list must be sorted and not empty. */
internal fun List<Long>.percentile(share: Int): Long = this[((size * share + 99) / 100 - 1).coerceIn(indices)]

/** One for the process, because the stages run in code that has no order and no screen. */
internal val Stages = StageTimer()

/** Names the model's calls in a trace. The first self-test is the load: it reads, hashes and tries both files. */
internal class TimedRuntime(private val runtime: ModelRuntime) : ModelRuntime by runtime {
    private var loaded = false

    override suspend fun selfTest(): BackendReport {
        if (loaded) return runtime.selfTest()
        return Stages.timeSuspending(Stage.MODEL_LOAD) { runtime.selfTest() }.also { loaded = true }
    }

    override suspend fun run(model: ModelId, inputs: Map<String, Tensor>): InferenceResult {
        val stage = when (model) {
            ModelId.MOBILESAM_ENC, ModelId.EDGETAM_ENC -> Stage.ENCODE
            else -> Stage.DECODE
        }
        return Stages.timeSuspending(stage) { runtime.run(model, inputs) }
    }
}
