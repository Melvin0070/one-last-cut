package com.onelastcut.vision.reading

import com.onelastcut.core.model.Backend
import com.onelastcut.core.model.BackendReport
import com.onelastcut.core.model.InferenceResult
import com.onelastcut.core.model.ModelId
import com.onelastcut.core.model.ModelRuntime
import com.onelastcut.core.model.Tensor
import com.onelastcut.core.model.TensorType
import com.onelastcut.core.model.fakes.FakeModelRuntime
import com.onelastcut.ml.MobileSamAbi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

internal val fakeAbi = MobileSamAbi("pixels", "features", "embedding", "xy", "kind", "logits", "iou", points = 2)

/**
 * The exported pair's tensors with a drawn answer: [logit] gives each candidate's value at a mask cell. It is not
 * MobileSAM and proves only what is done around it.
 */
internal class FakeSam(
    private val scores: List<Float> = listOf(0.5f, 0.6f, 0.95f, 0.7f),
    private val installed: Boolean = true,
    var status: String = "ok",
    private val logit: (candidate: Int, u: Int, v: Int) -> Float,
) : ModelRuntime {
    private val fake = FakeModelRuntime()
    val calls = mutableListOf<Pair<ModelId, Map<String, Tensor>>>()
    var maskShape = MobileSamAbi.MASKS_SHAPE

    override suspend fun selfTest() = BackendReport(
        emptyList(),
        listOf(ModelId.MOBILESAM_ENC, ModelId.MOBILESAM_DEC).associateWith { Backend.CPU.takeIf { installed } },
        "fake", "fake", null,
    )

    override suspend fun warm(model: ModelId) = Unit
    override fun release(model: ModelId) = Unit

    override suspend fun run(model: ModelId, inputs: Map<String, Tensor>): InferenceResult {
        calls += model to inputs
        val facts = fake.run(model, emptyMap()).facts.copy(delegateStatus = status)
        if (status != "ok") return InferenceResult(emptyMap(), facts)
        if (model == ModelId.MOBILESAM_ENC) {
            return InferenceResult(mapOf("features" to tensor(MobileSamAbi.EMBEDDING_SHAPE) { 1f }), facts)
        }
        val side = MobileSamAbi.MASK_SIDE
        val masks = tensor(maskShape) { logit(it / (side * side), it % side, it / side % side) }
        return InferenceResult(
            mapOf(
                "logits" to masks,
                "iou" to tensor(MobileSamAbi.SCORES_SHAPE) {
                    scores[it]
                },
            ),
            facts,
        )
    }

    private fun tensor(shape: List<Int>, value: (Int) -> Float): Tensor {
        val count = shape.reduce(Int::times)
        val data = ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder())
        repeat(count) { data.putFloat(value(it)) }
        data.rewind()
        return Tensor(TensorType.FLOAT32, shape, data)
    }
}

internal fun Tensor.values(): FloatBuffer = data.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer()
