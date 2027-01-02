package com.onelastcut.ml

import com.onelastcut.core.model.Backend
import com.onelastcut.core.model.ModelId
import com.onelastcut.core.model.Tensor
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * A concrete adapter must not silently fall back and must report observed, not configured,
 * backend and delegation. Follow [ModelSessionClient]'s ownership and failure contract.
 */
internal interface InvocationProvider<Handle : Any> {
    suspend fun load(model: VerifiedModel): LoadedInvocation<Handle>
    suspend fun run(handle: Handle, input: Map<String, Tensor>): ProviderOutput
    fun release(handle: Handle)
}

/** Observed build identifiers and canonical effective execution options, not requested options. */
internal data class ProviderIdentity(val runtimeBuild: String, val delegateBuild: String?, val configuration: String) {
    fun isKnown(backend: Backend): Boolean = runtimeBuild.isNotBlank() && configuration.isNotBlank() &&
        (if (backend == Backend.CPU) delegateBuild == null else !delegateBuild.isNullOrBlank())
}

internal data class LoadedInvocation<Handle : Any>(
    val handle: Handle,
    val actual: Backend,
    val identity: ProviderIdentity,
)
internal data class ProviderOutput(
    val outputs: Map<String, Tensor>,
    val actual: Backend,
    val delegation: DelegationEvidence?,
    val identity: ProviderIdentity,
)

internal sealed interface ProviderRefusal {
    data class WrongBackend(val requested: Backend, val observed: Backend) : ProviderRefusal
    data object RuntimeUnknown : ProviderRefusal
    data class RuntimeChanged(val qualified: ProviderIdentity, val observed: ProviderIdentity) : ProviderRefusal
    data class Delegation(val observed: DelegationEvidence?, val reason: SelfTestEligibility) : ProviderRefusal
    data class InvalidOutput(val issue: TensorIssue) : ProviderRefusal
}

// The session must discard its handle on a refused operation just as it does on failed I/O.
internal class RejectedInvocation(val refusal: ProviderRefusal) : IOException(refusal.toString())

internal sealed interface BindResult {
    data class Ready(val model: BoundModel) : BindResult
    data class SelfTestRefused(val report: BackendSelfTest) : BindResult
    data object InvalidContract : BindResult
    data class InvalidReference(val issue: TensorIssue?) : BindResult
}

internal sealed interface InvocationResult {
    data class Ok(
        val outputs: Map<String, Tensor>,
        val selection: EncodeSelection.Ready,
        val delegation: DelegationEvidence?,
        val initMs: Long,
        val runMs: Long,
    ) : InvocationResult

    data object Closed : InvocationResult
    data class InvalidInput(val issue: TensorIssue) : InvocationResult
    data class InvalidOutput(val issue: TensorIssue) : InvocationResult
    data class SelectionRefused(val selection: EncodeSelection) : InvocationResult
    data class BackendRefused(val refusal: ProviderRefusal) : InvocationResult
    data class SessionFailed(val failure: SessionResult<Nothing>) : InvocationResult
}

