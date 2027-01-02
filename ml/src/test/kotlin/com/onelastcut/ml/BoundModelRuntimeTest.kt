package com.onelastcut.ml

import com.onelastcut.core.model.Backend
import com.onelastcut.core.model.DeviceFacts
import com.onelastcut.core.model.FallbackReason
import com.onelastcut.core.model.ModelId
import com.onelastcut.core.model.Tensor
import com.onelastcut.core.model.TensorType
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class BoundModelRuntimeTest {
    @Test
    fun `checksum mismatch disables the model and never loads it`() = runTest {
        val h = Harness(this) { byteArrayOf(1, 2, 3).inputStream() }
        val result = h.runtime.run(ModelId.MOBILESAM_ENC, input(2f))
        assertEquals("failed:checksum_mismatch", result.facts.delegateStatus)
        assertEquals(FallbackReason.CHECKSUM_MISMATCH, result.facts.fallback)
        assertTrue(result.outputs.isEmpty())
        assertTrue(h.loaded.isEmpty())
        val report = h.runtime.selfTest()
        assertNull(report.chosen.getValue(ModelId.MOBILESAM_ENC))
        assertTrue(report.trials.all { !it.passed && it.reason == FallbackReason.CHECKSUM_MISMATCH })
    }

    @Test
    fun `cpu fallback is reported with the reason and measured times`() = runTest {
        val h = Harness(this)
        val report = h.runtime.selfTest()
        assertEquals(Backend.CPU, report.chosen.getValue(ModelId.MOBILESAM_ENC))
        assertEquals(
            listOf(FallbackReason.DELEGATE_LOAD_FAILED, FallbackReason.DELEGATE_LOAD_FAILED, null),
            report.trials.map { it.reason },
        )
        h.loadMs = 40
        h.runMs = 7
        val first = h.runtime.run(ModelId.MOBILESAM_ENC, input(2f)).facts
        assertEquals("ok", first.delegateStatus)
        assertEquals(listOf(Backend.NPU_QNN, Backend.GPU, Backend.CPU), first.requested)
        assertEquals(Backend.CPU, first.actual)
        assertEquals(FallbackReason.DELEGATE_LOAD_FAILED, first.fallback)
        assertEquals(syntheticPin, first.modelSha256)
        assertEquals("synthetic runtime", first.runtimeVersion)
        assertEquals(7.0, first.runMs)
        // Encoders release after every call (decision 0005), so each run reloads and reports its init time.
        assertEquals(40.0, first.initMs)
        assertEquals(false, first.cacheHit)
    }

    @Test
    fun `idle release frees a decoder handle after 30 seconds`() = runTest {
        val h = Harness(this, model = ModelId.MOBILESAM_DEC)
        assertEquals("ok", h.runtime.run(ModelId.MOBILESAM_DEC, input(2f)).facts.delegateStatus)
        val loads = h.loaded.size
        assertEquals(loads - 1, h.released.size)
        testScheduler.advanceTimeBy(30_000)
        h.runtime.expireIdle()
        assertEquals(loads, h.released.size)
    }

    @Test
    fun `a kept encoder is loaded once for many photos and freed by itself when idle`() = runTest {
        val h = Harness(this, keepEncoder = true)
        h.runtime.selfTest()
        val tested = h.loaded.size
        repeat(5) {
            assertEquals("ok", h.runtime.run(ModelId.MOBILESAM_ENC, input(2f)).facts.delegateStatus)
            testScheduler.advanceTimeBy(29_000)
        }
        assertEquals(tested + 1, h.loaded.size)
        assertEquals(tested, h.released.size)
        // Nobody calls expireIdle here: the runtime has to do it.
        testScheduler.advanceTimeBy(1_001)
        testScheduler.runCurrent()
        assertEquals(h.loaded.size, h.released.size)
        assertEquals("ok", h.runtime.run(ModelId.MOBILESAM_ENC, input(2f)).facts.delegateStatus)
        assertEquals(tested + 2, h.loaded.size)
        h.runtime.close()
        assertEquals(h.loaded.size, h.released.size)
    }

    @Test
    fun `heat moves the encoder one backend down, says so, and leaves nothing loaded on the hotter one`() = runTest {
        val h = Harness(this, keepEncoder = true, backends = listOf(Backend.GPU, Backend.CPU))
        val cool = h.runtime.run(ModelId.MOBILESAM_ENC, input(2f)).facts
        assertEquals(Backend.GPU, cool.actual)
        h.thermalStatus = 2
        val warm = h.runtime.run(ModelId.MOBILESAM_ENC, input(2f)).facts
        assertEquals(Backend.CPU, warm.actual)
        assertEquals(FallbackReason.THERMAL_MODERATE, warm.fallback)
        assertEquals(2, warm.device.thermalStatus)
        assertEquals(h.loaded.count { it == Backend.GPU }, h.released.count { it == Backend.GPU })
        h.thermalStatus = 3
        val hot = h.runtime.run(ModelId.MOBILESAM_ENC, input(2f))
        assertEquals("failed:thermal_severe", hot.facts.delegateStatus)
        assertEquals(FallbackReason.THERMAL_SEVERE, hot.facts.fallback)
        assertTrue(hot.outputs.isEmpty())
        h.thermalStatus = 1
        assertEquals(Backend.GPU, h.runtime.run(ModelId.MOBILESAM_ENC, input(2f)).facts.actual)
    }

    @Test
    fun `heat with no cooler backend refuses the encode and names the heat`() = runTest {
        val h = Harness(this, backends = listOf(Backend.GPU))
        h.thermalStatus = 2
        val result = h.runtime.run(ModelId.MOBILESAM_ENC, input(2f))
        assertEquals("failed:thermal_moderate", result.facts.delegateStatus)
        assertEquals(FallbackReason.THERMAL_MODERATE, result.facts.fallback)
    }

    @Test
    fun `a model with no binder is refused, not faked`() = runTest {
        val result = Harness(this).runtime.run(ModelId.EDGETAM_ENC, input(2f))
        assertEquals("failed:model_outside_chain", result.facts.delegateStatus)
        assertTrue(result.outputs.isEmpty())
    }

    private class Harness(
        private val scope: TestScope,
        val model: ModelId = ModelId.MOBILESAM_ENC,
        keepEncoder: Boolean = false,
        backends: List<Backend> = listOf(Backend.CPU),
        open: () -> InputStream? = { syntheticBytes().inputStream() },
    ) {
        val loaded = mutableListOf<Backend>()
        val released = mutableListOf<Backend>()
        var loadMs = 0L
        var runMs = 0L
        var thermalStatus: Int? = null
        private val dispatcher = StandardTestDispatcher(scope.testScheduler)
        private val clock = { scope.testScheduler.currentTime }
        private val providers = backends.associateWith(::provider)

        private fun provider(backend: Backend) = object : InvocationProvider<Unit> {
            private val own = identity.copy(delegateBuild = "synthetic $backend".takeUnless { backend == Backend.CPU })

            override suspend fun load(model: VerifiedModel): LoadedInvocation<Unit> {
                scope.testScheduler.advanceTimeBy(loadMs)
                loaded += backend
                return LoadedInvocation(Unit, backend, own)
            }

            override suspend fun run(handle: Unit, input: Map<String, Tensor>): ProviderOutput {
                scope.testScheduler.advanceTimeBy(runMs)
                val outputs = if (model == ModelId.MOBILESAM_DEC) masks() else embedding()
                return ProviderOutput(
                    outputs, backend,
                    DelegationCounts(9, 10).takeUnless {
                        backend == Backend.CPU
                    },
                    own,
                )
            }

            override fun release(handle: Unit) {
                released += backend
            }
        }
        private val binder = ModelBinder(dispatcher, clock, keepEncoder) { _, backend -> providers[backend] }
        private val contract = if (model == ModelId.MOBILESAM_DEC) {
            InferenceContract(
                mapOf("image" to spec(1)),
                mapOf("masks" to spec(2, 1, 2), "scores" to spec(2)),
                ReferenceOutputs.Decoder("masks", "scores"),
            )
        } else {
            InferenceContract(
                mapOf("image" to spec(1)),
                mapOf("embedding" to spec(2)),
                ReferenceOutputs.Encoder("embedding"),
            )
        }
        private val reference = if (model == ModelId.MOBILESAM_DEC) masks() else embedding()
        val runtime = BoundModelRuntime(
            binders = mapOf(
                model to suspend {
                    binder.bind(
                        SelfTestAsset(model, syntheticPin, open),
                        contract,
                        ReferenceFixture(model, syntheticPin, input(1f), reference),
                    )
                },
            ),
            device = { DeviceFacts(null, thermalStatus, null, null, "test-soc", "test-phone", 16_384) },
            soc = "test-soc",
            fingerprint = "test",
            releaseScope = scope.backgroundScope,
        )
    }
}

private val identity = ProviderIdentity("synthetic runtime", null, "synthetic configuration")
private fun spec(vararg shape: Int) = TensorSpec(TensorType.FLOAT32, shape.toList())
private fun input(value: Float) = mapOf("image" to tensor(listOf(1), value))
private fun embedding() = mapOf("embedding" to tensor(listOf(2), 1f, 0f))
private fun masks() = mapOf(
    "masks" to tensor(listOf(2, 1, 2), 0f, -4f, -3f, 5f),
    "scores" to tensor(listOf(2), 0.9f, 0.8f),
)
private fun tensor(shape: List<Int>, vararg values: Float) = Tensor(
    TensorType.FLOAT32,
    shape,
    ByteBuffer.allocate(4 * values.size).order(ByteOrder.nativeOrder()).apply {
        values.forEach { putFloat(it) }
        flip()
    },
)
