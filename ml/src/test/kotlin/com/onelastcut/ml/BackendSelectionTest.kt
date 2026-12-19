package com.onelastcut.ml

import com.onelastcut.core.model.Backend
import com.onelastcut.core.model.ModelId
import java.io.IOException
import java.io.InputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class BackendSelectionTest {
    @Test
    fun `corrupt and unavailable assets stop before any backend is requested`() = runTest {
        val harness = Harness()
        val corrupt = harness.selector.selfTest(asset = asset { byteArrayOf(0).inputStream() })
        assertEquals(BackendSelfTest.AssetRefused(ModelPreflight.Corrupt), corrupt)
        val unavailable = harness.selector.selfTest(asset = asset { null })
        assertEquals(BackendSelfTest.AssetRefused(ModelPreflight.Unavailable), unavailable)
        assertTrue(harness.events.isEmpty())
    }

    @Test
    fun `self-test reports all candidates in priority order and selects the first eligible backend`() = runTest {
        val harness = Harness()
        val report = assertIs<BackendSelfTest.Completed>(harness.selector.selfTest(asset()))
        assertEquals(Backend.NPU_QNN, report.chosen)
        assertEquals(chain, report.attempts.map { it.backend })
        val eligible = TrialOutcome.Assessed(SelfTestEligibility.Eligible)
        assertEquals(List(3) { eligible }, report.attempts.map { it.outcome })
        assertEquals(
            chain.flatMap { listOf("prepare:$it", "load:$it", "run:$it", "release:$it") },
            harness.events,
        )
    }

    @Test
    fun `unsupported QNN and partial GPU delegation are explicit before choosing CPU`() = runTest {
        val harness = Harness().apply {
            evidence[Backend.GPU] = TrialEvidence(ReferenceMatch.Encoder(1.0), DelegationCounts(89, 100))
        }
        val report = assertIs<BackendSelfTest.Completed>(harness.selector.selfTest(asset(), qnnUnsupported = true))
        assertEquals(Backend.CPU, report.chosen)
        assertEquals(
            listOf(
                TrialOutcome.SocUnsupported,
                TrialOutcome.Assessed(SelfTestEligibility.PartialDelegation),
                TrialOutcome.Assessed(SelfTestEligibility.Eligible),
            ),
            report.attempts.map { it.outcome },
        )
        assertEquals(listOf(Backend.GPU, Backend.CPU), harness.prepared)
        assertEquals(DelegationCounts(89, 100), report.attempts[1].evidence?.delegation)
    }

    @Test
    fun `unavailable client and expected load or run failures cannot select a backend`() = runTest {
        val runFailure = IOException("synthetic run fault")
        val harness = Harness().apply {
            unavailable += Backend.NPU_QNN
            loadFailure[Backend.GPU] = IOException("synthetic load fault")
            this.runFailure[Backend.CPU] = runFailure
        }
        val report = assertIs<BackendSelfTest.Completed>(harness.selector.selfTest(asset()))
        assertEquals(null, report.chosen)
        assertEquals(TrialOutcome.BackendUnavailable, report.attempts[0].outcome)
        assertSame(
            harness.loadFailure[Backend.GPU],
            assertIs<TrialOutcome.LoadFailed>(report.attempts[1].outcome).cause,
        )
        assertSame(runFailure, assertIs<TrialOutcome.RunFailed>(report.attempts[2].outcome).cause)
        assertEquals(listOf("release:CPU"), harness.events.filter { it.startsWith("release:") })
    }

    @Test
    fun `reference mismatch may fall back`() = runTest {
        val mismatch = Harness().apply {
            evidence[Backend.NPU_QNN] = TrialEvidence(ReferenceMatch.Encoder(0.99), DelegationCounts(90, 100))
        }
        val completed = assertIs<BackendSelfTest.Completed>(mismatch.selector.selfTest(asset()))
        assertEquals(Backend.GPU, completed.chosen)
        assertEquals(TrialOutcome.Assessed(SelfTestEligibility.ReferenceMismatch), completed.attempts.first().outcome)
    }

    @Test
    fun `missing invalid or wrong-kind NPU evidence rejects only NPU`() = runTest {
        for ((reference, refusal) in invalidReferenceCases) {
            val harness = Harness().apply { evidence[Backend.NPU_QNN] = TrialEvidence(reference, null) }
            val report = assertIs<BackendSelfTest.Completed>(harness.selector.selfTest(asset()))
            assertEquals(TrialOutcome.Assessed(refusal), report.attempts.first().outcome)
            assertEquals(Backend.GPU, report.chosen)
            assertEquals(chain, harness.prepared)
            assertEquals(chain.map { "release:$it" }, harness.events.filter { it.startsWith("release:") })
        }
    }

    @Test
    fun `missing invalid or wrong-kind GPU evidence preserves the earlier eligible NPU`() = runTest {
        for ((reference, refusal) in invalidReferenceCases) {
            val harness = Harness().apply { evidence[Backend.GPU] = TrialEvidence(reference, null) }
            val report = assertIs<BackendSelfTest.Completed>(harness.selector.selfTest(asset()))
            assertEquals(TrialOutcome.Assessed(refusal), report.attempts[1].outcome)
            assertEquals(Backend.NPU_QNN, report.chosen)
            assertEquals(chain, harness.prepared)
        }
    }

    @Test
    fun `a terminal cleanup failure discards any provisional winner and preserves the run failure`() = runTest {
        val runFault = IOException("synthetic run fault")
        val cleanupFault = IOException("synthetic cleanup fault")
        val harness = Harness().apply {
            runFailure[Backend.GPU] = runFault
            releaseFailure[Backend.GPU] = cleanupFault
        }
        val aborted = assertIs<BackendSelfTest.Aborted>(harness.selector.selfTest(asset()))
        assertEquals(listOf(Backend.NPU_QNN, Backend.GPU), harness.prepared)
        val refused = assertIs<TrialOutcome.ReleaseFailed>(aborted.attempts.last().outcome)
        assertSame(runFault, refused.runFailure)
        assertSame(cleanupFault, refused.cause)
        assertEquals(1, harness.events.count { it == "release:GPU" })
    }

    @Test
    fun `failed cleanup after matching output also prevents selection`() = runTest {
        val harness = Harness().apply { releaseFailure[Backend.NPU_QNN] = IOException("synthetic cleanup fault") }
        val aborted = assertIs<BackendSelfTest.Aborted>(harness.selector.selfTest(asset()))
        assertIs<TrialOutcome.ReleaseFailed>(aborted.attempts.single().outcome)
        assertEquals(listOf(Backend.NPU_QNN), harness.prepared)
    }

    @Test
    fun `cancellation from a test run releases the handle without trying a fallback`() = runTest {
        val harness = Harness().apply { cancelRun = true }
        assertFailsWith<CancellationException> { harness.selector.selfTest(asset()) }
        assertEquals(listOf(Backend.NPU_QNN), harness.prepared)
        assertEquals("release:NPU_QNN", harness.events.last())
    }

    @Test
    fun `thermal encode policy only uses eligible candidates at or below the allowed tier`() = runTest {
        val harness = Harness()
        val report = assertIs<BackendSelfTest.Completed>(harness.selector.selfTest(asset()))
        assertEquals(
            EncodeSelection.Ready(Backend.NPU_QNN, thermalStepDown = false),
            report.selectForEncode(EncodeThermal.Normal),
        )
        val moderate = report.selectForEncode(EncodeThermal.Moderate)
        assertEquals(EncodeSelection.Ready(Backend.GPU, thermalStepDown = true), moderate)
        assertEquals(EncodeSelection.ThermalSevere, report.selectForEncode(EncodeThermal.Severe))
        assertTrue(assertIs<EncodeSelection.Ready>(moderate).skipOptionalRefinement)

        harness.evidence[Backend.GPU] = TrialEvidence(ReferenceMatch.Encoder(1.0), null)
        val gpuIneligible = assertIs<BackendSelfTest.Completed>(harness.selector.selfTest(asset()))
        assertEquals(
            EncodeSelection.Ready(Backend.CPU, thermalStepDown = true),
            gpuIneligible.selectForEncode(EncodeThermal.Moderate),
        )

        harness.evidence[Backend.CPU] = TrialEvidence(ReferenceMatch.Encoder(0.9), null)
        val noLowerBackend = assertIs<BackendSelfTest.Completed>(harness.selector.selfTest(asset()))
        assertEquals(EncodeSelection.NoThermallyEligibleBackend, noLowerBackend.selectForEncode(EncodeThermal.Moderate))
    }

    @Test
    fun `moderate thermal context keeps CPU when it was already the baseline and skips refinement`() = runTest {
        val harness = Harness().apply { unavailable += listOf(Backend.NPU_QNN, Backend.GPU) }
        val report = assertIs<BackendSelfTest.Completed>(harness.selector.selfTest(asset()))
        val selection = assertIs<EncodeSelection.Ready>(report.selectForEncode(EncodeThermal.Moderate))
        assertEquals(Backend.CPU, selection.backend)
        assertEquals(false, selection.thermalStepDown)
        assertTrue(selection.skipOptionalRefinement)
    }

    private class Harness(scope: TestScope) {
        val events = mutableListOf<String>()
        val prepared = mutableListOf<Backend>()
        val evidence = mutableMapOf<Backend, TrialEvidence>()
        val unavailable = mutableSetOf<Backend>()
        val loadFailure = mutableMapOf<Backend, IOException>()
        val runFailure = mutableMapOf<Backend, IOException>()
        val releaseFailure = mutableMapOf<Backend, IOException>()
        var cancelRun = false
        val selector = BackendSelector(
            StandardTestDispatcher(scope.testScheduler),
            { scope.testScheduler.currentTime },
        ) { asset, backend ->
            assertEquals(ModelId.MOBILESAM_ENC, asset.model)
            events += "prepare:$backend"
            prepared += backend
            if (backend in unavailable) {
                null
            } else {
                object : ModelSessionClient<Unit, Unit, TrialEvidence> {
                    override suspend fun load() {
                        events += "load:$backend"
                        loadFailure[backend]?.let { throw it }
                    }

                    override suspend fun run(model: Unit, input: Unit): TrialEvidence {
                        events += "run:$backend"
                        if (cancelRun) throw CancellationException("synthetic cancellation")
                        runFailure[backend]?.let { throw it }
                        return evidence[backend] ?: passingEvidence
                    }

                    override fun release(model: Unit) {
                        events += "release:$backend"
                        releaseFailure[backend]?.let { throw it }
                    }
                }
            }
        }

        private val passingEvidence = TrialEvidence(ReferenceMatch.Encoder(1.0), DelegationCounts(90, 100))
    }

    private fun TestScope.Harness() = Harness(this)

    private fun asset(
        open: () -> InputStream? = {
            syntheticBytes().inputStream()
        },
    ): SelfTestAsset = SelfTestAsset(ModelId.MOBILESAM_ENC, syntheticPin, open)

    private val chain = listOf(Backend.NPU_QNN, Backend.GPU, Backend.CPU)

    private val invalidReferenceCases = listOf(
        null to SelfTestEligibility.ReferenceUnavailable,
        ReferenceMatch.Encoder(Double.NaN) to SelfTestEligibility.InvalidReference,
        ReferenceMatch.Decoder(1.0, 0.0) to SelfTestEligibility.InvalidReference,
    )
}