/** The contract and fixture are trusted packaged metadata. The factory must not acquire resources. */
internal class ModelBinder<Handle : Any>(
    private val dispatcher: CoroutineDispatcher,
    private val monotonicMillis: () -> Long,
    private val keepEncoder: Boolean = false,
    private val providerFor: (ModelId, Backend) -> InvocationProvider<Handle>?,
) {
    private val gate = Mutex()

    suspend fun bind(
        asset: SelfTestAsset,
        contract: InferenceContract,
        fixture: ReferenceFixture,
        qnnUnsupported: Boolean = false,
    ): BindResult = withContext(dispatcher) {
        gate.withLock { bindLocked(asset, contract, fixture, qnnUnsupported) }
    }

    private suspend fun bindLocked(
        asset: SelfTestAsset,
        contract: InferenceContract,
        fixture: ReferenceFixture,
        qnnUnsupported: Boolean,
    ): BindResult {
        if (asset.model == ModelId.MAGICTOUCH) return BindResult.SelfTestRefused(BackendSelfTest.ModelOutsideChain)
        if (!contract.validFor(asset.model)) return BindResult.InvalidContract
        val verified = when (val snapshot = VerifiedModel.read(asset)) {
            is ModelSnapshot.Refused -> return BindResult.SelfTestRefused(BackendSelfTest.AssetRefused(snapshot.reason))
            is ModelSnapshot.Ready -> snapshot.model
        }
        if (fixture.model != verified.id || fixture.modelPin != verified.pin) return BindResult.InvalidReference(null)
        val inputs = when (val snapshot = contract.snapshotInput(fixture.inputs)) {
            is TensorSnapshot.Invalid -> return BindResult.InvalidReference(snapshot.issue)
            is TensorSnapshot.Ready -> snapshot.tensors
        }
        val expected = when (val snapshot = contract.snapshotOutput(fixture.outputs)) {
            is TensorSnapshot.Invalid -> return BindResult.InvalidReference(snapshot.issue)
            is TensorSnapshot.Ready -> snapshot.tensors
        }
        if (!contract.validReference(expected)) return BindResult.InvalidReference(null)

        val candidates = mutableMapOf<Backend, ProviderClient<Handle>>()
        val report =
            runBackendTrials(dispatcher, monotonicMillis, verified.id, verified.pin, qnnUnsupported) { backend ->
                val provider = providerFor(verified.id, backend) ?: return@runBackendTrials null
                val client = ProviderClient(verified, contract, backend, provider, monotonicMillis)
                candidates[backend] = client
                object : ModelSessionClient<TimedHandle<Handle>, Unit, TrialEvidence> {
                    override suspend fun load() = client.load()
                    override fun release(model: TimedHandle<Handle>) = client.release(model)
                    override suspend fun run(model: TimedHandle<Handle>, input: Unit): TrialEvidence {
                        val output = client.runChecked(model, inputs)
                        val match = contract.compare(expected, output.outputs)
                        return TrialEvidence(match, output.delegation, output.identity)
                    }
                }
            }
        if (report !is BackendSelfTest.Completed || report.chosen == null) return BindResult.SelfTestRefused(report)
        val eligible = report.attempts.filter { it.outcome == TrialOutcome.Assessed(SelfTestEligibility.Eligible) }
        val sessions = eligible.associate { trial ->
            val client = candidates.getValue(trial.backend)
            val identity = checkNotNull(trial.evidence?.identity)
            val capture = object : ModelSessionClient<TimedHandle<Handle>, Map<String, Tensor>, CheckedOutput> {
                override suspend fun load() = client.load()
                override fun release(model: TimedHandle<Handle>) = client.release(model)
                override suspend fun run(model: TimedHandle<Handle>, input: Map<String, Tensor>): CheckedOutput =
                    client.runChecked(model, input, qualified = identity)
            }
            trial.backend to SessionInvoker(ModelSession(dispatcher, monotonicMillis, capture))
        }
        return BindResult.Ready(BoundModel(report, contract, dispatcher, sessions, keepEncoder))
    }
}

