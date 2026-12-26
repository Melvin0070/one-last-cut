package com.onelastcut.ml

import com.onelastcut.core.model.Backend
import com.onelastcut.core.model.ModelId
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.Tensor
import com.onelastcut.core.model.TensorType
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

class LiteRtProviderTest {
    @Test
    fun `only CPU gets authenticated direct bytes and capture never reopens the asset`() = runTest {
        val engine = FakeInterpreter()
        var opens = 0
        var loads = 0
        val binder = binder(
            Backend.CPU to { bytes ->
                loads++
                assertTrue(bytes.isReadOnly && bytes.isDirect)
                assertEquals(ByteOrder.nativeOrder(), bytes.order())
                assertContentEquals(modelBytes, ByteArray(bytes.remaining()).also { bytes.duplicate().get(it) })
                engine
            },
        )
        val refused = binder.bind(SelfTestAsset(modelId, pin) { byteArrayOf(0).inputStream() }, fixture)
        assertIs<BindResult.SelfTestRefused>(refused)
        assertEquals(0, loads)
        val bound = assertIs<BindResult.Ready>(
            binder.bind(
                SelfTestAsset(modelId, pin) {
                    opens++
                    modelBytes.inputStream()
                },
                fixture,
            ),
        ).model
        assertEquals(Backend.CPU, bound.report.chosen)
        assertEquals(List(2) { TrialOutcome.BackendUnavailable }, bound.report.attempts.take(2).map { it.outcome })
        val output = assertIs<InvocationResult.Ok>(bound.invoke(mapOf("image" to floats(3f))))
        assertEquals(3f, output.outputs.getValue("embedding").data.float)
        assertEquals(1, opens)
        assertEquals(2, loads)
        assertEquals(2, engine.releases)
    }

    @Test
    fun `native ABI disagreement fails at load without executing and releases the handle`() = runTest {
        val engine = FakeInterpreter().apply { outputs = listOf(descriptor("substitute")) }
        val binder = binder(Backend.CPU to { engine })
        val result = assertIs<BindResult.SelfTestRefused>(binder.bind(asset, fixture))
        val report = assertIs<BackendSelfTest.Completed>(result.report)
        val failure = assertIs<TrialOutcome.LoadFailed>(report.attempts.last().outcome)
        assertEquals(LiteRtFault.TensorAbi, assertIs<LiteRtFailure>(failure.cause).fault)
        assertEquals(0, engine.runs)
        assertEquals(1, engine.releases)
    }

    @Test
    fun `failed local linkage is a typed load refusal with no alternate runtime`() = runTest {
        var attempts = 0
        val binder = binder(
            Backend.CPU to {
                attempts++
                throw UnsatisfiedLinkError("synthetic")
            },
        )
        val result = assertIs<BindResult.SelfTestRefused>(binder.bind(asset, fixture))
        val report = assertIs<BackendSelfTest.Completed>(result.report)
        val failure = assertIs<TrialOutcome.LoadFailed>(report.attempts.last().outcome)
        assertEquals(LiteRtFault.RuntimeUnavailable, assertIs<LiteRtFailure>(failure.cause).fault)
        assertEquals(1, attempts)
    }

    @Test
    fun `short native output fails capture and drops the interpreter`() = runTest {
        val engine = FakeInterpreter()
        val binder = binder(Backend.CPU to { engine })
        val model = assertIs<BindResult.Ready>(binder.bind(asset, fixture)).model
        engine.shortOutput = true
        val failure = assertIs<InvocationResult.SessionFailed>(model.invoke(fixture.inputs))
        val run = assertIs<SessionResult.RunFailed>(failure.failure)
        assertEquals(LiteRtFault.TensorAbi, assertIs<LiteRtFailure>(run.cause).fault)
        assertEquals(2, engine.releases)
    }

