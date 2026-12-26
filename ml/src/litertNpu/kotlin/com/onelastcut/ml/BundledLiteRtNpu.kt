package com.onelastcut.ml

import com.onelastcut.core.model.Backend
import com.onelastcut.core.model.TensorType
import java.nio.ByteBuffer
import kotlinx.coroutines.CoroutineDispatcher

/**
 * Where Qualcomm's libraries were installed and which package the build pinned. The Hexagon side opens its skel
 * library by path, so [nativeLibraryDir] must hold extracted files.
 */
internal class QnnHtpInstall(val nativeLibraryDir: String, val qnnPackage: String)

/** Present only in the opt-in debug build. Decision 0005's order: Qualcomm's delegate, then GPU, then CPU. */
internal fun bundledLiteRtNpuBinder(
    dispatcher: CoroutineDispatcher,
    monotonicMillis: () -> Long,
    contract: InferenceContract,
    asset: CompiledModelAsset,
    gpuPackage: String,
    htp: QnnHtpInstall,
): LiteRtBinder = LiteRtBinder(
    dispatcher,
    monotonicMillis,
    contract,
    mapOf(
        Backend.NPU_QNN to { model -> openQnnHtp(model, htp) },
        Backend.GPU to { model -> openCompiledGpu(model, asset, gpuPackage) },
        Backend.CPU to ::openBundledInterpreter,
    ),
)

/** The JNI side of `src/litertNpu/cpp/olc_qnn_shim.c`. Every failure there is an IllegalStateException. */
internal object QnnShim {
    const val DELEGATE_LIBRARY = "libQnnTFLiteDelegate.so"
    const val HTP_FP16 = 1
    const val SUPPORTED = 1

    fun load() = System.loadLibrary("olc_qnn_shim")

    external fun open(model: ByteBuffer, library: String?, keys: Array<String>, values: Array<String>): Long
    external fun nodes(handle: Long): IntArray
    external fun tensorCount(handle: Long, input: Boolean): Int
    external fun tensorName(handle: Long, input: Boolean, index: Int): String
    external fun tensorType(handle: Long, input: Boolean, index: Int): Int
    external fun tensorShape(handle: Long, input: Boolean, index: Int): IntArray
    external fun tensorBytes(handle: Long, input: Boolean, index: Int): Int
    external fun run(handle: Long, inputs: Array<ByteBuffer>, outputs: Array<ByteBuffer>)
    external fun close(handle: Long)
    external fun capability(library: String, capability: Int): Int
    external fun apiVersion(library: String): IntArray?
}

private fun openQnnHtp(model: ByteBuffer, htp: QnnHtpInstall): LiteRtInterpreter {
    val runtime = bundledRuntimeBuild()
    nativeCall(LiteRtFault.RuntimeUnavailable, QnnShim::load)
    // The exported models are FLOAT32, which the NPU runs as FP16. A chip without that is not a load failure.
    val capable = nativeCall(LiteRtFault.DelegateUnavailable) {
        QnnShim.capability(QnnShim.DELEGATE_LIBRARY, QnnShim.HTP_FP16)
    }
    if (capable != QnnShim.SUPPORTED) throw LiteRtFailure(LiteRtFault.DelegateUnavailable)
    val version = nativeCall(LiteRtFault.DelegateUnavailable) { QnnShim.apiVersion(QnnShim.DELEGATE_LIBRARY) }
        ?: throw LiteRtFailure(LiteRtFault.DelegateUnavailable)
    val options = linkedMapOf(
        "backend_type" to "htp", "htp_precision" to "1",
        "skel_library_dir" to htp.nativeLibraryDir,
    )
    val handle = nativeCall(LiteRtFault.ModelLoad) {
        QnnShim.open(model, QnnShim.DELEGATE_LIBRARY, options.keys.toTypedArray(), options.values.toTypedArray())
    }
    return QnnSession(
        handle,
        runtime,
        delegateBuild = "QNN delegate API ${version.joinToString(".")}; ${htp.qnnPackage} (build pin)",
        // The skel directory is where the app was installed, which differs per install and is not an option.
        configuration = "LiteRT C API; QNN delegate; backend_type htp; htp_precision 1 (FP16); " +
            "other delegate options default; one thread; nodes the delegate leaves run on LiteRT's CPU kernels",
    )
}

private class QnnSession(
    private val handle: Long,
    override val runtimeBuild: String,
    override val delegateBuild: String,
    override val configuration: String,
) : LiteRtInterpreter {
    override val delegation: DelegationEvidence
        get() = QnnShim.nodes(handle).let { (total, delegated) -> DelegationCounts(delegated, total) }
    override val inputs: List<LiteRtTensor> get() = describe(input = true)
    override val outputs: List<LiteRtTensor> get() = describe(input = false)

    override fun run(inputs: Array<Any>, outputs: Map<Int, ByteBuffer>) {
        val targets = Array(outputs.size) { outputs.getValue(it) }
        QnnShim.run(handle, Array(inputs.size) { inputs[it] as ByteBuffer }, targets)
        targets.forEach { it.position(it.capacity()) }
    }

    override fun close() = QnnShim.close(handle)

    private fun describe(input: Boolean): List<LiteRtTensor> = List(QnnShim.tensorCount(handle, input)) { index ->
        val shape = QnnShim.tensorShape(handle, input, index).toList()
        LiteRtTensor(
            QnnShim.tensorName(handle, input, index),
            // TfLiteType in tflite/core/c/c_api_types.h.
            when (QnnShim.tensorType(handle, input, index)) {
                1 -> TensorType.FLOAT32
                2 -> TensorType.INT32
                3 -> TensorType.UINT8
                9 -> TensorType.INT8
                else -> null
            },
            shape,
            // The C API does not expose the shape signature. The contract fixes every dimension, so they agree.
            shape,
            QnnShim.tensorBytes(handle, input, index),
        )
    }
}
