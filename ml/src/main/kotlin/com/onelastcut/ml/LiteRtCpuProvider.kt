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

internal enum class LiteRtCpuFault { ModelBytes, RuntimeUnavailable, ModelLoad, TensorAbi, Execution, Release }

internal class LiteRtCpuFailure(val fault: LiteRtCpuFault, cause: Throwable? = null) : IOException(fault.name, cause)

internal data class LiteRtCpuTensor(
    val name: String,
    val type: TensorType?,
    val shape: List<Int>,
    val shapeSignature: List<Int>,
    val byteCount: Int,
)

internal interface LiteRtCpuInterpreter : AutoCloseable {
    val runtimeBuild: String
    val inputs: List<LiteRtCpuTensor>
    val outputs: List<LiteRtCpuTensor>
    fun run(inputs: Array<Any>, outputs: Map<Int, ByteBuffer>)
}

internal class LiteRtCpuBinder(
    dispatcher: CoroutineDispatcher,
    monotonicMillis: () -> Long,
    private val contract: InferenceContract,
    openInterpreter: (ByteBuffer) -> LiteRtCpuInterpreter,
) {
    private val provider = LiteRtCpuProvider(contract, openInterpreter)
    private val binder = ModelBinder(dispatcher, monotonicMillis) { _, backend ->
        provider.takeIf { backend == Backend.CPU }
    }

    suspend fun bind(asset: SelfTestAsset, fixture: ReferenceFixture): BindResult =
        binder.bind(asset, contract, fixture)
}

private class LiteRtCpuProvider(
    private val contract: InferenceContract,
    private val openInterpreter: (ByteBuffer) -> LiteRtCpuInterpreter,
) : InvocationProvider<LiteRtCpuProvider.Handle> {
    class Handle(
        val interpreter: LiteRtCpuInterpreter,
        val inputs: List<LiteRtCpuTensor>,
        val outputs: List<LiteRtCpuTensor>,
        val identity: ProviderIdentity,
    )

    override suspend fun load(model: VerifiedModel): LoadedInvocation<Handle> {
        val bytes = model.bytes().directCopy().asReadOnlyBuffer().order(ByteOrder.nativeOrder())
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(bytes.duplicate())
        // Authenticate the very buffer handed to JNI, not a separately opened asset or file path.
        if (!MessageDigest.isEqual(model.pin.digestBytes(), digest.digest())) {
            throw LiteRtCpuFailure(LiteRtCpuFault.ModelBytes)
        }
        val interpreter = nativeCall(LiteRtCpuFault.ModelLoad) { openInterpreter(bytes) }
        try {
            val identity = ProviderIdentity(
                nativeCall(LiteRtCpuFault.RuntimeUnavailable) { interpreter.runtimeBuild },
                delegateBuild = null,
                configuration = "bundled CPU; one thread; XNNPACK requested; no external delegates",
            )
            if (!identity.isKnown(Backend.CPU)) throw LiteRtCpuFailure(LiteRtCpuFault.RuntimeUnavailable)
            val (inputs, outputs) = readAbi(interpreter)
            return LoadedInvocation(Handle(interpreter, inputs, outputs, identity), Backend.CPU, identity)
        } catch (failure: Throwable) {
            try {
                nativeCall(LiteRtCpuFault.Release, interpreter::close)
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
        nativeCall(LiteRtCpuFault.Execution) { handle.interpreter.run(inputs, outputs) }
        val current = readAbi(handle.interpreter)
        if (current.first != handle.inputs || current.second != handle.outputs) {
            throw LiteRtCpuFailure(LiteRtCpuFault.TensorAbi)
        }
        val tensors = handle.outputs.withIndex().associate { (index, descriptor) ->
            val output = outputs.getValue(index)
            if (output.position() != descriptor.byteCount) throw LiteRtCpuFailure(LiteRtCpuFault.TensorAbi)
            val bytes = output.duplicate().order(ByteOrder.nativeOrder()).apply { flip() }
            descriptor.name to Tensor(checkNotNull(descriptor.type), descriptor.shape, bytes)
        }
        return ProviderOutput(tensors, Backend.CPU, delegation = null, identity = handle.identity)
    }

    override fun release(handle: Handle) = nativeCall(LiteRtCpuFault.Release, handle.interpreter::close)

    private fun readAbi(interpreter: LiteRtCpuInterpreter): Pair<List<LiteRtCpuTensor>, List<LiteRtCpuTensor>> =
        nativeCall(LiteRtCpuFault.TensorAbi) {
            val inputs = interpreter.inputs
            val outputs = interpreter.outputs
            if (!contract.matchesRuntimeAbi(inputs, outputs)) throw LiteRtCpuFailure(LiteRtCpuFault.TensorAbi)
            inputs to outputs
        }
}

private fun ByteBuffer.directCopy(): ByteBuffer = ByteBuffer.allocateDirect(remaining()).order(ByteOrder.nativeOrder())
    .apply { put(this@directCopy.duplicate()).flip() }

internal inline fun <T> nativeCall(fault: LiteRtCpuFault, action: () -> T): T = try {
    action()
} catch (failure: CancellationException) {
    throw failure
} catch (failure: LinkageError) {
    throw LiteRtCpuFailure(LiteRtCpuFault.RuntimeUnavailable, failure)
} catch (failure: IllegalArgumentException) {
    throw LiteRtCpuFailure(fault, failure)
} catch (failure: IllegalStateException) {
    throw LiteRtCpuFailure(fault, failure)
} catch (failure: UnsupportedOperationException) {
    throw LiteRtCpuFailure(fault, failure)
}