internal class BoundModel internal constructor(
    val report: BackendSelfTest.Completed,
    private val contract: InferenceContract,
    private val dispatcher: CoroutineDispatcher,
    private val sessions: Map<Backend, CaptureSession>,
    private val keepEncoder: Boolean = false,
) {
    private val gate = Mutex()
    private val departing = AtomicBoolean()
    private var active: Backend? = null
    private var releaseFailed: SessionResult.ReleaseFailed? = null
    private var unexpectedRelease: Throwable? = null
    private val encoding = report.model == ModelId.MOBILESAM_ENC || report.model == ModelId.EDGETAM_ENC

    suspend fun invoke(inputs: Map<String, Tensor>, thermal: EncodeThermal = EncodeThermal.Normal): InvocationResult =
        gate.withLock {
            // Hold the gate across dispatcher delivery, including prompt cancellation on the caller dispatcher.
            var used: CaptureSession? = null
            try {
                withContext(dispatcher) { invokeLocked(inputs, thermal) { used = it } }
            } catch (failure: Throwable) {
                used?.let { withContext(NonCancellable) { discardAfterFailure(it, failure) } }
                throw failure
            }
        }

    private suspend fun invokeLocked(
        inputs: Map<String, Tensor>,
        thermal: EncodeThermal,
        onUse: (CaptureSession) -> Unit,
    ): InvocationResult {
        unexpectedRelease?.let { throw it }
        releaseFailed?.let { return InvocationResult.SessionFailed(it) }
        if (departing.get()) return InvocationResult.Closed
        val selected = report.selectForEncode(if (encoding) thermal else EncodeThermal.Normal)
        if (selected !is EncodeSelection.Ready) return InvocationResult.SelectionRefused(selected)
        val owned = when (val snapshot = contract.snapshotInput(inputs)) {
            is TensorSnapshot.Invalid -> return InvocationResult.InvalidInput(snapshot.issue)
            is TensorSnapshot.Ready -> snapshot.tensors
        }
        currentCoroutineContext().ensureActive()
        if (departing.get()) return InvocationResult.Closed
        val invoker = sessions.getValue(selected.backend)
        // A step down must not leave the hotter backend's session loaded beside the new one.
        val left = active?.takeIf { it != selected.backend }?.let { sessions.getValue(it).discard() }
        if (left is SessionResult.ReleaseFailed) {
            releaseFailed = left
            return InvocationResult.SessionFailed(left)
        }
        active = selected.backend
        onUse(invoker)
        val result = invoker.run(owned, releaseAfter = encoding && !keepEncoder)
        when (result) {
            is SessionResult.ReleaseFailed -> releaseFailed = result
            is SessionResult.RunFailed -> result.cleanupFailure?.let { releaseFailed = SessionResult.ReleaseFailed(it) }
            else -> Unit
        }
        if (departing.get() && result is SessionResult.Ok) return InvocationResult.Closed
        return when (result) {
            is SessionResult.Ok -> with(result.value) {
                InvocationResult.Ok(outputs, selected, delegation, initMs, runMs)
            }
            SessionResult.Closed -> InvocationResult.Closed
            is SessionResult.RunFailed -> {
                val refusal = (result.cause as? RejectedInvocation)?.refusal
                if (refusal == null || result.cleanupFailure != null) {
                    InvocationResult.SessionFailed(result)
                } else if (refusal is ProviderRefusal.InvalidOutput) {
                    InvocationResult.InvalidOutput(refusal.issue)
                } else {
                    InvocationResult.BackendRefused(refusal)
                }
            }
            is SessionResult.LoadFailed -> InvocationResult.SessionFailed(result)
            is SessionResult.ReleaseFailed -> InvocationResult.SessionFailed(result)
        }
    }

    private suspend fun discardAfterFailure(invoker: CaptureSession, failure: Throwable) {
        val cleanup = try {
            val discarded = invoker.discard()
            if (discarded is SessionResult.ReleaseFailed) {
                releaseFailed = discarded
                discarded.cause
            } else {
                null
            }
        } catch (unexpected: Throwable) {
            unexpectedRelease = unexpected
            unexpected
        }
        if (cleanup != null && cleanup !== failure && failure.suppressed.none { it === cleanup }) {
            failure.addSuppressed(cleanup)
        }
    }

    suspend fun expireIdle(): SessionResult<Boolean> = withContext(dispatcher) {
        gate.withLock {
            unexpectedRelease?.let { throw it }
            releaseFailed?.let { return@withLock it }
            if (departing.get()) return@withLock SessionResult.Closed
            val backend = active ?: return@withLock SessionResult.Ok(false)
            sessions.getValue(backend).expireIdle().also { if (it is SessionResult.ReleaseFailed) releaseFailed = it }
        }
    }

    suspend fun close(): SessionResult<Unit> {
        departing.set(true)
        return withContext(NonCancellable + dispatcher) {
            gate.withLock {
                // Only the active backend can hold a handle: a change of backend discards the one before.
                unexpectedRelease?.let { throw it }
                val closed = active?.let { sessions.getValue(it).close() } ?: SessionResult.Ok(Unit)
                releaseFailed ?: closed
            }
        }
    }
}

