package com.onelastcut.ml

import com.onelastcut.core.model.Backend
import com.onelastcut.core.model.ModelId
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.Tensor
import com.onelastcut.core.model.TensorType
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class BoundModelTest {
    @Test
    fun `corruption stops before provider and capture loads the same authenticated snapshot`() = runTest {
        val h = Harness(this)
        assertEquals(
            BindResult.SelfTestRefused(BackendSelfTest.AssetRefused(ModelPreflight.Corrupt)),
            h.bind { byteArrayOf(0).inputStream() },
        )
        assertTrue(h.loaded.isEmpty())
        var opened = 0
        val model = assertIs<BindResult.Ready>(
            h.bind {
                (if (++opened == 1) syntheticBytes() else byteArrayOf(0)).inputStream()
            },
        ).model
        assertIs<InvocationResult.Ok>(model.invoke(input(2f)))
        assertEquals(1, opened)
        assertEquals(listOf(Backend.CPU, Backend.CPU), h.loaded)
        assertEquals(h.loaded, h.released)
    }

    @Test
    fun `qualification compares raw output and thermal step-down uses only qualified backends`() = runTest {
        val h = Harness(this).apply {
            available += listOf(Backend.NPU_QNN, Backend.GPU)
            outputs[Backend.GPU] = embedding(0f, 1f)
        }
        val model = assertIs<BindResult.Ready>(h.bind()).model
        assertEquals(Backend.NPU_QNN, model.report.chosen)
        assertEquals(TrialOutcome.Assessed(SelfTestEligibility.ReferenceMismatch), model.report.attempts[1].outcome)
        val result = assertIs<InvocationResult.Ok>(model.invoke(input(2f), EncodeThermal.Moderate))
        assertEquals(EncodeSelection.Ready(Backend.CPU, thermalStepDown = true), result.selection)
        assertEquals(null, result.delegation)
        assertEquals(
            InvocationResult.SelectionRefused(EncodeSelection.ThermalSevere),
            model.invoke(input(2f), EncodeThermal.Severe),
        )
    }

    @Test
    fun `invalid input blocks load and provider drift blocks capture`() = runTest {
        val h = Harness(this).apply { available += Backend.NPU_QNN }
        val model = assertIs<BindResult.Ready>(h.bind()).model
        val invalidInputs = listOf(
            input(Float.NaN),
            embedding(1f, 2f),
            mapOf("image" to tensor(listOf(1, 1), 1f)),
            mapOf("image" to tensor(listOf(1), 1f, 2f)),
        )
        for (invalid in invalidInputs) {
            assertIs<InvocationResult.InvalidInput>(model.invoke(invalid))
        }
        assertEquals(listOf(Backend.NPU_QNN, Backend.CPU), h.loaded)
        h.actual = Backend.CPU
        assertIs<InvocationResult.BackendRefused>(model.invoke(input(2f)))
        h.actual = null
        h.counts = DelegationCounts(8, 10)
        assertIs<InvocationResult.BackendRefused>(model.invoke(input(2f)))
        h.counts = DelegationCounts(9, 10)
        h.outputs[Backend.NPU_QNN] = input(0f)
        assertIs<InvocationResult.InvalidOutput>(model.invoke(input(2f)))
        assertEquals(listOf(Backend.NPU_QNN, Backend.CPU) + List(3) { Backend.NPU_QNN }, h.loaded)
        assertEquals(h.loaded, h.released)
    }

    @Test
    fun `fixture must match verified export and retain a meaningful reference`() = runTest {
        val h = Harness(this)
        assertIs<BindResult.InvalidReference>(h.bind(referencePin = Sha256("a".repeat(64))))
        assertIs<BindResult.InvalidReference>(h.bind(reference = embedding(0f, 0f)))
        assertIs<BindResult.InvalidReference>(h.bind(reference = embedding(Float.POSITIVE_INFINITY, 0f)))
        assertIs<BindResult.InvalidContract>(h.bind(image = spec(Int.MAX_VALUE, Int.MAX_VALUE)))
        assertTrue(h.loaded.isEmpty())
    }

    @Test
    fun `reported execution backend is checked separately from the loaded backend`() = runTest {
        val h = Harness(this).apply {
            available += Backend.NPU_QNN
            executedOn = Backend.CPU
        }
        val model = assertIs<BindResult.Ready>(h.bind()).model
        val wrong = ProviderRefusal.WrongBackend(Backend.NPU_QNN, Backend.CPU)
        assertEquals(TrialOutcome.InvocationRefused(wrong), model.report.attempts.first().outcome)
        assertEquals(Backend.CPU, model.report.chosen)
        h.executedOn = Backend.GPU
        assertEquals(
            InvocationResult.BackendRefused(ProviderRefusal.WrongBackend(Backend.CPU, Backend.GPU)),
            model.invoke(input(2f)),
        )
        assertEquals(h.loaded, h.released)
    }

    @Test
    fun `decoder compares every candidate and owns output across idle and close`() = runTest {
        val h = Harness(this).apply {
            available += Backend.GPU
            outputs[Backend.GPU] = masks(0.5f, 0f, 1f, 1f)
            outputs[Backend.CPU] = masks(0.5f, 0f, 0f, 1f)
        }
        val model = assertIs<BindResult.Ready>(h.bindDecoder()).model
        assertEquals(Backend.CPU, model.report.chosen)
        val match = assertIs<ReferenceMatch.Decoder>(model.report.attempts[1].evidence?.reference)
        assertEquals(0.5, match.maskIou)
        val retained = assertIs<InvocationResult.Ok>(model.invoke(input(2f))).outputs.getValue("masks").data
        h.outputs.getValue(Backend.CPU).getValue("masks").data.putFloat(0, 0f)
        assertEquals(0.5f, retained.getFloat(0))
        assertIs<InvocationResult.Ok>(model.invoke(input(3f)))
        assertEquals(listOf(Backend.GPU, Backend.CPU, Backend.CPU), h.loaded)
        testScheduler.advanceTimeBy(30_000)
        assertEquals(SessionResult.Ok(true), model.expireIdle())
        assertEquals(h.loaded, h.released)
        assertIs<InvocationResult.Ok>(model.invoke(input(4f)))
        assertEquals(SessionResult.Ok(Unit), model.close())
        assertEquals(InvocationResult.Closed, model.invoke(input(5f)))
        assertEquals(h.loaded, h.released)
    }

    private class Harness(scope: TestScope) {
        val available = mutableSetOf(Backend.CPU)
        val outputs = mutableMapOf<Backend, Map<String, Tensor>>()
        val loaded = mutableListOf<Backend>()
        val released = mutableListOf<Backend>()
        var actual: Backend? = null
        var executedOn: Backend? = null
        var counts = DelegationCounts(9, 10)
        private val binder =
            ModelBinder(StandardTestDispatcher(scope.testScheduler), { scope.testScheduler.currentTime }) {
                    _,
                    backend,
                ->
                if (backend !in available) {
                    null
                } else {
                    object : InvocationProvider<Unit> {
                        override suspend fun load(model: VerifiedModel): LoadedInvocation<Unit> {
                            val data = model.bytes()
                            assertTrue(data.isReadOnly)
                            assertContentEquals(syntheticBytes(), ByteArray(data.remaining()).also { data.get(it) })
                            loaded += backend
                            return LoadedInvocation(Unit, actual ?: backend)
                        }

                        override suspend fun run(handle: Unit, input: Map<String, Tensor>): ProviderOutput {
                            val data = input.getValue("image").data
                            assertTrue(data.isReadOnly)
                            assertTrue(data.float >= 1f)
                            return ProviderOutput(
                                outputs[backend] ?: embedding(1f, 0f),
                                executedOn ?: backend,
                                counts.takeUnless { backend == Backend.CPU },
                            )
                        }

                        override fun release(handle: Unit) {
                            released += backend
                        }
                    }
                }
            }

        suspend fun bind(
            referencePin: Sha256 = syntheticPin,
            reference: Map<String, Tensor> = embedding(1f, 0f),
            image: TensorSpec = spec(1),
            open: () -> InputStream? = { syntheticBytes().inputStream() },
        ) = binder.bind(
            SelfTestAsset(ModelId.MOBILESAM_ENC, syntheticPin, open),
            InferenceContract(
                mapOf("image" to image),
                mapOf("embedding" to spec(2)),
                ReferenceOutputs.Encoder("embedding"),
            ),
            ReferenceFixture(ModelId.MOBILESAM_ENC, referencePin, input(1f), reference),
        )

        suspend fun bindDecoder() = binder.bind(
            SelfTestAsset(ModelId.MOBILESAM_DEC, syntheticPin) { syntheticBytes().inputStream() },
            InferenceContract(
                imageSpec,
                mapOf("masks" to spec(2, 1, 2), "scores" to spec(2)),
                ReferenceOutputs.Decoder("masks", "scores"),
            ),
            ReferenceFixture(ModelId.MOBILESAM_DEC, syntheticPin, input(1f), masks(0.5f, 0f, 0f, 1f)),
        )
    }
}

private fun spec(vararg shape: Int) = TensorSpec(TensorType.FLOAT32, shape.toList())
private val imageSpec = mapOf("image" to spec(1))
private fun input(value: Float) = mapOf("image" to tensor(listOf(1), value))
private fun embedding(first: Float, second: Float) = mapOf("embedding" to tensor(listOf(2), first, second))
private fun masks(vararg values: Float) = mapOf(
    "masks" to tensor(listOf(2, 1, 2), *values),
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
