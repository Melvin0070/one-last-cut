package com.onelastcut.ml

import com.onelastcut.core.model.Backend
import com.onelastcut.core.model.ModelId
import java.util.Locale

/** How much of a graph the accelerator ran, only as far as the runtime says it. */
sealed interface AcceleratorShare {
    data class Counted(val delegated: Int, val total: Int) : AcceleratorShare

    /** The runtime says that all of it did, and gives no count. */
    data object All : AcceleratorShare

    /** The runtime says that not all of it did, and gives no count. */
    data object NotAll : AcceleratorShare
    data object NotReported : AcceleratorShare

    /** A CPU step. There is no accelerator to share with. */
    data object NoAccelerator : AcceleratorShare
}

/** Why one step of the ladder was used or passed over. */
sealed interface StepOutcome {
    data object Used : StepOutcome

    /** It passed, and a step above it was used. */
    data object NotNeeded : StepOutcome

    /** This build has no code for it. The NPU has a step in every ladder and no code yet. */
    data object NotInBuild : StepOutcome

    /** The user asked for the CPU, so it was not opened. */
    data object ForcedOff : StepOutcome
    data class NotOnPhone(val detail: String?) : StepOutcome
    data class LoadFailed(val detail: String) : StepOutcome
    data class RunFailed(val detail: String) : StepOutcome

    /** Its memory was not given back. The ladder stops here, because another load could run out. */
    data class ReleaseFailed(val detail: String) : StepOutcome

    /** It ran, and [LadderStep.share] is too small or was not reported. */
    data object NotEnoughShare : StepOutcome
    data class DiffersFromReference(val detail: String) : StepOutcome
    data class DiffersFromCpu(val detail: String) : StepOutcome
    data object NoCpuToCompare : StepOutcome

    /** The ladder stopped above it. */
    data object NotTried : StepOutcome
}

/** [loadMs] and [runMs] are the self-test's own, null when it gave no output. */
data class LadderStep(
    val backend: Backend,
    val outcome: StepOutcome,
    val share: AcceleratorShare = AcceleratorShare.NotReported,
    val loadMs: Long? = null,
    val runMs: Long? = null,
    /** How close the answer was to this phone's own CPU. Null when they were not compared. */
    val agreement: String? = null,
)

/** One model's way down from NPU to GPU to CPU (decision 0005). Every backend has a step, in that order. */
data class BackendLadder(val model: ModelId, val steps: List<LadderStep>) {
    val used: Backend? get() = steps.firstOrNull { it.outcome == StepOutcome.Used }?.backend
}

internal fun BackendSelfTest.ladder(model: ModelId): BackendLadder? {
    val (attempts, chosen) = when (this) {
        is BackendSelfTest.Completed -> attempts to chosen
        is BackendSelfTest.Aborted -> attempts to null
        is BackendSelfTest.AssetRefused, BackendSelfTest.ModelOutsideChain -> return null
    }
    return BackendLadder(
        model,
        Backend.entries.map { backend ->
            val attempt = attempts.firstOrNull { it.backend == backend }
                ?: return@map LadderStep(backend, StepOutcome.NotTried)
            val evidence = attempt.evidence
            LadderStep(
                backend, attempt.step(chosen), share(backend, attempt), evidence?.initMs, evidence?.runMs,
                evidence?.agreement?.shown(),
            )
        },
    )
}

private fun share(backend: Backend, attempt: BackendAttempt): AcceleratorShare {
    if (backend == Backend.CPU) return AcceleratorShare.NoAccelerator
    return when (val said = attempt.evidence?.delegation) {
        is DelegationCounts -> AcceleratorShare.Counted(said.delegated, said.total)
        FullyAccelerated -> AcceleratorShare.All
        NotFullyAccelerated -> AcceleratorShare.NotAll
        null -> AcceleratorShare.NotReported
    }
}

private fun BackendAttempt.step(chosen: Backend?): StepOutcome = when (val outcome = outcome) {
    TrialOutcome.SocUnsupported -> StepOutcome.NotOnPhone(null)
    TrialOutcome.BackendUnavailable -> StepOutcome.NotInBuild
    TrialOutcome.ForcedOff -> StepOutcome.ForcedOff
    TrialOutcome.SessionClosed -> StepOutcome.RunFailed("closed")
    is TrialOutcome.InvocationRefused -> StepOutcome.RunFailed(outcome.refusal.toString().oneLine())
    is TrialOutcome.LoadFailed ->
        if ((outcome.cause as? LiteRtFailure)?.fault == LiteRtFault.AcceleratorAbsent) {
            StepOutcome.NotOnPhone(outcome.cause.cause?.message?.oneLine())
        } else {
            StepOutcome.LoadFailed(outcome.cause.said())
        }
    is TrialOutcome.RunFailed -> StepOutcome.RunFailed(outcome.cause.said())
    is TrialOutcome.ReleaseFailed -> StepOutcome.ReleaseFailed(outcome.cause.said())
    is TrialOutcome.Assessed -> when (outcome.eligibility) {
        SelfTestEligibility.Eligible -> when {
            backend == chosen -> StepOutcome.Used
            // Stopped before the comparison that would have chosen it.
            chosen == null -> StepOutcome.NoCpuToCompare
            else -> StepOutcome.NotNeeded
        }
        SelfTestEligibility.ModelNotVerified -> StepOutcome.LoadFailed("checksum")
        SelfTestEligibility.ReferenceUnavailable,
        SelfTestEligibility.InvalidReference,
        SelfTestEligibility.ReferenceMismatch,
        -> StepOutcome.DiffersFromReference(evidence?.reference?.shown() ?: "no figures")
        SelfTestEligibility.DelegationUnavailable,
        SelfTestEligibility.InvalidDelegation,
        SelfTestEligibility.PartialDelegation,
        -> StepOutcome.NotEnoughShare
        SelfTestEligibility.DiffersFromCpu ->
            StepOutcome.DiffersFromCpu(evidence?.agreement?.shown() ?: "no figures")
        SelfTestEligibility.NoCpuAnswer -> StepOutcome.NoCpuToCompare
    }
}

private fun ReferenceMatch.shown() = when (this) {
    is ReferenceMatch.Encoder -> "cosine %.4f".format(Locale.ROOT, cosine)
    is ReferenceMatch.Decoder -> "mask IoU %.4f, score error %.4f".format(Locale.ROOT, maskIou, predictedIouAbsError)
}

private fun CpuAgreement.shown() =
    listOfNotNull(match?.shown(), "relative error %.4f".format(Locale.ROOT, relativeError)).joinToString()

private fun Throwable.said() = listOfNotNull(message, cause?.message).joinToString(": ").oneLine()

/** A native message can run over many lines, and this goes on a card and into the order's record. */
private fun String.oneLine() = replace(SPACES, " ").trim().take(MAX_DETAIL)

private val SPACES = Regex("\\s+")
private const val MAX_DETAIL = 200