internal data class CheckedOutput(
    val outputs: Map<String, Tensor>,
    val delegation: DelegationEvidence?,
    val initMs: Long,
    val runMs: Long,
    val identity: ProviderIdentity,
)

internal interface CaptureSession {
    suspend fun run(inputs: Map<String, Tensor>, releaseAfter: Boolean): SessionResult<CheckedOutput>
    suspend fun expireIdle(): SessionResult<Boolean>
    suspend fun discard(): SessionResult<Unit>
    suspend fun close(): SessionResult<Unit>
}

private class SessionInvoker<Handle : Any>(
    private val session: ModelSession<TimedHandle<Handle>, Map<String, Tensor>, CheckedOutput>,
) : CaptureSession {
    override suspend fun run(inputs: Map<String, Tensor>, releaseAfter: Boolean) = session.run(inputs, releaseAfter)
    override suspend fun expireIdle() = session.expireIdle()
    override suspend fun discard() = session.discard()
    override suspend fun close() = session.close()
}

private class TimedHandle<Handle : Any>(val loaded: LoadedInvocation<Handle>, var initMs: Long)

private class ProviderClient<Handle : Any>(
    private val model: VerifiedModel,
    private val contract: InferenceContract,
    private val backend: Backend,
    private val provider: InvocationProvider<Handle>,
    private val monotonicMillis: () -> Long,
) {
    suspend fun load(): TimedHandle<Handle> {
        val start = monotonicMillis()
        val handle = provider.load(model)
        return TimedHandle(handle, monotonicMillis() - start)
    }

    fun release(model: TimedHandle<Handle>) = provider.release(model.loaded.handle)

    suspend fun runChecked(
        model: TimedHandle<Handle>,
        input: Map<String, Tensor>,
        qualified: ProviderIdentity? = null,
    ): CheckedOutput {
        checkBackend(model.loaded.actual)
        val loadedIdentity = model.loaded.identity
        if (!loadedIdentity.isKnown(backend)) throw RejectedInvocation(ProviderRefusal.RuntimeUnknown)
        if (qualified != null) checkIdentity(qualified, loadedIdentity)
        val views = input.freshViews()
        val start = monotonicMillis()
        val output = provider.run(model.loaded.handle, views)
        val runMs = monotonicMillis() - start
        currentCoroutineContext().ensureActive()
        checkBackend(output.actual)
        checkIdentity(loadedIdentity, output.identity)
        val counts = output.delegation
        val delegation = delegationEligibility(backend, counts)
        if (qualified != null && delegation != SelfTestEligibility.Eligible) {
            throw RejectedInvocation(ProviderRefusal.Delegation(counts, delegation))
        }
        val outputs = when (val snapshot = contract.snapshotOutput(output.outputs)) {
            is TensorSnapshot.Invalid -> throw RejectedInvocation(ProviderRefusal.InvalidOutput(snapshot.issue))
            is TensorSnapshot.Ready -> snapshot.tensors
        }
        return CheckedOutput(outputs, counts, model.initMs, runMs, loadedIdentity).also { model.initMs = 0 }
    }

    private fun checkBackend(observed: Backend) {
        if (observed != backend) throw RejectedInvocation(ProviderRefusal.WrongBackend(backend, observed))
    }

    private fun checkIdentity(expected: ProviderIdentity, observed: ProviderIdentity) {
        if (observed != expected) throw RejectedInvocation(ProviderRefusal.RuntimeChanged(expected, observed))
    }
}
