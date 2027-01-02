package com.onelastcut.ml

import com.onelastcut.core.model.Backend
import com.onelastcut.core.model.Tensor
import com.onelastcut.core.model.TensorType
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher

internal enum class LiteRtFault {
    ModelBytes,
    RuntimeUnavailable,
    DelegateUnavailable,

    /** The runtime finds no such accelerator on this phone. */
    AcceleratorAbsent,
    UnexpectedDelegate,
    ModelLoad,
    TensorAbi,
    Execution,
    Release,
}

internal class LiteRtFailure(val fault: LiteRtFault, cause: Throwable? = null) : IOException(fault.name, cause)

internal data class LiteRtTensor(
    val name: String,
    val type: TensorType?,
    val shape: List<Int>,
    val shapeSignature: List<Int>,
    val byteCount: Int,
)

/**
 * One loaded graph on one backend. An adapter applies exactly the delegate its backend names and nothing else;
 * the provider checks what it reports, not what was requested. LiteRT's GPU delegate must be created and run on
 * the same thread, so the binder's dispatcher has to be single-threaded.
 */
internal interface LiteRtInterpreter : AutoCloseable {
    val runtimeBuild: String

    /** The delegate library's own version. Null on CPU, where no delegate may be attached. */
    val delegateBuild: String?

    /** The options in effect, in a stable form: a change between self-test and capture refuses the run. */
    val configuration: String

    /** Where this graph ran, read after it was partitioned. Null when the runtime cannot say. */
    val delegation: DelegationEvidence?
    val inputs: List<LiteRtTensor>
    val outputs: List<LiteRtTensor>
    fun run(inputs: Array<Any>, outputs: Map<Int, ByteBuffer>)
}

/** A backend with no opener is reported as unavailable; it is never served by another backend's opener. */
internal class LiteRtBinder(
    dispatcher: CoroutineDispatcher,
    monotonicMillis: () -> Long,
    private val contract: InferenceContract,
    openers: Map<Backend, (ByteBuffer) -> LiteRtInterpreter>,
) {
    private val providers = openers.mapValues { (backend, open) -> LiteRtProvider(backend, contract, open) }
    private val binder = ModelBinder(dispatcher, monotonicMillis) { _, backend -> providers[backend] }

    suspend fun bind(
        asset: SelfTestAsset,
        fixture: ReferenceFixture,
        qnnUnsupported: Boolean = false,
        cpuOnly: Boolean = false,
    ): BindResult = binder.bind(asset, contract, fixture, qnnUnsupported, cpuOnly)
}

private class LiteRtProvider(
    private val backend: Backend,
    private val contract: InferenceContract,
    private val openInterpreter: (ByteBuffer) -> LiteRtInterpreter,
) : InvocationProvider<LiteRtProvider.Handle> {
    class Handle(
        val interpreter: LiteRtInterpreter,
        val inputs: List<LiteRtTensor>,
        val outputs: List<LiteRtTensor>,
        val identity: ProviderIdentity,
    )

    override suspend fun load(model: VerifiedModel): LoadedInvocation<Handle> {
        val bytes = model.bytes().directCopy().asReadOnlyBuffer().order(ByteOrder.nativeOrder())
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(bytes.duplicate())
        // Authenticate the very buffer handed to JNI, not a separately opened asset or file path.
        if (!MessageDigest.isEqual(model.pin.digestBytes(), digest.digest())) {
            throw LiteRtFailure(LiteRtFault.ModelBytes)
        }
        val interpreter = nativeCall(LiteRtFault.ModelLoad) { openInterpreter(bytes) }
        try {
            val identity = ProviderIdentity(
                nativeCall(LiteRtFault.RuntimeUnavailable) { interpreter.runtimeBuild },
                nativeCall(LiteRtFault.DelegateUnavailable) { interpreter.delegateBuild },
                nativeCall(LiteRtFault.RuntimeUnavailable) { interpreter.configuration },
            )
            if (identity.runtimeBuild.isBlank() || identity.configuration.isBlank()) {
                throw LiteRtFailure(LiteRtFault.RuntimeUnavailable)
            }
            if (!identity.isKnown(backend)) {
                throw LiteRtFailure(
                    if (backend == Backend.CPU) LiteRtFault.UnexpectedDelegate else LiteRtFault.DelegateUnavailable,
                )
            }
            val (inputs, outputs) = readAbi(interpreter)
            return LoadedInvocation(Handle(interpreter, inputs, outputs, identity), backend, identity)
        } catch (failure: Throwable) {
            try {
                nativeCall(LiteRtFault.Release, interpreter::close)
            } catch (cleanup: Throwable) {
                if (cleanup !== failure) failure.addSuppressed(cleanup)
            }
            throw failure
        }
    }

    override suspend fun run(handle: Handle, input: Map<String, Tensor>): ProviderOutput {
        val inputs = handle.inputs.map { input.getValue(it.name).data.directCopy() }.toTypedArray<Any>()
        val outputs = handle.outputs.withIndex().associate { (index, tensor) ->
            index to ByteBuffer.allocateDirect(tensor.byteCount).order(ByteOrder.nativeOrder())
        }
        nativeCall(LiteRtFault.Execution) { handle.interpreter.run(inputs, outputs) }
        val current = readAbi(handle.interpreter)
        if (current.first != handle.inputs || current.second != handle.outputs) {
            throw LiteRtFailure(LiteRtFault.TensorAbi)
        }
        val tensors = handle.outputs.withIndex().associate { (index, descriptor) ->
            val output = outputs.getValue(index)
            if (output.position() != descriptor.byteCount) throw LiteRtFailure(LiteRtFault.TensorAbi)
            val bytes = output.duplicate().order(ByteOrder.nativeOrder()).apply { flip() }
            descriptor.name to Tensor(checkNotNull(descriptor.type), descriptor.shape, bytes)
        }
        val delegation = nativeCall(LiteRtFault.Execution) { handle.interpreter.delegation }
        return ProviderOutput(tensors, backend, delegation, handle.identity)
    }

    override fun release(handle: Handle) = nativeCall(LiteRtFault.Release, handle.interpreter::close)

    private fun readAbi(interpreter: LiteRtInterpreter): Pair<List<LiteRtTensor>, List<LiteRtTensor>> =
        nativeCall(LiteRtFault.TensorAbi) {
            val inputs = interpreter.inputs
            val outputs = interpreter.outputs
            if (!contract.matchesRuntimeAbi(inputs, outputs)) throw LiteRtFailure(LiteRtFault.TensorAbi)
            inputs to outputs
        }
}

private fun ByteBuffer.directCopy(): ByteBuffer = ByteBuffer.allocateDirect(remaining()).order(ByteOrder.nativeOrder())
    .apply { put(this@directCopy.duplicate()).flip() }

internal inline fun <T> nativeCall(fault: LiteRtFault, action: () -> T): T = try {
    action()
} catch (failure: CancellationException) {
    throw failure
} catch (failure: LinkageError) {
    throw LiteRtFailure(LiteRtFault.RuntimeUnavailable, failure)
} catch (failure: IllegalArgumentException) {
    throw LiteRtFailure(fault, failure)
} catch (failure: IllegalStateException) {
    throw LiteRtFailure(fault, failure)
} catch (failure: UnsupportedOperationException) {
    throw LiteRtFailure(fault, failure)
}
