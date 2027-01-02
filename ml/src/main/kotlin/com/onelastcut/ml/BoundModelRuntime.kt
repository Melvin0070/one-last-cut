package com.onelastcut.ml

import com.onelastcut.core.model.Backend
import com.onelastcut.core.model.BackendReport
import com.onelastcut.core.model.BackendTrial
import com.onelastcut.core.model.DeviceFacts
import com.onelastcut.core.model.FallbackReason
import com.onelastcut.core.model.InferenceFacts
import com.onelastcut.core.model.InferenceResult
import com.onelastcut.core.model.ModelId
import com.onelastcut.core.model.ModelRuntime
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.Tensor
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The real [ModelRuntime] over [BoundModel]. Each model is bound once: its packaged asset is checked against the
 * trusted pin before any backend loads it, then every backend runs the reference input in decision 0005 order.
 * A model that fails the checksum or has no eligible backend is never run; [run] answers with empty outputs and a
 * `failed:<reason>` status, which the caller must treat as "AI reading disabled". Nothing here falls back silently:
 * a backend other than the first requested one is reported in [InferenceFacts.fallback].
 *
 * [binders] must not acquire native resources until called. [releaseScope] runs [release], which the interface
 * keeps non-suspending.
 */
internal class BoundModelRuntime(
    private val binders: Map<ModelId, suspend () -> BindResult>,
    private val device: () -> DeviceFacts,
    private val soc: String,
    private val fingerprint: String,
    private val releaseScope: CoroutineScope,
) : ModelRuntime {
    private val gate = Mutex()
    private var idle: Job? = null

    // Read without the gate by the non-suspending release.
    private val bound = ConcurrentHashMap<ModelId, BindResult>()

    override suspend fun selfTest(): BackendReport {
        val results = ModelId.entries.filter { it in binders }.associateWith { bind(it) }
        val trials = results.flatMap { (model, result) -> result.trials(model) }
        val chosen = results.mapValues { (_, result) -> (result as? BindResult.Ready)?.model?.report?.chosen }
        val delegate = results.values.firstNotNullOfOrNull { result ->
            val report = (result as? BindResult.Ready)?.model?.report ?: return@firstNotNullOfOrNull null
            report.attempts.firstOrNull { it.backend == report.chosen }?.evidence?.identity?.delegateBuild
        }
        return BackendReport(trials, chosen, soc, fingerprint, delegate)
    }

    override suspend fun warm(model: ModelId) {
        bind(model)
    }

    override suspend fun run(model: ModelId, inputs: Map<String, Tensor>): InferenceResult {
        val ready = when (val result = bind(model)) {
            is BindResult.Ready -> result.model
            else -> return refused(result.refusalReason(), result.fallback())
        }
        val report = ready.report
        val requested = report.attempts.map { it.backend }
        // Read once, so that the logged status is the one that chose the backend.
        val phone = device()
        val invoked = ready.invoke(inputs, encodeThermal(phone.thermalStatus))
        expireLater()
        return when (val result = invoked) {
            is InvocationResult.Ok -> {
                val actual = result.selection.backend
                val identity = report.attempts.first { it.backend == actual }.evidence?.identity
                InferenceResult(
                    outputs = result.outputs,
                    facts = InferenceFacts(
                        modelSha256 = report.pin,
                        runtimeVersion = identity?.runtimeBuild.orEmpty(),
                        delegateVersion = identity?.delegateBuild,
                        requested = requested,
                        actual = actual,
                        delegateStatus = "ok",
                        fallback = if (result.selection.thermalStepDown) {
                            FallbackReason.THERMAL_MODERATE
                        } else {
                            report.fallbackBefore(actual)
                        },
                        // A backend that reports full acceleration without counts logs 0 of 0; `actual` names it.
                        nodesDelegated = (result.delegation as? DelegationCounts)?.delegated ?: 0,
                        nodesTotal = (result.delegation as? DelegationCounts)?.total ?: 0,
                        cacheHit = result.initMs == 0L,
                        initMs = result.initMs.toDouble(),
                        runMs = result.runMs.toDouble(),
                        device = phone,
                    ),
                )
            }
            else -> refused(
                result.statusReason(), result.thermalReason() ?: report.fallbackBefore(report.chosen), report.pin,
                requested,
            )
        }
    }

    /** The idle check of 07 has no other owner, so each run puts it off and the last one is followed by it. */
    private suspend fun expireLater() = gate.withLock {
        idle?.cancel()
        idle = releaseScope.launch {
            delay(ModelSession.IDLE_MILLIS)
            expireIdle()
        }
    }

    override fun release(model: ModelId) {
        val ready = (bound[model] as? BindResult.Ready)?.model ?: return
        releaseScope.launch { ready.expireIdle() }
    }

    /** Frees native handles idle for 30 s. Runs by itself after the last [run]; it never releases a model in use. */
    suspend fun expireIdle() {
        val models = gate.withLock { bound.values.mapNotNull { (it as? BindResult.Ready)?.model } }
        models.forEach { it.expireIdle() }
    }

    /** Frees every model for good. A later [run] on one that was bound answers `failed:closed`. */
    suspend fun close() {
        val models = gate.withLock {
            idle?.cancel()
            bound.values.mapNotNull { (it as? BindResult.Ready)?.model }
        }
        models.forEach { it.close() }
    }

    private suspend fun bind(model: ModelId): BindResult = gate.withLock {
        bound[model] ?: run {
            val binder = binders[model] ?: return@run BindResult.SelfTestRefused(BackendSelfTest.ModelOutsideChain)
            binder().also { bound[model] = it }
        }
    }

    private fun refused(
        reason: String,
        fallback: FallbackReason?,
        pin: Sha256 = UNKNOWN_PIN,
        requested: List<Backend> = Backend.entries,
    ) = InferenceResult(
        outputs = emptyMap(),
        facts = InferenceFacts(
            modelSha256 = pin,
            runtimeVersion = "",
            delegateVersion = null,
            requested = requested,
            actual = requested.last(),
            delegateStatus = "failed:$reason",
            fallback = fallback,
            nodesDelegated = 0,
            nodesTotal = 0,
            cacheHit = false,
            initMs = 0.0,
            runMs = 0.0,
            device = device(),
        ),
    )

    private companion object {
        val UNKNOWN_PIN = Sha256("0".repeat(64))
    }
}

