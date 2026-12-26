package com.onelastcut.ml

import com.onelastcut.core.model.Backend
import kotlin.test.Test
import kotlin.test.assertEquals

// All metrics and node counts here are synthetic, not backend or device measurements.
class SelfTestEligibilityTest {
    private val verified = verifyModel(syntheticPin) { syntheticBytes().inputStream() }

    @Test
    fun `corrupt and unavailable assets cannot qualify even with passing metrics`() {
        val corrupt = verifyModel(syntheticPin) { byteArrayOf(0).inputStream() }
        val unavailable = verifyModel(syntheticPin) { null }
        for (preflight in listOf(corrupt, unavailable)) {
            for (backend in Backend.entries) {
                assertEquals(
                    SelfTestEligibility.ModelNotVerified,
                    assessSelfTest(preflight, backend, ReferenceMatch.Encoder(1.0), DelegationCounts(10, 10)),
                )
            }
        }
    }

    @Test
    fun `CPU needs reference evidence but no delegated node evidence`() {
        assertEquals(SelfTestEligibility.Eligible, cpu(ReferenceMatch.Encoder(0.995)))
        assertEquals(SelfTestEligibility.ReferenceMismatch, cpu(ReferenceMatch.Encoder(0.99499)))
        assertEquals(SelfTestEligibility.ReferenceUnavailable, cpu(null))
    }

    @Test
    fun `decoder must meet both inclusive thresholds`() {
        assertEquals(SelfTestEligibility.Eligible, cpu(ReferenceMatch.Decoder(0.98, 0.02)))
        assertEquals(SelfTestEligibility.ReferenceMismatch, cpu(ReferenceMatch.Decoder(0.97999, 0.0)))
        assertEquals(SelfTestEligibility.ReferenceMismatch, cpu(ReferenceMatch.Decoder(1.0, 0.02001)))
    }

    @Test
    fun `nonfinite or out-of-range metrics do not count as reference evidence`() {
        val invalid = listOf(
            ReferenceMatch.Encoder(Double.NaN),
            ReferenceMatch.Encoder(-1.01),
            ReferenceMatch.Encoder(1.01),
            ReferenceMatch.Decoder(Double.POSITIVE_INFINITY, 0.0),
            ReferenceMatch.Decoder(1.01, 0.0),
            ReferenceMatch.Decoder(-0.01, 0.0),
            ReferenceMatch.Decoder(1.0, Double.NaN),
            ReferenceMatch.Decoder(1.0, -0.01),
            ReferenceMatch.Decoder(1.0, 1.01),
        )
        for (evidence in invalid) assertEquals(SelfTestEligibility.InvalidReference, cpu(evidence))
    }

    @Test
    fun `accelerators require a measured share of at least 90 percent`() {
        for (backend in listOf(Backend.NPU_QNN, Backend.GPU)) {
            assertEquals(SelfTestEligibility.Eligible, accelerated(backend, DelegationCounts(9, 10)))
            val largeCounts = DelegationCounts(Int.MAX_VALUE, Int.MAX_VALUE)
            assertEquals(SelfTestEligibility.Eligible, accelerated(backend, largeCounts))
            assertEquals(SelfTestEligibility.PartialDelegation, accelerated(backend, DelegationCounts(899, 1000)))
            assertEquals(SelfTestEligibility.DelegationUnavailable, accelerated(backend, null))
            assertEquals(SelfTestEligibility.Eligible, accelerated(backend, FullyAccelerated))
            assertEquals(SelfTestEligibility.PartialDelegation, accelerated(backend, NotFullyAccelerated))
            for (counts in listOf(DelegationCounts(0, 0), DelegationCounts(-1, 10), DelegationCounts(11, 10))) {
                assertEquals(SelfTestEligibility.InvalidDelegation, accelerated(backend, counts))
            }
        }
    }

    private fun cpu(match: ReferenceMatch?) = assessSelfTest(verified, Backend.CPU, match, null)

    private fun accelerated(backend: Backend, counts: DelegationEvidence?) =
        assessSelfTest(verified, backend, ReferenceMatch.Encoder(1.0), counts)
}
