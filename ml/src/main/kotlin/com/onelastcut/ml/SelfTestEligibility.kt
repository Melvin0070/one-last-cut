package com.onelastcut.ml

import com.onelastcut.core.model.Backend

internal sealed interface ReferenceMatch {
    data class Encoder(val cosine: Double) : ReferenceMatch
    data class Decoder(val maskIou: Double, val predictedIouAbsError: Double) : ReferenceMatch
}

internal data class DelegationCounts(val delegated: Int, val total: Int)

internal enum class SelfTestEligibility {
    Eligible,
    ModelNotVerified,
    ReferenceUnavailable,
    InvalidReference,
    ReferenceMismatch,
    DelegationUnavailable,
    InvalidDelegation,
    PartialDelegation,
}

/** Applies cloth-reading spec 8.3 and 8.4 to evidence from the same verified asset and backend trial. */
internal fun assessSelfTest(
    preflight: ModelPreflight,
    backend: Backend,
    reference: ReferenceMatch?,
    delegation: DelegationCounts?,
): SelfTestEligibility {
    if (preflight != ModelPreflight.Verified) return SelfTestEligibility.ModelNotVerified
    val matchesReference = when (reference) {
        null -> return SelfTestEligibility.ReferenceUnavailable
        is ReferenceMatch.Encoder -> {
            if (reference.cosine !in -1.0..1.0) return SelfTestEligibility.InvalidReference
            reference.cosine >= 0.995
        }
        is ReferenceMatch.Decoder -> {
            if (reference.maskIou !in 0.0..1.0 || reference.predictedIouAbsError !in 0.0..1.0) {
                return SelfTestEligibility.InvalidReference
            }
            reference.maskIou >= 0.98 && reference.predictedIouAbsError <= 0.02
        }
    }
    if (!matchesReference) return SelfTestEligibility.ReferenceMismatch
    return delegationEligibility(backend, delegation)
}

internal fun delegationEligibility(backend: Backend, delegation: DelegationCounts?): SelfTestEligibility {
    if (delegation != null && (delegation.total <= 0 || delegation.delegated !in 0..delegation.total)) {
        return SelfTestEligibility.InvalidDelegation
    }
    if (backend == Backend.CPU) return SelfTestEligibility.Eligible
    if (delegation == null) return SelfTestEligibility.DelegationUnavailable
    // Keep the inclusive 90% boundary exact, even for large node counts.
    return if (delegation.delegated * 10L >= delegation.total * 9L) {
        SelfTestEligibility.Eligible
    } else {
        SelfTestEligibility.PartialDelegation
    }
}
