package com.onelastcut.ml

import com.onelastcut.core.model.Backend
import com.onelastcut.core.model.ModelId
import com.onelastcut.core.model.Sha256
import java.io.IOException
import java.io.InputStream
import java.util.Collections
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The opener and backend client must use the same immutable packaged asset. */
internal data class SelfTestAsset(val model: ModelId, val trustedPin: Sha256?, val open: () -> InputStream?)

internal data class TrialEvidence(
    val reference: ReferenceMatch?,
    val delegation: DelegationEvidence?,
    val identity: ProviderIdentity? = null,
    val agreement: CpuAgreement? = null,
    val initMs: Long? = null,
    val runMs: Long? = null,
)

internal sealed interface TrialOutcome {
    data object SocUnsupported : TrialOutcome
    data object BackendUnavailable : TrialOutcome

    /** This build has the backend, and the user chose the CPU. */
    data object ForcedOff : TrialOutcome
    data object SessionClosed : TrialOutcome
    data class InvocationRefused(val refusal: ProviderRefusal) : TrialOutcome
    data class Assessed(val eligibility: SelfTestEligibility) : TrialOutcome
    data class LoadFailed(val cause: IOException) : TrialOutcome
    data class RunFailed(val cause: IOException) : TrialOutcome
    data class ReleaseFailed(val cause: IOException, val runFailure: IOException?) : TrialOutcome
}

internal data class BackendAttempt(val backend: Backend, val outcome: TrialOutcome, val evidence: TrialEvidence? = null)

internal sealed interface BackendSelfTest {
    data class AssetRefused(val preflight: ModelPreflight) : BackendSelfTest
    data object ModelOutsideChain : BackendSelfTest
    data class Aborted(val attempts: List<BackendAttempt>) : BackendSelfTest

    data class Completed(val model: ModelId, val pin: Sha256, val attempts: List<BackendAttempt>) : BackendSelfTest {
        private val eligible = attempts
            .filter { it.outcome == TrialOutcome.Assessed(SelfTestEligibility.Eligible) }
            .map { it.backend }
        val chosen: Backend? = eligible.firstOrNull()

        /** Resolve before encode. A missing lower tier must never promote a hotter backend. */
        fun selectForEncode(thermal: EncodeThermal): EncodeSelection {
            if (thermal == EncodeThermal.Severe) return EncodeSelection.ThermalSevere
            val baseline = chosen ?: return EncodeSelection.NoEligibleBackend
            if (thermal == EncodeThermal.Normal || baseline == Backend.CPU) {
                return EncodeSelection.Ready(baseline, thermalStepDown = false)
            }
            val next = eligible.getOrNull(1) ?: return EncodeSelection.NoThermallyEligibleBackend
            return EncodeSelection.Ready(next, thermalStepDown = true)
        }
    }
}

internal enum class EncodeThermal { Normal, Moderate, Severe }

internal sealed interface EncodeSelection {
    data class Ready(val backend: Backend, val thermalStepDown: Boolean) : EncodeSelection {
        val skipOptionalRefinement: Boolean get() = backend != Backend.NPU_QNN || thermalStepDown
    }
    data object ThermalSevere : EncodeSelection
    data object NoEligibleBackend : EncodeSelection
    data object NoThermallyEligibleBackend : EncodeSelection
}

/**
 * Probes all capture backends for one model in decision 0005 order. No native resources may be
 * acquired by [clientFor]; acquisition belongs to load. A client runs its certified reference
 * input and measures the output and delegation of that same requested backend. Null means no
 * client can be prepared. Unrecognized exceptions propagate rather than causing silent fallback.
 */
internal class BackendSelector<Model : Any>(
    private val dispatcher: CoroutineDispatcher,
    private val monotonicMillis: () -> Long,
    private val clientFor: (SelfTestAsset, Backend) -> ModelSessionClient<Model, Unit, TrialEvidence>?,
) {
    private val gate = Mutex()

    suspend fun selfTest(
        asset: SelfTestAsset,
        qnnUnsupported: Boolean = false,
    ): BackendSelfTest = withContext(dispatcher) {
        gate.withLock {
            if (asset.model == ModelId.MAGICTOUCH) return@withLock BackendSelfTest.ModelOutsideChain
            val preflight = verifyModel(asset.trustedPin, asset.open)
            if (preflight != ModelPreflight.Verified) return@withLock BackendSelfTest.AssetRefused(preflight)

            runBackendTrials(dispatcher, monotonicMillis, asset.model, checkNotNull(asset.trustedPin), qnnUnsupported) {
                clientFor(asset, it)
            }
        }
    }
}

