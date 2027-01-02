package com.onelastcut.ml

import android.annotation.SuppressLint
import android.content.res.AssetManager
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.LiteRtException
import com.google.ai.edge.litert.TensorBuffer
import com.google.ai.edge.litert.TensorType as RuntimeTensorType
import com.onelastcut.core.model.Backend
import com.onelastcut.core.model.TensorType
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.Channels
import kotlinx.coroutines.CoroutineDispatcher

/**
 * How one model is reached through `CompiledModel`, which loads an asset or a file by name and addresses tensors by
 * signature. Each map goes from the contract's tensor name to the signature's name for the same tensor.
 */
internal class CompiledModelAsset(
    val open: () -> InputStream,
    val create: (CompiledModel.Options) -> CompiledModel,
    val signature: String,
    val inputs: Map<String, String>,
    val outputs: Map<String, String>,
) {
    constructor(
        assets: AssetManager,
        name: String,
        signature: String,
        inputs: Map<String, String>,
        outputs: Map<String, String>,
    ) : this({ assets.open(name) }, { CompiledModel.create(assets, name, it) }, signature, inputs, outputs)
}

/** Present only in the opt-in debug build. GPU through `CompiledModel` with CPU fallback off, then the CPU adapter. */
internal fun bundledLiteRtGpuBinder(
    dispatcher: CoroutineDispatcher,
    monotonicMillis: () -> Long,
    contract: InferenceContract,
    asset: CompiledModelAsset,
    gpuPackage: String,
): LiteRtBinder = LiteRtBinder(
    dispatcher,
    monotonicMillis,
    contract,
    mapOf(
        Backend.GPU to { model -> openCompiledGpu(model, asset, gpuPackage) },
        Backend.CPU to ::openBundledInterpreter,
    ),
)

// LiteRT 2.5.0 marks disableAutoFallbackToCpu as test-only, but it is the only public way to refuse a silent CPU step.
@SuppressLint("RestrictedApi")
internal fun openCompiledGpu(model: ByteBuffer, asset: CompiledModelAsset, gpuPackage: String): LiteRtInterpreter {
    val runtime = bundledRuntimeBuild()
    // CompiledModel cannot load from memory. An installed asset cannot change and only this app can write its private
    // files, so equal bytes now mean the runtime reads what the provider authenticated.
    if (!asset.matches(model)) throw LiteRtFailure(LiteRtFault.ModelBytes)
    val options = CompiledModel.Options(Accelerator.GPU).disableAutoFallbackToCpu()
    val compiled = try {
        runtimeCall(LiteRtFault.ModelLoad) { asset.create(options) }
    } catch (failure: LiteRtFailure) {
        if (runtimeFindsNoGpu()) throw LiteRtFailure(LiteRtFault.AcceleratorAbsent, failure.cause)
        throw failure
    }
    return try {
        CompiledGpu(compiled, asset, runtime, gpuPackage)
    } catch (failure: Throwable) {
        compiled.close()
        throw failure
    }
}

private fun CompiledModelAsset.matches(model: ByteBuffer): Boolean {
    val expected = model.duplicate()
    val chunk = ByteBuffer.allocate(1 shl 16)
    return open().use { stream ->
        val channel = Channels.newChannel(stream)
        while (true) {
            chunk.clear()
            if (channel.read(chunk) < 0) break
            chunk.flip()
            if (chunk.remaining() > expected.remaining()) return@use false
            val slice = expected.duplicate().apply { limit(position() + chunk.remaining()) }
            if (slice != chunk) return@use false
            expected.position(expected.position() + chunk.remaining())
        }
        !expected.hasRemaining()
    }
}

private class CompiledGpu(
    private val model: CompiledModel,
    private val asset: CompiledModelAsset,
    override val runtimeBuild: String,
    gpuPackage: String,
) : LiteRtInterpreter {
    // The accelerator library reports no version. This is the package the build pinned, not something it said.
    override val delegateBuild: String = "$gpuPackage (build pin; the library reports no version)"
    override val configuration =
        "CompiledModel; GPU only; CPU fallback disabled; default GPU options; signature ${asset.signature}"

    override val inputs: List<LiteRtTensor> = asset.inputs.map { (name, key) ->
        describe(name, runtimeCall(LiteRtFault.TensorAbi) { model.getInputTensorType(key, asset.signature) })
    }
    override val outputs: List<LiteRtTensor> = asset.outputs.map { (name, key) ->
        describe(name, runtimeCall(LiteRtFault.TensorAbi) { model.getOutputTensorType(key, asset.signature) })
    }
    private val inputBuffers: Map<String, TensorBuffer>
    private val outputBuffers: Map<String, TensorBuffer>

    init {
        val opened = mutableListOf<TensorBuffer>()
        try {
            inputBuffers = asset.inputs.values.associateWith { key ->
                runtimeCall(LiteRtFault.TensorAbi) { model.createInputBuffer(key, asset.signature) }.also(opened::add)
            }
            outputBuffers = asset.outputs.values.associateWith { key ->
                runtimeCall(LiteRtFault.TensorAbi) { model.createOutputBuffer(key, asset.signature) }.also(opened::add)
            }
        } catch (failure: Throwable) {
            opened.forEach(TensorBuffer::close)
            throw failure
        }
    }

    override val delegation: DelegationEvidence
        get() = runtimeCall(LiteRtFault.Execution) {
            if (model.isFullyAccelerated()) FullyAccelerated else NotFullyAccelerated
        }

    override fun run(inputs: Array<Any>, outputs: Map<Int, ByteBuffer>) {
        asset.inputs.values.forEachIndexed { index, key ->
            val source = (inputs[index] as ByteBuffer).duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer()
            val values = FloatArray(source.remaining()).also(source::get)
            runtimeCall(LiteRtFault.Execution) { inputBuffers.getValue(key).writeFloat(values) }
        }
        runtimeCall(LiteRtFault.Execution) { model.run(inputBuffers, outputBuffers, asset.signature) }
        asset.outputs.values.forEachIndexed { index, key ->
            val values = runtimeCall(LiteRtFault.Execution) { outputBuffers.getValue(key).readFloat() }
            val target = outputs.getValue(index)
            if (values.size * Float.SIZE_BYTES != target.remaining()) throw LiteRtFailure(LiteRtFault.TensorAbi)
            target.asFloatBuffer().put(values)
            target.position(target.position() + values.size * Float.SIZE_BYTES)
        }
    }

    override fun close() {
        var first: LiteRtFailure? = null
        for (part in inputBuffers.values + outputBuffers.values + model) {
            try {
                runtimeCall(LiteRtFault.Release) { part.close() }
            } catch (failure: LiteRtFailure) {
                // The rest is still freed.
                first = first ?: failure
            }
        }
        first?.let { throw it }
    }
}

private fun describe(name: String, type: RuntimeTensorType): LiteRtTensor {
    val shape = type.layout?.dimensions.orEmpty()
    val element = when (type.elementType) {
        RuntimeTensorType.ElementType.FLOAT -> TensorType.FLOAT32
        else -> null
    }
    return LiteRtTensor(name, element, shape, shape, shape.fold(Float.SIZE_BYTES, Int::times))
}

internal inline fun <T> runtimeCall(fault: LiteRtFault, action: () -> T): T = nativeCall(fault) {
    try {
        action()
    } catch (failure: LiteRtException) {
        throw LiteRtFailure(fault, failure)
    }
}
