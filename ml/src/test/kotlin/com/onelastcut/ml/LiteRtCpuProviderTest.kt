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
import kotlinx.coroutines.test.runTest

class LiteRtCpuProviderTest {
    @Test
    fun `only CPU gets authenticated direct bytes and capture never reopens the asset`() = runTest {
        val engine = FakeInterpreter()
        var opens = 0
        var loads = 0
        val binder = LiteRtCpuBinder(StandardTestDispatcher(testScheduler), { 0 }, contract) { bytes ->
            loads++
            assertTrue(bytes.isReadOnly && bytes.isDirect)
            assertEquals(ByteOrder.nativeOrder(), bytes.order())
            assertContentEquals(modelBytes, ByteArray(bytes.remaining()).also { bytes.duplicate().get(it) })
            engine
        }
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
        val binder = LiteRtCpuBinder(StandardTestDispatcher(testScheduler), { 0 }, contract) { engine }
        val result = assertIs<BindResult.SelfTestRefused>(binder.bind(asset, fixture))
        val report = assertIs<BackendSelfTest.Completed>(result.report)
        val failure = assertIs<TrialOutcome.LoadFailed>(report.attempts.last().outcome)
        assertEquals(LiteRtCpuFault.TensorAbi, assertIs<LiteRtCpuFailure>(failure.cause).fault)
        assertEquals(0, engine.runs)
        assertEquals(1, engine.releases)
    }

    @Test
    fun `failed local linkage is a typed load refusal with no alternate runtime`() = runTest {
        var attempts = 0
        val binder = LiteRtCpuBinder(StandardTestDispatcher(testScheduler), { 0 }, contract) {
            attempts++
            throw UnsatisfiedLinkError("synthetic")
        }
        val result = assertIs<BindResult.SelfTestRefused>(binder.bind(asset, fixture))
        val report = assertIs<BackendSelfTest.Completed>(result.report)
        val failure = assertIs<TrialOutcome.LoadFailed>(report.attempts.last().outcome)
        assertEquals(LiteRtCpuFault.RuntimeUnavailable, assertIs<LiteRtCpuFailure>(failure.cause).fault)
        assertEquals(1, attempts)
    }

    @Test
    fun `short native output fails capture and drops the interpreter`() = runTest {
        val engine = FakeInterpreter()
        val binder = LiteRtCpuBinder(StandardTestDispatcher(testScheduler), { 0 }, contract) { engine }
        val model = assertIs<BindResult.Ready>(binder.bind(asset, fixture)).model
        engine.shortOutput = true
        val failure = assertIs<InvocationResult.SessionFailed>(model.invoke(fixture.inputs))
        val run = assertIs<SessionResult.RunFailed>(failure.failure)
        assertEquals(LiteRtCpuFault.TensorAbi, assertIs<LiteRtCpuFailure>(run.cause).fault)
        assertEquals(2, engine.releases)
    }

    private class FakeInterpreter : LiteRtCpuInterpreter {
        override val runtimeBuild = "synthetic test boundary"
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

        fun descriptor(name: String) = LiteRtCpuTensor(name, TensorType.FLOAT32, listOf(1), listOf(1), 4)

        fun floats(value: Float): Tensor = Tensor(
            TensorType.FLOAT32,
            listOf(1),
            ByteBuffer.allocate(4).order(ByteOrder.nativeOrder()).apply { putFloat(value).flip() },
        )
    }
}
