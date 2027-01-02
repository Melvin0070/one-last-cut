package com.onelastcut.ml

import com.onelastcut.core.model.Backend

internal sealed interface ReferenceMatch {
    data class Encoder(val cosine: Double) : ReferenceMatch
    data class Decoder(val maskIou: Double, val predictedIouAbsError: Double) : ReferenceMatch
}

/** What a backend reports about where the graph ran. */
internal sealed interface DelegationEvidence

internal data class DelegationCounts(val delegated: Int, val total: Int) : DelegationEvidence

/** The runtime states that every node ran on the requested accelerator, with CPU fallback off. It gives no counts. */
internal data object FullyAccelerated : DelegationEvidence

/** The runtime states that part of the graph ran elsewhere. It does not say how much, so 90% cannot be shown. */
internal data object NotFullyAccelerated : DelegationEvidence

internal enum class SelfTestEligibility {
    Eligible,
    ModelNotVerified,
    ReferenceUnavailable,
    InvalidReference,
    ReferenceMismatch,
    DelegationUnavailable,
    InvalidDelegation,
    PartialDelegation,

    /** Right against the packaged reference, but not close enough to what this phone's own CPU gives. */
    DiffersFromCpu,

    /** This phone's CPU gave no answer that passed, so there is nothing to hold the accelerator against. */
    NoCpuAnswer,
}

/** Applies cloth-reading spec 8.3 and 8.4 to evidence from the same verified asset and backend trial. */
internal fun assessSelfTest(
    preflight: ModelPreflight,
    backend: Backend,
    reference: ReferenceMatch?,
    delegation: DelegationEvidence?,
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

internal fun delegationEligibility(backend: Backend, delegation: DelegationEvidence?): SelfTestEligibility {
    if (delegation is DelegationCounts && (delegation.total <= 0 || delegation.delegated !in 0..delegation.total)) {
        return SelfTestEligibility.InvalidDelegation
    }
    if (backend == Backend.CPU) return SelfTestEligibility.Eligible
    if (delegation == null) return SelfTestEligibility.DelegationUnavailable
    when (delegation) {
        FullyAccelerated -> return SelfTestEligibility.Eligible
        NotFullyAccelerated -> return SelfTestEligibility.PartialDelegation
        is DelegationCounts -> Unit
    }
    // Keep the inclusive 90% boundary exact, even for large node counts.
    return if (delegation.delegated * 10L >= delegation.total * 9L) {
        SelfTestEligibility.Eligible
    } else {
        SelfTestEligibility.PartialDelegation
    }
}