private fun BindResult.refusalReason(): String = when (this) {
    is BindResult.Ready -> "ready"
    BindResult.InvalidContract -> "invalid_contract"
    is BindResult.InvalidReference -> "invalid_reference"
    is BindResult.SelfTestRefused -> when (val report = report) {
        is BackendSelfTest.AssetRefused -> when (report.preflight) {
            ModelPreflight.Corrupt -> "checksum_mismatch"
            ModelPreflight.Unavailable -> "model_unavailable"
            ModelPreflight.Verified -> "self_test_refused"
        }
        BackendSelfTest.ModelOutsideChain -> "model_outside_chain"
        is BackendSelfTest.Aborted -> "self_test_aborted"
        is BackendSelfTest.Completed -> "no_eligible_backend"
    }
}

private fun BindResult.fallback(): FallbackReason? {
    val report = (this as? BindResult.SelfTestRefused)?.report ?: return null
    return when (report) {
        is BackendSelfTest.AssetRefused ->
            if (report.preflight == ModelPreflight.Corrupt) FallbackReason.CHECKSUM_MISMATCH else null
        is BackendSelfTest.Completed -> report.attempts.firstNotNullOfOrNull { it.reason() }
        is BackendSelfTest.Aborted -> report.attempts.firstNotNullOfOrNull { it.reason() }
        BackendSelfTest.ModelOutsideChain -> null
    }
}

private fun InvocationResult.statusReason(): String = when (this) {
    is InvocationResult.Ok -> "ok"
    InvocationResult.Closed -> "closed"
    is InvocationResult.InvalidInput -> "invalid_input"
    is InvocationResult.InvalidOutput -> "invalid_output"
    is InvocationResult.SelectionRefused -> when (selection) {
        EncodeSelection.ThermalSevere -> "thermal_severe"
        EncodeSelection.NoThermallyEligibleBackend -> "thermal_moderate"
        else -> "no_eligible_backend"
    }
    is InvocationResult.BackendRefused -> "backend_refused"
    is InvocationResult.SessionFailed -> "session_failed"
}

private fun InvocationResult.thermalReason(): FallbackReason? =
    when ((this as? InvocationResult.SelectionRefused)?.selection) {
        EncodeSelection.ThermalSevere -> FallbackReason.THERMAL_SEVERE
        EncodeSelection.NoThermallyEligibleBackend -> FallbackReason.THERMAL_MODERATE
        else -> null
    }

