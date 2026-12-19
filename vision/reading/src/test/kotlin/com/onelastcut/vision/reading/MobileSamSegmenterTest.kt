package com.onelastcut.vision.reading

import com.onelastcut.core.model.Backend
import com.onelastcut.core.model.BackendReport
import com.onelastcut.core.model.InferenceResult
import com.onelastcut.core.model.InferenceStage
import com.onelastcut.core.model.ModelId
import com.onelastcut.core.model.ModelRuntime
import com.onelastcut.core.model.Tensor
import com.onelastcut.core.model.TensorType
import com.onelastcut.core.model.fakes.FakeModelRuntime
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest

/**
 * Test-only stub: an 8x8 "encoder" that copies brightness into a 2x2x2 embedding, and a "decoder" whose 2 candidate
 * masks are the box region and its complement. It is not MobileSAM and proves only the plumbing.
 */
private class StubSam(private val installed: Boolean = true, private val badScores: Boolean = false) : ModelRuntime {
    private val facts = FakeModelRuntime()
    val calls = mutableListOf<Pair<ModelId, Map<String, Tensor>>>()

    override suspend fun selfTest() = BackendReport(
        trials = emptyList(),
        chosen = mapOf(
            ModelId.MOBILESAM_ENC to Backend.CPU.takeIf { installed },
            ModelId.MOBILESAM_DEC to Backend.CPU.takeIf { installed },
        ),
        soc = "stub",
        fingerprint = "stub",
        delegateVersion = null,
    )

    override suspend fun warm(model: ModelId) = Unit
    override fun release(model: ModelId) = Unit

    override suspend fun run(model: ModelId, inputs: Map<String, Tensor>): InferenceResult {
        calls += model to inputs
        val baseFacts = facts.run(model, emptyMap()).facts
        if (model == ModelId.MOBILESAM_ENC) {
            val embedding = floats(listOf(1, 2, 2, 2), FloatArray(8) { 1f })
            return InferenceResult(mapOf("image_embeddings" to embedding), baseFacts)
        }
        val c = inputs.getValue("point_coords").data.order(ByteOrder.nativeOrder()).asFloatBuffer()
        val x0 = c.get(0)
        val y0 = c.get(1)
        val x1 = c.get(2)
        val y1 = c.get(3)
        val side = 8
        val masks = FloatArray(2 * side * side) { i ->
            val k = i / (side * side)
            val u = i % side + 0.5f
            val v = (i / side) % side + 0.5f
            val inside = u in x0..x1 && v in y0..y1
            if (inside xor (k == 1)) 5f else -5f
        }
        val scores = if (badScores) {
            floats(listOf(1, 3), floatArrayOf(0.9f, 0.1f, 0f))
        } else {
            floats(listOf(1, 2), floatArrayOf(0.9f, 0.2f))
        }
        return InferenceResult(mapOf("masks" to floats(listOf(1, 2, side, side), masks), "scores" to scores), baseFacts)
    }

    private fun floats(shape: List<Int>, v: FloatArray): Tensor {
        val b = ByteBuffer.allocateDirect(v.size * 4).order(ByteOrder.nativeOrder())
        v.forEach { b.putFloat(it) }
        b.rewind()
        return Tensor(TensorType.FLOAT32, shape, b)
    }
}

class MobileSamSegmenterTest {
    private val abi = MobileSamAbi(inputSide = 8, embeddingShape = listOf(1, 2, 2, 2))

    @Test
    fun missingModelRefusesWithoutRunning() = runTest {
        val stub = StubSam(installed = false)
        val logs = mutableListOf<MobileSamCall>()
        val refusal = MobileSamSegmenter(stub, abi) { logs += it }.encode(16, 16, IntArray(256))
        val missing = assertIs<MobileSamResult.ModelNotInstalled>(refusal)
        assertEquals(listOf(ModelId.MOBILESAM_ENC, ModelId.MOBILESAM_DEC), missing.missing)
        assertEquals(0, stub.calls.size)
        assertEquals(0, logs.size)
    }

    @Test
    fun encoderOnceDecoderPerPromptAndEveryCallTimed() = runTest {
        val stub = StubSam()
        val logs = mutableListOf<MobileSamCall>()
        val sam = MobileSamSegmenter(stub, abi) { logs += it }
        assertNull(sam.encode(16, 16, IntArray(256) { 0xffffff }))
        val box = PromptBox(4.0, 4.0, 12.0, 12.0)
        val first = assertIs<MobileSamResult.Masks>(sam.decode(box))
        sam.decode(box, listOf(PromptPoint(8.0, 8.0, onCloth = true)))
        val models = stub.calls.map { it.first }
        assertEquals(listOf(ModelId.MOBILESAM_ENC, ModelId.MOBILESAM_DEC, ModelId.MOBILESAM_DEC), models)
        assertEquals(listOf(InferenceStage.ENCODE, InferenceStage.DECODE, InferenceStage.DECODE), logs.map { it.stage })
        assertEquals(listOf(0, 2, 3), logs.map { it.prompts })

        // Image is RGB in [0,1], NHWC; the 16 px crop is halved to fit 8.
        val image = stub.calls[0].second.getValue("image")
        assertEquals(listOf(1, 8, 8, 3), image.shape)
        assertEquals(1f, image.data.order(ByteOrder.nativeOrder()).asFloatBuffer().get(0))
        // Box corners carry SAM labels 2 and 3, in model input pixels.
        val labels = stub.calls[1].second.getValue("point_labels").data.order(ByteOrder.nativeOrder()).asFloatBuffer()
        assertEquals(listOf(2f, 3f), listOf(labels.get(0), labels.get(1)))

        // Best candidate first; the box mask maps back to the box in crop pixels.
        assertEquals(0.9, first.candidates[0].score, 1e-6)
        val mask = first.candidates[0].mask
        assertEquals(true, mask[8 * 16 + 8])
        assertEquals(false, mask[1 * 16 + 1])
    }

    @Test
    fun aDecoderWithTheWrongShapeIsRefusedNotReinterpreted() = runTest {
        val sam = MobileSamSegmenter(StubSam(badScores = true), abi) {}
        sam.encode(16, 16, IntArray(256))
        assertIs<MobileSamResult.ContractMismatch>(sam.decode(PromptBox(0.0, 0.0, 8.0, 8.0)))
        val wrongEmbedding = MobileSamSegmenter(StubSam(), abi.copy(embeddingShape = listOf(1, 64, 64, 256))) {}
        assertIs<MobileSamResult.ContractMismatch>(wrongEmbedding.encode(16, 16, IntArray(256)))
    }

    @Test
    fun boxComesFromTheTagHull() {
        // Crop top-left at table (100, 900) mm; hull spans x 120..420, y 300..880.
        val box = promptBoxFromTagHull(120.0, 300.0, 420.0, 880.0, 100.0, 900.0)
        assertEquals(PromptBox(40.0, 40.0, 640.0, 1200.0), box)
    }
}