internal suspend fun <Model : Any> runBackendTrials(
    dispatcher: CoroutineDispatcher,
    monotonicMillis: () -> Long,
    model: ModelId,
    pin: Sha256,
    qnnUnsupported: Boolean,
    cpuOnly: Boolean = false,
    client: (Backend) -> ModelSessionClient<Model, Unit, TrialEvidence>?,
): BackendSelfTest {
    val attempts = mutableListOf<BackendAttempt>()
    for (backend in Backend.entries) {
        currentCoroutineContext().ensureActive()
        val attempt = if (backend == Backend.NPU_QNN && qnnUnsupported) {
            BackendAttempt(backend, TrialOutcome.SocUnsupported)
        } else {
            val prepared = client(backend)
            when {
                prepared == null -> BackendAttempt(backend, TrialOutcome.BackendUnavailable)
                cpuOnly && backend != Backend.CPU -> BackendAttempt(backend, TrialOutcome.ForcedOff)
                else -> trial(model, backend, ModelSession(dispatcher, monotonicMillis, prepared))
            }
        }
        attempts += attempt
        if (attempt.outcome.isTerminal()) return BackendSelfTest.Aborted(Collections.unmodifiableList(attempts))
    }
    return BackendSelfTest.Completed(model, pin, Collections.unmodifiableList(attempts))
}

private suspend fun <Model : Any> trial(
    model: ModelId,
    backend: Backend,
    session: ModelSession<Model, Unit, TrialEvidence>,
): BackendAttempt {
    val result = try {
        session.run(Unit)
    } catch (failure: Throwable) {
        // Cancellation may happen at the dispatcher boundary, after a successful run.
        closeAfterException(session, failure)
        throw failure
    }
    val closed = session.close()
    val evidence = (result as? SessionResult.Ok)?.value
    if (closed is SessionResult.ReleaseFailed) {
        val runFailure = (result as? SessionResult.RunFailed)?.cause
        return BackendAttempt(backend, TrialOutcome.ReleaseFailed(closed.cause, runFailure), evidence)
    }
    val outcome = when (result) {
        is SessionResult.Ok -> TrialOutcome.Assessed(
            if (result.value.reference.fits(model)) {
                assessSelfTest(ModelPreflight.Verified, backend, result.value.reference, result.value.delegation)
            } else {
                SelfTestEligibility.InvalidReference
            },
        )
        is SessionResult.LoadFailed -> TrialOutcome.LoadFailed(result.cause)
        is SessionResult.RunFailed -> {
            val refusal = (result.cause as? RejectedInvocation)?.refusal
            if (refusal == null) TrialOutcome.RunFailed(result.cause) else TrialOutcome.InvocationRefused(refusal)
        }
        is SessionResult.ReleaseFailed -> TrialOutcome.ReleaseFailed(result.cause, null)
        SessionResult.Closed -> TrialOutcome.SessionClosed
    }
    return BackendAttempt(backend, outcome, evidence)
}

private suspend fun <Model : Any> closeAfterException(
    session: ModelSession<Model, Unit, TrialEvidence>,
    failure: Throwable,
) {
    try {
        val closed = session.close()
        if (closed is SessionResult.ReleaseFailed &&
            closed.cause !== failure &&
            failure.suppressed.none { it === closed.cause }
        ) {
            failure.addSuppressed(closed.cause)
        }
    } catch (cleanup: Throwable) {
        if (cleanup !== failure) failure.addSuppressed(cleanup)
    }
}

private fun ReferenceMatch?.fits(model: ModelId) = when (this) {
    null -> true
    is ReferenceMatch.Encoder -> model == ModelId.MOBILESAM_ENC || model == ModelId.EDGETAM_ENC
    is ReferenceMatch.Decoder -> model == ModelId.MOBILESAM_DEC || model == ModelId.EDGETAM_DEC
}

private fun TrialOutcome.isTerminal(): Boolean = when (this) {
    is TrialOutcome.ReleaseFailed, TrialOutcome.SessionClosed -> true
    // A failed comparison describes this invocation, not the shared reference fixture.
    is TrialOutcome.Assessed -> eligibility == SelfTestEligibility.ModelNotVerified
    TrialOutcome.SocUnsupported,
    TrialOutcome.BackendUnavailable,
    TrialOutcome.ForcedOff,
    is TrialOutcome.InvocationRefused,
    is TrialOutcome.LoadFailed,
    is TrialOutcome.RunFailed,
    -> false
}
