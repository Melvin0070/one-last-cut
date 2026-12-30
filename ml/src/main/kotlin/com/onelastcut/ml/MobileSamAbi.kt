package com.onelastcut.ml

import com.onelastcut.core.model.TensorType

/**
 * How the exported MobileSAM pair is fed and read (`tools/models/abi.py`, version 1). The converter chooses the tensor
 * names, and the embedding has a different one in each file, so names always come from the pair's own manifest.
 *
 * The image is RGB in 0..1 with channels first, and the graph normalises it. Prompts are encoder input pixels, x then y,
 * and a slot without a prompt has the label [PADDING]. Masks are raw logits.
 */
data class MobileSamAbi(
    val image: String,
    val embeddingOut: String,
    val embeddingIn: String,
    val coords: String,
    val labels: String,
    val masks: String,
    val scores: String,
    /** Prompt slots in the decoder. The box takes two. */
    val points: Int,
) {
    internal fun encoder() = InferenceContract(
        mapOf(image to floats(IMAGE_SHAPE)),
        mapOf(embeddingOut to floats(EMBEDDING_SHAPE)),
        ReferenceOutputs.Encoder(embeddingOut),
    )

    internal fun decoder() = InferenceContract(
        mapOf(
            embeddingIn to floats(EMBEDDING_SHAPE),
            coords to floats(listOf(1, points, 2)),
            labels to floats(listOf(1, points)),
        ),
        mapOf(masks to floats(MASKS_SHAPE), scores to floats(SCORES_SHAPE)),
        ReferenceOutputs.Decoder(masks, scores),
    )

    private fun floats(shape: List<Int>) = TensorSpec(TensorType.FLOAT32, shape)

    companion object {
        const val INPUT_SIDE = 1024
        const val MASK_SIDE = 256
        const val CANDIDATES = 4

        const val PADDING = -1f
        const val NEGATIVE = 0f
        const val POSITIVE = 1f
        const val BOX_TOP_LEFT = 2f
        const val BOX_BOTTOM_RIGHT = 3f

        val IMAGE_SHAPE = listOf(1, 3, INPUT_SIDE, INPUT_SIDE)
        val EMBEDDING_SHAPE = listOf(1, 256, 64, 64)
        val MASKS_SHAPE = listOf(1, CANDIDATES, MASK_SIDE, MASK_SIDE)
        val SCORES_SHAPE = listOf(1, CANDIDATES)
    }
}
