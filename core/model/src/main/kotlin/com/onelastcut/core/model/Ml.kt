package com.onelastcut.core.model

import java.nio.ByteBuffer
import kotlinx.serialization.Serializable

@Serializable
enum class ModelId { MOBILESAM_ENC, MOBILESAM_DEC, EDGETAM_ENC, EDGETAM_DEC, MAGICTOUCH }

/** In the order they are tried (decision 0005). */
@Serializable
enum class Backend { NPU_QNN, GPU, CPU }

enum class TensorType { FLOAT32, UINT8, INT8, INT32 }

/** `data` is in native byte order. Not a data class: equality would compare buffer positions. */
class Tensor(val type: TensorType, val shape: List<Int>, val data: ByteBuffer)

@Serializable
enum class FallbackReason {
    SOC_UNSUPPORTED,
    DELEGATE_LOAD_FAILED,
    PARTIAL_DELEGATION,
    SELFTEST_MISMATCH,
    CHECKSUM_MISMATCH,
    THERMAL_MODERATE,
    THERMAL_SEVERE,
    USER_FORCED,
}

@Serializable
data class InferenceTimings(val initMs: Double, val preprocessMs: Double, val runMs: Double, val postprocessMs: Double)

@Serializable
data class DeviceFacts(
    val pssMbPeak: Double?,
    val thermalStatus: Int?,
    val thermalHeadroom: Double?,
    val batteryPct: Int?,
    val socModel: String,
    val deviceModel: String,
    val pageSize: Int,
)

/**
 * What the runtime knows about one run. `delegateStatus` is `ok` or `failed:<reason>`. `fallback` is set when the
 * backend that ran is not the first one requested. `delegateVersion` is null on the CPU.
 */
@Serializable
data class InferenceFacts(
    val modelSha256: Sha256,
    val runtimeVersion: String,
    val delegateVersion: String?,
    val requested: List<Backend>,
    val actual: Backend,
    val delegateStatus: String,
    val fallback: FallbackReason?,
    val nodesDelegated: Int,
    val nodesTotal: Int,
    val cacheHit: Boolean,
    val timings: InferenceTimings,
    val device: DeviceFacts,
)

class InferenceResult(val outputs: Map<String, Tensor>, val facts: InferenceFacts)

@Serializable
data class BackendTrial(
    val model: ModelId,
    val backend: Backend,
    val loaded: Boolean,
    val nodesDelegated: Int,
    val nodesTotal: Int,
    val cosine: Double,
    val maxAbsErr: Double,
    val maskIoU: Double?,
    val initMs: Long,
    val runMs: Long,
    val passed: Boolean,
    val reason: FallbackReason?,
)

/** A model whose `chosen` backend is null cannot run, which disables the AI reading mode. */
@Serializable
data class BackendReport(
    val trials: List<BackendTrial>,
    val chosen: Map<ModelId, Backend?>,
    val soc: String,
    val fingerprint: String,
    val delegateVersion: String?,
)
