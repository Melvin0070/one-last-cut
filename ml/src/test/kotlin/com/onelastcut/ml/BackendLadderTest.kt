package com.onelastcut.ml

import com.onelastcut.core.model.Backend
import com.onelastcut.core.model.DeviceFacts
import com.onelastcut.core.model.FallbackReason
import com.onelastcut.core.model.ModelId
import com.onelastcut.core.model.Tensor
import com.onelastcut.core.model.TensorType
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

/** Stand-in providers. No accelerator runs here: what a real GPU does is a phone check. */
@OptIn(ExperimentalCoroutinesApi::class)
class BackendLadderTest {
    /** One backend that this build has. */
    private inner class Fake(
        val backend: Backend,
        val answer: Map<String, Tensor> = embedding(1f, 0f),
        val delegation: DelegationEvidence? = if (backend == Backend.CPU) null else FullyAccelerated,
        val loadFault: Exception? = null,
        val runFault: Exception? = null,
        val releaseFault: Exception? = null,
    ) : InvocationProvider<Unit> {
        private val identity =
            ProviderIdentity("stand-in", "stand-in".takeIf { backend != Backend.CPU }, "stand-in")

        override suspend fun load(model: VerifiedModel): LoadedInvocation<Unit> {
            opened += backend
            loadFault?.let { throw it }
            return LoadedInvocation(Unit, backend, identity)
        }

        override suspend fun run(handle: Unit, input: Map<String, Tensor>): ProviderOutput {
            runFault?.let { throw it }
            return ProviderOutput(answer, backend, delegation, identity)
        }

        override fun release(handle: Unit) {
            releaseFault?.let { throw it }
        }
    }

    private val pin = syntheticPin
    private val opened = mutableListOf<Backend>()

    private fun TestScope.runtime(fakes: List<Fake>, cpuOnly: Boolean, masks: Boolean = false): BoundModelRuntime {
        val model = if (masks) ModelId.MOBILESAM_DEC else ModelId.MOBILESAM_ENC
        val binder = ModelBinder(StandardTestDispatcher(testScheduler), { testScheduler.currentTime }) { _, backend ->
            fakes.firstOrNull { it.backend == backend }
        }
        val contract = if (masks) {
            InferenceContract(
                mapOf("image" to spec(1)), mapOf("masks" to spec(2, 1, 2), "scores" to spec(2)),
                ReferenceOutputs.Decoder("masks", "scores"),
            )
        } else {
            InferenceContract(
                mapOf("image" to spec(1)), mapOf("embedding" to spec(2)), ReferenceOutputs.Encoder("embedding"),
            )
        }
        val fixture =
            ReferenceFixture(model, pin, image, if (masks) decoded(1f) else embedding(1f, 0f))
        val asset = SelfTestAsset(model, pin) { syntheticBytes().inputStream() }
        return BoundModelRuntime(
            mapOf(model to suspend { binder.bind(asset, contract, fixture, cpuOnly = cpuOnly) }),
            { DeviceFacts(null, null, null, null, "soc", "phone", 0) }, "soc", "build", backgroundScope,
        )
    }

    private suspend fun TestScope.ladder(vararg fakes: Fake, cpuOnly: Boolean = false): BackendLadder {
        val runtime = runtime(fakes.toList(), cpuOnly)
        runtime.selfTest()
        return assertNotNull(runtime.ladder(ModelId.MOBILESAM_ENC))
    }

    private fun BackendLadder.at(backend: Backend) = steps.single { it.backend == backend }
    private fun BackendLadder.why(backend: Backend) = at(backend).outcome
    private val cpu get() = Fake(Backend.CPU)
    private fun failure(fault: LiteRtFault, said: String) = LiteRtFailure(fault, IllegalStateException(said))

    @Test
    fun `a GPU that agrees with this phone's CPU is used, and the NPU step says it is not built`() = runTest {
        val ladder = ladder(Fake(Backend.GPU), cpu)
        assertEquals(Backend.entries, ladder.steps.map { it.backend })
        assertEquals(Backend.GPU, ladder.used)
        assertEquals(StepOutcome.NotInBuild, ladder.why(Backend.NPU_QNN))
        assertEquals(StepOutcome.NotNeeded, ladder.why(Backend.CPU))
        assertEquals(AcceleratorShare.All, ladder.at(Backend.GPU).share)
        assertEquals(AcceleratorShare.NoAccelerator, ladder.at(Backend.CPU).share)
        assertContains(assertNotNull(ladder.at(Backend.GPU).agreement), "relative error 0.0000")
    }

