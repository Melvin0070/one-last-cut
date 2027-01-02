package com.onelastcut.ml

import com.onelastcut.core.model.ModelId
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.Tensor
import com.onelastcut.core.model.TensorType
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Collections
import kotlin.math.abs
import kotlin.math.sqrt

internal class TensorSpec(val type: TensorType, shape: List<Int>) {
    val shape: List<Int> = Collections.unmodifiableList(shape.toList())
    val byteCount: Int? = countBytes()

    private fun countBytes(): Int? {
        if (shape.size > 8) return null
        var size = when (type) {
            TensorType.FLOAT32, TensorType.INT32 -> 4
            TensorType.UINT8, TensorType.INT8 -> 1
        }
        for (dimension in shape) {
            if (dimension <= 0 || dimension > MAX_TENSOR_BYTES / size) return null
            size *= dimension
        }
        return size
    }
}

internal sealed interface ReferenceOutputs {
    data class Encoder(val embedding: String) : ReferenceOutputs

    /** Raw mask logits use [...score dimensions, height, width], in candidate order. */
    data class Decoder(val masks: String, val scores: String) : ReferenceOutputs
}

/** Exact named tensor ABI from the trusted export metadata, not inferred from backend outputs. */
internal class InferenceContract(
    inputs: Map<String, TensorSpec>,
    outputs: Map<String, TensorSpec>,
    private val reference: ReferenceOutputs,
) {
    private val inputs = inputs.toMap()
    private val outputs = outputs.toMap()

    fun validFor(model: ModelId): Boolean {
        if (!inputs.valid() || !outputs.valid()) return false
        return when (reference) {
            is ReferenceOutputs.Encoder ->
                (model == ModelId.MOBILESAM_ENC || model == ModelId.EDGETAM_ENC) && outputs.isFloat(reference.embedding)
            is ReferenceOutputs.Decoder -> {
                val masks = outputs[reference.masks] ?: return false
                val scores = outputs[reference.scores] ?: return false
                (model == ModelId.MOBILESAM_DEC || model == ModelId.EDGETAM_DEC) &&
                    reference.masks != reference.scores &&
                    outputs.isFloat(reference.masks) && outputs.isFloat(reference.scores) &&
                    masks.shape.size == scores.shape.size + 2 && masks.shape.dropLast(2) == scores.shape
            }
        }
    }

    fun snapshotInput(tensors: Map<String, Tensor>): TensorSnapshot = inputs.snapshot(tensors)

    fun matchesRuntimeAbi(runtimeInputs: List<LiteRtTensor>, runtimeOutputs: List<LiteRtTensor>): Boolean =
        inputs.matchesRuntimeAbi(runtimeInputs) && outputs.matchesRuntimeAbi(runtimeOutputs)

    fun snapshotOutput(tensors: Map<String, Tensor>): TensorSnapshot {
        val result = outputs.snapshot(tensors)
        if (result !is TensorSnapshot.Ready || reference !is ReferenceOutputs.Decoder) return result
        val data = result.tensors.getValue(reference.scores).data.nativeDuplicate()
        while (data.hasRemaining()) {
            if (data.float !in
                0f..1f
            ) {
                return TensorSnapshot.Invalid(TensorIssue(reference.scores, TensorFault.Probability))
            }
        }
        return result
    }

    fun validReference(outputs: Map<String, Tensor>): Boolean = when (reference) {
        is ReferenceOutputs.Encoder -> encoderMatch(outputs, outputs, reference) != null
        is ReferenceOutputs.Decoder -> {
            // The certified cloth crop must contain at least one positive mask pixel.
            val masks = outputs.getValue(reference.masks).data.nativeDuplicate()
            var foreground = false
            while (!foreground && masks.hasRemaining()) foreground = masks.float >= 0f
            foreground
        }
    }

    /** The output whose size matters as well as its direction or sign. */
    val dense: String get() = when (reference) {
        is ReferenceOutputs.Encoder -> reference.embedding
        is ReferenceOutputs.Decoder -> reference.masks
    }

    fun compare(expected: Map<String, Tensor>, actual: Map<String, Tensor>): ReferenceMatch? = when (reference) {
        is ReferenceOutputs.Encoder -> encoderMatch(expected, actual, reference)
        is ReferenceOutputs.Decoder -> decoderMatch(expected, actual, reference)
    }
}

internal enum class TensorFault { Names, Type, Shape, Size, ByteOrder, NonFinite, Probability }
internal data class TensorIssue(val name: String?, val fault: TensorFault)

internal sealed interface TensorSnapshot {
    data class Invalid(val issue: TensorIssue) : TensorSnapshot
    data class Ready(val tensors: Map<String, Tensor>) : TensorSnapshot
}

internal data class ReferenceFixture(
    val model: ModelId,
    val modelPin: Sha256,
    val inputs: Map<String, Tensor>,
    val outputs: Map<String, Tensor>,
)