    @Test
    fun `each backend is opened only by its own opener, in chain order, and the NPU is chosen`() = runTest {
        val opened = mutableListOf<Backend>()
        val engines = Backend.entries.associateWith { FakeInterpreter(it) }
        val binder = binder(
            *Backend.entries.map { backend ->
                backend to { _: ByteBuffer ->
                    opened += backend
                    engines.getValue(backend)
                }
            }.toTypedArray(),
        )
        val bound = assertIs<BindResult.Ready>(binder.bind(asset, fixture)).model
        assertEquals(Backend.entries.toList(), opened.toList())
        assertEquals(Backend.NPU_QNN, bound.report.chosen)
        val npu = bound.report.attempts.first().evidence
        assertEquals(DelegationCounts(10, 10), npu?.delegation)
        assertEquals("synthetic NPU_QNN delegate", npu?.identity?.delegateBuild)

        val output = assertIs<InvocationResult.Ok>(bound.invoke(mapOf("image" to floats(3f))))
        assertEquals(Backend.NPU_QNN, output.selection.backend)
        assertEquals(DelegationCounts(10, 10), output.delegation)
        assertEquals(1, engines.getValue(Backend.GPU).runs)
        assertEquals(1, engines.getValue(Backend.CPU).runs)
    }

    @Test
    fun `a delegate below ninety percent is passed over and the next backend is chosen`() = runTest {
        val binder = binder(
            Backend.NPU_QNN to { FakeInterpreter(Backend.NPU_QNN, DelegationCounts(8, 10)) },
            Backend.GPU to { FakeInterpreter(Backend.GPU, DelegationCounts(9, 10)) },
            Backend.CPU to { FakeInterpreter() },
        )
        val report = assertIs<BindResult.Ready>(binder.bind(asset, fixture)).model.report
        assertEquals(
            TrialOutcome.Assessed(SelfTestEligibility.PartialDelegation),
            report.attempts.first().outcome,
        )
        assertEquals(Backend.GPU, report.chosen)
    }

    @Test
    fun `a delegate that cannot report its node counts is never eligible`() = runTest {
        val binder = binder(
            Backend.GPU to { FakeInterpreter(Backend.GPU, delegation = null) },
            Backend.CPU to { FakeInterpreter() },
        )
        val report = assertIs<BindResult.Ready>(binder.bind(asset, fixture)).model.report
        assertEquals(
            listOf(
                TrialOutcome.BackendUnavailable,
                TrialOutcome.Assessed(SelfTestEligibility.DelegationUnavailable),
                TrialOutcome.Assessed(SelfTestEligibility.Eligible),
            ),
            report.attempts.map { it.outcome },
        )
        assertEquals(Backend.CPU, report.chosen)
    }

    @Test
    fun `a delegated backend with no delegate build fails at load and is released`() = runTest {
        val gpu = FakeInterpreter(Backend.GPU, delegateBuild = " ")
        val binder = binder(Backend.GPU to { gpu }, Backend.CPU to { FakeInterpreter() })
        val report = assertIs<BindResult.Ready>(binder.bind(asset, fixture)).model.report
        val failure = assertIs<TrialOutcome.LoadFailed>(report.attempts[1].outcome)
        assertEquals(LiteRtFault.DelegateUnavailable, assertIs<LiteRtFailure>(failure.cause).fault)
        assertEquals(0, gpu.runs)
        assertEquals(1, gpu.releases)
        assertEquals(Backend.CPU, report.chosen)
    }

    @Test
    fun `a CPU interpreter that reports a delegate is refused`() = runTest {
        val cpu = FakeInterpreter(Backend.CPU, delegateBuild = "unrequested")
        val result = assertIs<BindResult.SelfTestRefused>(binder(Backend.CPU to { cpu }).bind(asset, fixture))
        val report = assertIs<BackendSelfTest.Completed>(result.report)
        val failure = assertIs<TrialOutcome.LoadFailed>(report.attempts.last().outcome)
        assertEquals(LiteRtFault.UnexpectedDelegate, assertIs<LiteRtFailure>(failure.cause).fault)
        assertEquals(0, cpu.runs)
    }