    @Test
    fun `a build without a GPU says so and uses the CPU`() = runTest {
        val ladder = ladder(cpu)
        assertEquals(Backend.CPU, ladder.used)
        assertEquals(StepOutcome.NotInBuild, ladder.why(Backend.GPU))
    }

    @Test
    fun `a phone without a GPU is told apart from a GPU that failed`() = runTest {
        val absent = failure(LiteRtFault.AcceleratorAbsent, "no driver")
        val ladder = ladder(Fake(Backend.GPU, loadFault = absent), cpu)
        assertEquals(Backend.CPU, ladder.used)
        assertEquals(StepOutcome.NotOnPhone("no driver"), ladder.why(Backend.GPU))
    }

    @Test
    fun `a GPU that does not load, run or close keeps its reason`() = runTest {
        val fault = failure(LiteRtFault.ModelLoad, "shader\n  refused")
        val load = ladder(Fake(Backend.GPU, loadFault = fault), cpu)
        assertEquals(Backend.CPU, load.used)
        assertContains(assertIs<StepOutcome.LoadFailed>(load.why(Backend.GPU)).detail, "shader refused")
        assertNull(load.at(Backend.GPU).runMs)

        val run = ladder(Fake(Backend.GPU, runFault = failure(LiteRtFault.Execution, "lost device")), cpu)
        assertEquals(Backend.CPU, run.used)
        assertContains(assertIs<StepOutcome.RunFailed>(run.why(Backend.GPU)).detail, "lost device")

        val close = ladder(Fake(Backend.GPU, releaseFault = failure(LiteRtFault.Release, "still held")), cpu)
        assertNull(close.used, "A leaked accelerator stops the ladder")
        assertIs<StepOutcome.ReleaseFailed>(close.why(Backend.GPU))
        assertEquals(StepOutcome.NotTried, close.why(Backend.CPU))
    }

    @Test
    fun `a GPU that passes the reference by its angle alone is refused by this phone's CPU`() = runTest {
        // Twice the length, the same direction: a cosine of 1.
        val runtime = runtime(listOf(Fake(Backend.GPU, embedding(2f, 0f)), cpu), cpuOnly = false)
        val report = runtime.selfTest()
        val ladder = assertNotNull(runtime.ladder(ModelId.MOBILESAM_ENC))
        assertEquals(Backend.CPU, ladder.used)
        val outcome = assertIs<StepOutcome.DiffersFromCpu>(ladder.why(Backend.GPU))
        assertEquals("cosine 1.0000, relative error 1.0000", outcome.detail)
        val trial = report.trials.single { it.backend == Backend.GPU }
        assertEquals(FallbackReason.SELFTEST_MISMATCH, trial.reason)
        // The NPU above it is not in the build, which says less than the GPU's own failure.
        val facts = runtime.run(ModelId.MOBILESAM_ENC, image).facts
        assertEquals(Backend.CPU to FallbackReason.SELFTEST_MISMATCH, facts.actual to facts.fallback)
    }

    @Test
    fun `mask scores of the right sign and the wrong size are refused too`() = runTest {
        val runtime = runtime(
            listOf(Fake(Backend.GPU, decoded(1.5f)), Fake(Backend.CPU, decoded(1f))), cpuOnly = false, masks = true,
        )
        runtime.selfTest()
        val ladder = assertNotNull(runtime.ladder(ModelId.MOBILESAM_DEC))
        assertEquals(Backend.CPU, ladder.used)
        assertContains(assertIs<StepOutcome.DiffersFromCpu>(ladder.why(Backend.GPU)).detail, "relative error 0.5000")
    }

    @Test
    fun `the agreement limit is ten per cent of the length`() = runTest {
        assertEquals(Backend.GPU, ladder(Fake(Backend.GPU, embedding(1.09f, 0f)), cpu).used)
        assertEquals(Backend.CPU, ladder(Fake(Backend.GPU, embedding(1.11f, 0f)), cpu).used)
    }

    @Test
    fun `a wrong answer is held against the reference first`() = runTest {
        val ladder = ladder(Fake(Backend.GPU, embedding(0f, 1f)), cpu)
        assertEquals(Backend.CPU, ladder.used)
        assertContains(assertIs<StepOutcome.DiffersFromReference>(ladder.why(Backend.GPU)).detail, "cosine 0.0000")
    }

