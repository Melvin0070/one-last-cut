package com.onelastcut.ml

import com.onelastcut.core.model.Backend
import com.onelastcut.core.model.TensorType
import java.nio.ByteBuffer
import kotlinx.coroutines.CoroutineDispatcher
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.InterpreterApi.Options.TfLiteRuntime.FROM_APPLICATION_ONLY
import org.tensorflow.lite.Tensor
import org.tensorflow.lite.TensorFlowLite

/** Present only in the opt-in debug build. No app, asset, system service or delegate enters here. */
internal fun bundledLiteRtCpuBinder(
    dispatcher: CoroutineDispatcher,
    monotonicMillis: () -> Long,
    contract: InferenceContract,
): LiteRtBinder = LiteRtBinder(dispatcher, monotonicMillis, contract, mapOf(Backend.CPU to ::openBundledInterpreter))

internal fun bundledRuntimeBuild(): String {
    val runtime = nativeCall(LiteRtFault.RuntimeUnavailable) {
        // TensorFlowLite.init() alone also probes a GMS client JNI library. Require the bundled library first.
        System.loadLibrary("LiteRt")
        TensorFlowLite.runtimeVersion(FROM_APPLICATION_ONLY)
    }
    if (runtime.isBlank()) throw LiteRtFailure(LiteRtFault.RuntimeUnavailable)
    return runtime
}

internal fun openBundledInterpreter(model: ByteBuffer): LiteRtInterpreter {
    val runtime = bundledRuntimeBuild()
    val options = Interpreter.Options()
        .setRuntime(FROM_APPLICATION_ONLY)
        .setNumThreads(1)
        .setUseXNNPACK(true)
    return BundledInterpreter(Interpreter(model, options), runtime)
}

private class BundledInterpreter(private val interpreter: Interpreter, override val runtimeBuild: String) :
    LiteRtInterpreter {
    override val delegateBuild: String? = null
    override val configuration = "bundled CPU; one thread; XNNPACK requested; no external delegates"
    override val delegation: DelegationEvidence? = null
    override val inputs: List<LiteRtTensor>
        get() = List(interpreter.inputTensorCount) { interpreter.getInputTensor(it).descriptor() }
    override val outputs: List<LiteRtTensor>
        get() = List(interpreter.outputTensorCount) { interpreter.getOutputTensor(it).descriptor() }

    override fun run(inputs: Array<Any>, outputs: Map<Int, ByteBuffer>) {
        interpreter.runForMultipleInputsOutputs(inputs, outputs)
    }

    override fun close() = interpreter.close()
}

private fun Tensor.descriptor(): LiteRtTensor = LiteRtTensor(
    name(),
    when (dataType()) {
        DataType.FLOAT32 -> TensorType.FLOAT32
        DataType.INT32 -> TensorType.INT32
        DataType.UINT8 -> TensorType.UINT8
        DataType.INT8 -> TensorType.INT8
        else -> null
    },
    shape().toList(),
    shapeSignature().toList(),
    numBytes(),
)