/** `PowerManager.currentThermalStatus`. An unknown status is no reason to step down. */
internal fun encodeThermal(status: Int?) = when {
    status == null || status < THERMAL_STATUS_MODERATE -> EncodeThermal.Normal
    status == THERMAL_STATUS_MODERATE -> EncodeThermal.Moderate
    else -> EncodeThermal.Severe
}

private const val THERMAL_STATUS_MODERATE = 2

/** The reason the first backend that was passed over before [actual] could not be used. */
private fun BackendSelfTest.Completed.fallbackBefore(actual: Backend?): FallbackReason? {
    if (actual == null) return attempts.firstNotNullOfOrNull { it.reason() }
    return attempts.takeWhile { it.backend != actual }.firstNotNullOfOrNull { it.reason() }
}

private fun BackendAttempt.reason(): FallbackReason? = when (val outcome = outcome) {
    TrialOutcome.SocUnsupported -> FallbackReason.SOC_UNSUPPORTED
    TrialOutcome.BackendUnavailable,
    is TrialOutcome.LoadFailed,
    is TrialOutcome.RunFailed,
    is TrialOutcome.ReleaseFailed,
    TrialOutcome.SessionClosed,
    -> FallbackReason.DELEGATE_LOAD_FAILED
    is TrialOutcome.InvocationRefused ->
        if (outcome.refusal is ProviderRefusal.Delegation) {
            FallbackReason.PARTIAL_DELEGATION
        } else {
            FallbackReason.SELFTEST_MISMATCH
        }
    is TrialOutcome.Assessed -> when (outcome.eligibility) {
        SelfTestEligibility.Eligible -> null
        SelfTestEligibility.ModelNotVerified -> FallbackReason.CHECKSUM_MISMATCH
        SelfTestEligibility.PartialDelegation,
        SelfTestEligibility.DelegationUnavailable,
        SelfTestEligibility.InvalidDelegation,
        -> FallbackReason.PARTIAL_DELEGATION
        SelfTestEligibility.ReferenceUnavailable,
        SelfTestEligibility.InvalidReference,
        SelfTestEligibility.ReferenceMismatch,
        -> FallbackReason.SELFTEST_MISMATCH
    }
}

/**
 * Self-test trials. Timings are not kept per trial by [BoundModel], so `initMs` and `runMs` are 0 here and only
 * [InferenceFacts] carries measured time. Unmeasured comparison figures are 0 with `passed = false` or are null.
 */
private fun BindResult.trials(model: ModelId): List<BackendTrial> {
    val attempts = when (this) {
        is BindResult.Ready -> this.model.report.attempts
        is BindResult.SelfTestRefused -> when (val report = report) {
            is BackendSelfTest.Completed -> report.attempts
            is BackendSelfTest.Aborted -> report.attempts
            is BackendSelfTest.AssetRefused -> return Backend.entries.map { backend ->
                BackendTrial(
                    model, backend, false, 0, 0, 0.0, 0.0, null, 0, 0, false,
                    if (report.preflight == ModelPreflight.Corrupt) FallbackReason.CHECKSUM_MISMATCH else null,
                )
            }
            BackendSelfTest.ModelOutsideChain -> return emptyList()
        }
        else -> return emptyList()
    }
    return attempts.map { attempt ->
        val reference = attempt.evidence?.reference
        BackendTrial(
            model = model,
            backend = attempt.backend,
            loaded = attempt.evidence != null,
            nodesDelegated = (attempt.evidence?.delegation as? DelegationCounts)?.delegated ?: 0,
            nodesTotal = (attempt.evidence?.delegation as? DelegationCounts)?.total ?: 0,
            cosine = (reference as? ReferenceMatch.Encoder)?.cosine ?: 0.0,
            maxAbsErr = (reference as? ReferenceMatch.Decoder)?.predictedIouAbsError ?: 0.0,
            maskIoU = (reference as? ReferenceMatch.Decoder)?.maskIou,
            initMs = 0,
            runMs = 0,
            passed = attempt.outcome == TrialOutcome.Assessed(SelfTestEligibility.Eligible),
            reason = attempt.reason(),
        )
    }
}