    @Test
    fun `no GPU is trusted when this phone's CPU gave nothing to compare it with`() = runTest {
        val wrong = ladder(Fake(Backend.GPU), Fake(Backend.CPU, embedding(0f, 1f)))
        assertNull(wrong.used)
        assertEquals(StepOutcome.NoCpuToCompare, wrong.why(Backend.GPU))
        val failed = ladder(Fake(Backend.GPU), Fake(Backend.CPU, loadFault = LiteRtFailure(LiteRtFault.ModelLoad)))
        assertNull(failed.used)
        assertEquals(StepOutcome.NoCpuToCompare, failed.why(Backend.GPU))
    }

    @Test
    fun `a CPU that does not close leaves the GPU uncompared, not unneeded`() = runTest {
        val stuck = Fake(Backend.CPU, releaseFault = failure(LiteRtFault.Release, "still held"))
        val ladder = ladder(Fake(Backend.GPU), stuck)
        assertNull(ladder.used)
        assertEquals(StepOutcome.NoCpuToCompare, ladder.why(Backend.GPU))
    }

    @Test
    fun `a share that is too small or not reported is never filled in`() = runTest {
        val cases = mapOf(
            DelegationCounts(delegated = 52, total = 775) to AcceleratorShare.Counted(52, 775),
            NotFullyAccelerated to AcceleratorShare.NotAll,
            null to AcceleratorShare.NotReported,
        )
        for ((said, share) in cases) {
            val ladder = ladder(Fake(Backend.GPU, delegation = said), cpu)
            assertEquals(Backend.CPU, ladder.used)
            assertEquals(StepOutcome.NotEnoughShare, ladder.why(Backend.GPU))
            assertEquals(share, ladder.at(Backend.GPU).share)
        }
    }

    @Test
    fun `with the CPU forced no accelerator is opened and the log says who chose`() = runTest {
        val runtime = runtime(listOf(Fake(Backend.GPU), cpu), cpuOnly = true)
        val report = runtime.selfTest()
        val ladder = assertNotNull(runtime.ladder(ModelId.MOBILESAM_ENC))
        assertTrue(opened.all { it == Backend.CPU }, "$opened")
        assertEquals(Backend.CPU, ladder.used)
        assertEquals(StepOutcome.ForcedOff, ladder.why(Backend.GPU))
        assertEquals(StepOutcome.NotInBuild, ladder.why(Backend.NPU_QNN), "What is not built was not forced off")
        assertEquals(FallbackReason.USER_FORCED, report.trials.single { it.backend == Backend.GPU }.reason)
        assertEquals(FallbackReason.USER_FORCED, runtime.run(ModelId.MOBILESAM_ENC, image).facts.fallback)
    }

    @Test
    fun `an NPU provider takes its step with no change to the ladder`() = runTest {
        val ladder = ladder(Fake(Backend.NPU_QNN), Fake(Backend.GPU), cpu)
        assertEquals(Backend.NPU_QNN, ladder.used)
        assertEquals(StepOutcome.NotNeeded, ladder.why(Backend.GPU))
        val fell = ladder(Fake(Backend.NPU_QNN, embedding(3f, 0f)), Fake(Backend.GPU), cpu)
        assertEquals(Backend.GPU, fell.used)
        assertIs<StepOutcome.DiffersFromCpu>(fell.why(Backend.NPU_QNN))
    }

    private val image = mapOf("image" to tensor(listOf(1), 1f))
    private fun spec(vararg shape: Int) = TensorSpec(TensorType.FLOAT32, shape.toList())
    private fun embedding(vararg values: Float) = mapOf("embedding" to tensor(listOf(2), *values))
    private fun decoded(scale: Float) = mapOf(
        "masks" to tensor(listOf(2, 1, 2), scale, -4 * scale, -3 * scale, 5 * scale),
        "scores" to tensor(listOf(2), 0.9f, 0.8f),
    )

    private fun tensor(shape: List<Int>, vararg values: Float) = Tensor(
        TensorType.FLOAT32, shape,
        ByteBuffer.allocate(4 * values.size).order(ByteOrder.nativeOrder()).apply {
            for (value in values) putFloat(value)
            flip()
        },
    )
}