    @Test
    fun `a backend that reports full acceleration without counts is eligible and logs no counts`() = runTest {
        val binder = binder(
            Backend.GPU to { FakeInterpreter(Backend.GPU, FullyAccelerated) },
            Backend.CPU to { FakeInterpreter() },
        )
        val model = assertIs<BindResult.Ready>(binder.bind(asset, fixture)).model
        assertEquals(Backend.GPU, model.report.chosen)
        val output = assertIs<InvocationResult.Ok>(model.invoke(fixture.inputs))
        assertEquals(FullyAccelerated, output.delegation)
    }

    @Test
    fun `an unsupported chip skips the NPU without opening it`() = runTest {
        var npuOpens = 0
        val binder = binder(
            Backend.NPU_QNN to {
                npuOpens++
                FakeInterpreter(Backend.NPU_QNN)
            },
            Backend.CPU to { FakeInterpreter() },
        )
        val report = assertIs<BindResult.Ready>(binder.bind(asset, fixture, qnnUnsupported = true)).model.report
        assertEquals(TrialOutcome.SocUnsupported, report.attempts.first().outcome)
        assertEquals(0, npuOpens)
        assertEquals(Backend.CPU, report.chosen)
    }

    @Test
    fun `capture is refused when the delegate stops covering the graph after the self-test`() = runTest {
        val gpu = FakeInterpreter(Backend.GPU)
        val binder = binder(Backend.GPU to { gpu }, Backend.CPU to { FakeInterpreter() })
        val model = assertIs<BindResult.Ready>(binder.bind(asset, fixture)).model
        gpu.delegation = DelegationCounts(5, 10)
        val refused = assertIs<InvocationResult.BackendRefused>(model.invoke(fixture.inputs))
        assertEquals(
            ProviderRefusal.Delegation(DelegationCounts(5, 10), SelfTestEligibility.PartialDelegation),
            refused.refusal,
        )
    }

    private fun TestScope.binder(vararg openers: Pair<Backend, (ByteBuffer) -> LiteRtInterpreter>) =
        LiteRtBinder(StandardTestDispatcher(testScheduler), { 0 }, contract, mapOf(*openers))

    private class FakeInterpreter(
        backend: Backend = Backend.CPU,
        override var delegation: DelegationEvidence? =
            if (backend == Backend.CPU) null else DelegationCounts(10, 10),
        override val delegateBuild: String? = if (backend == Backend.CPU) null else "synthetic $backend delegate",
    ) : LiteRtInterpreter {
        override val runtimeBuild = "synthetic test boundary"
        override val configuration = "synthetic $backend"
        override val inputs = listOf(descriptor("image"))
        override var outputs = listOf(descriptor("embedding"))
        var runs = 0
        var releases = 0
        var shortOutput = false

        override fun run(inputs: Array<Any>, outputs: Map<Int, ByteBuffer>) {
            runs++
            val value = assertIs<ByteBuffer>(inputs.single())
            assertTrue(value.isDirect)
            if (!shortOutput) outputs.getValue(0).putFloat(value.float)
        }

        override fun close() {
            releases++
        }
    }

    private companion object {
        val modelId = ModelId.MOBILESAM_ENC
        val modelBytes = byteArrayOf(7, 9, 14)
        val pin = Sha256(MessageDigest.getInstance("SHA-256").digest(modelBytes).toHexString())
        val asset = SelfTestAsset(modelId, pin) { modelBytes.inputStream() }
        val contract = InferenceContract(
            mapOf("image" to TensorSpec(TensorType.FLOAT32, listOf(1))),
            mapOf("embedding" to TensorSpec(TensorType.FLOAT32, listOf(1))),
            ReferenceOutputs.Encoder("embedding"),
        )
        val fixture = ReferenceFixture(modelId, pin, mapOf("image" to floats(1f)), mapOf("embedding" to floats(1f)))

        fun descriptor(name: String) = LiteRtTensor(name, TensorType.FLOAT32, listOf(1), listOf(1), 4)

        fun floats(value: Float): Tensor = Tensor(
            TensorType.FLOAT32,
            listOf(1),
            ByteBuffer.allocate(4).order(ByteOrder.nativeOrder()).apply { putFloat(value).flip() },
        )
    }
}
