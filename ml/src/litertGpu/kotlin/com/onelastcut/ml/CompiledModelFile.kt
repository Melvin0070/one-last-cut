package com.onelastcut.ml

import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.Environment
import java.io.File
import java.nio.ByteBuffer
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.InterpreterApi.Options.TfLiteRuntime.FROM_APPLICATION_ONLY

/** The model's one signature, each map from tensor name to signature name. */
internal class ModelSignature(val key: String, val inputs: Map<String, String>, val outputs: Map<String, String>)

/** The manifest has the names `Interpreter` uses, and `CompiledModel` cannot list its own, so the file is asked. */
internal fun readSignature(model: ByteBuffer): ModelSignature {
    bundledRuntimeBuild()
    return nativeCall(LiteRtFault.TensorAbi) {
        val options = Interpreter.Options().setRuntime(FROM_APPLICATION_ONLY).setNumThreads(1).setUseXNNPACK(false)
        Interpreter(model, options).use { reader ->
            val key = reader.signatureKeys.singleOrNull() ?: throw LiteRtFailure(LiteRtFault.TensorAbi)
            ModelSignature(
                key,
                reader.getSignatureInputs(key).associateBy { reader.getInputTensorFromSignature(it, key).name() },
                reader.getSignatureOutputs(key).associateBy { reader.getOutputTensorFromSignature(it, key).name() },
            )
        }
    }
}

internal fun compiledModelFile(file: File, signature: ModelSignature) = CompiledModelAsset(
    file::inputStream, { CompiledModel.create(file.path, it) }, signature.key, signature.inputs, signature.outputs,
)

/** Asked only after a load failed, to name the reason. A runtime that cannot answer leaves the load failure as it is. */
internal fun runtimeFindsNoGpu(): Boolean = try {
    runtimeCall(LiteRtFault.RuntimeUnavailable) {
        Environment.create().use { Accelerator.GPU !in it.getAvailableAccelerators() }
    }
} catch (_: LiteRtFailure) {
    false
}