private const val MAX_TENSOR_BYTES = 64 * 1024 * 1024
private const val MAX_TENSORS = 32

private fun Map<String, TensorSpec>.valid(): Boolean {
    if (size !in 1..MAX_TENSORS) return false
    var total = 0L
    for ((name, spec) in this) {
        if (name.isBlank()) return false
        total += spec.byteCount ?: return false
    }
    return total <= MAX_TENSOR_BYTES
}

private fun Map<String, TensorSpec>.isFloat(name: String): Boolean = get(name)?.type == TensorType.FLOAT32

private fun Map<String, TensorSpec>.matchesRuntimeAbi(runtime: List<LiteRtTensor>): Boolean {
    if (size != runtime.size || runtime.map { it.name }.toSet() != keys) return false
    return runtime.all { tensor ->
        val expected = getValue(tensor.name)
        tensor.type == expected.type && tensor.shape == expected.shape &&
            tensor.shapeSignature == expected.shape && tensor.byteCount == expected.byteCount
    }
}

private fun Map<String, TensorSpec>.snapshot(tensors: Map<String, Tensor>): TensorSnapshot {
    if (keys != tensors.keys) return TensorSnapshot.Invalid(TensorIssue(null, TensorFault.Names))
    val owned = mutableMapOf<String, Tensor>()
    for ((name, spec) in this) {
        val input = tensors.getValue(name)
        fun invalid(fault: TensorFault) = TensorSnapshot.Invalid(TensorIssue(name, fault))
        if (input.type != spec.type) return invalid(TensorFault.Type)
        if (input.shape != spec.shape) return invalid(TensorFault.Shape)
        if (input.data.remaining() != spec.byteCount) return invalid(TensorFault.Size)
        if (input.data.order() != ByteOrder.nativeOrder()) return invalid(TensorFault.ByteOrder)
        val source = input.data.nativeDuplicate()
        val bytes = ByteBuffer.allocate(source.remaining()).order(ByteOrder.nativeOrder())
        bytes.put(source).flip()
        if (spec.type == TensorType.FLOAT32) {
            val scan = bytes.nativeDuplicate()
            while (scan.hasRemaining()) if (!scan.float.isFinite()) return invalid(TensorFault.NonFinite)
        }
        owned[name] = Tensor(spec.type, spec.shape, bytes.readOnlyNative())
    }
    return TensorSnapshot.Ready(Collections.unmodifiableMap(owned))
}

/** The provider may consume buffer positions without changing the saved reference. */
internal fun Map<String, Tensor>.freshViews(): Map<String, Tensor> = mapValues { (_, tensor) ->
    Tensor(tensor.type, tensor.shape, tensor.data.readOnlyNative())
}

internal fun ByteBuffer.nativeDuplicate(): ByteBuffer = duplicate().order(ByteOrder.nativeOrder())
private fun ByteBuffer.readOnlyNative(): ByteBuffer = asReadOnlyBuffer().order(ByteOrder.nativeOrder())

private fun encoderMatch(
    expected: Map<String, Tensor>,
    actual: Map<String, Tensor>,
    ref: ReferenceOutputs.Encoder,
): ReferenceMatch.Encoder? {
    val a = expected.getValue(ref.embedding).data.nativeDuplicate()
    val b = actual.getValue(ref.embedding).data.nativeDuplicate()
    var dot = 0.0
    var normA = 0.0
    var normB = 0.0
    while (a.hasRemaining()) {
        val x = a.float.toDouble()
        val y = b.float.toDouble()
        dot += x * y
        normA += x * x
        normB += y * y
    }
    if (normA == 0.0 || normB == 0.0) return null
    return ReferenceMatch.Encoder((dot / sqrt(normA * normB)).coerceIn(-1.0, 1.0))
}

private fun decoderMatch(
    expected: Map<String, Tensor>,
    actual: Map<String, Tensor>,
    ref: ReferenceOutputs.Decoder,
): ReferenceMatch.Decoder {
    val maskA = expected.getValue(ref.masks).data.nativeDuplicate()
    val maskB = actual.getValue(ref.masks).data.nativeDuplicate()
    val scoreA = expected.getValue(ref.scores).data.nativeDuplicate()
    val scoreB = actual.getValue(ref.scores).data.nativeDuplicate()
    val pixelsPerMask = maskA.remaining() / scoreA.remaining()
    var worstIou = 1.0
    var worstError = 0.0
    while (scoreA.hasRemaining()) {
        worstError = maxOf(worstError, abs(scoreA.float.toDouble() - scoreB.float.toDouble()))
        var intersection = 0
        var union = 0
        repeat(pixelsPerMask) {
            val a = maskA.float >= 0f
            val b = maskB.float >= 0f
            if (a || b) union++
            if (a && b) intersection++
        }
        if (union != 0) worstIou = minOf(worstIou, intersection.toDouble() / union)
    }
    return ReferenceMatch.Decoder(worstIou, worstError)
}
