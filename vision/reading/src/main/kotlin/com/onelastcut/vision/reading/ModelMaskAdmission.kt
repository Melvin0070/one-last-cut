package com.onelastcut.vision.reading

import java.util.BitSet

/** Identity of one caller-registered raster grid, not structural equality of its dimensions. */
class ModelMaskAdmissionRegistration(val width: Int, val height: Int) {
    internal val pixelCount: Int? = (width.toLong() * height).takeIf {
        width > 0 && height > 0 && it <= MAX_PIXELS
    }?.toInt()

    private companion object {
        // Includes a 1.2 × 1.1 m prompt at 0.5 mm/cell, while capping reads and scratch storage.
        const val MAX_PIXELS = 6_000_000L
    }
}

/** Half-open pixel bounds on the registration grid. */
data class ModelMaskAdmissionBox(val left: Int, val top: Int, val right: Int, val bottom: Int)

/**
 * One decoder candidate, in row-major order after caller-side registration and conversion to probabilities.
 * The caller must not mutate [probabilities] during construction. An incorrectly sized raster is not copied.
 */
class ModelMaskAdmissionCandidate(
    val registration: ModelMaskAdmissionRegistration,
    val predictedIou: Double,
    probabilities: FloatArray,
) {
    private val pixels = probabilities.takeIf { it.size == registration.pixelCount }?.copyOf()
    internal val hasRaster: Boolean get() = pixels != null

    fun probabilityAt(x: Int, y: Int): Float? {
        if (x !in 0 until registration.width || y !in 0 until registration.height) return null
        return pixels?.get(y * registration.width + x)
    }

    internal fun probabilityAtIndex(index: Int): Float = checkNotNull(pixels)[index]
}

enum class ModelMaskAdmissionIncomplete {
    INVALID_REGISTRATION,
    INVALID_BOX,
    INVALID_BATCH_SIZE,
    REGISTRATION_MISMATCH,
    INVALID_RASTER_SIZE,
    INVALID_PREDICTED_IOU,
    INVALID_PROBABILITY,
}

enum class ModelMaskAdmissionRefusal(val cause: String, val action: String) {
    OUTLINE_AMBIGUOUS("outline ambiguous", "tap the cloth once, use the mat, or switch to manual"),
}

sealed interface ModelMaskAdmissionResult {
    data class Incomplete internal constructor(
        val reason: ModelMaskAdmissionIncomplete,
        val candidateIndex: Int? = null,
    ) : ModelMaskAdmissionResult

    data class Refused internal constructor(val reason: ModelMaskAdmissionRefusal) : ModelMaskAdmissionResult

    /** Raw candidate proposal only. Not refined, confirmed or safe to use as cloth geometry. */
    class Proposal internal constructor(
        val candidateIndex: Int,
        val candidate: ModelMaskAdmissionCandidate,
        val box: ModelMaskAdmissionBox,
        val score: Double,
        val stability: Double,
        val largestComponentPixels: Int,
        val largestComponentPerimeterSides: Int,
    ) : ModelMaskAdmissionResult
}

/** Selection only, per 03-cloth-reading-ai §3.4. Does not run a model or prove registration/provenance. */
object ModelMaskAdmission {
    private const val MAX_CANDIDATES = 4
    private const val LOW = 0.3f
    private const val FOREGROUND = 0.5f
    private const val HIGH = 0.7f
    private const val MIN_SCORE = 0.6

    /**
     * Supply the complete ordered set (one through four decoder masks) for this prompt and grid.
     * Keep the list stable for this call. No candidate is returned if any input is invalid.
     * Stability counts the entire supplied raster. A candidate with foreground outside the box cannot be chosen: it is
     * never clipped to fit. It may still be the truer one, so the caller must not plan on the proposal, but compare it
     * with another reading, as [ClothCrossCheck] does.
     * For exact score ties the earlier candidate wins.
     */
    fun select(
        registration: ModelMaskAdmissionRegistration,
        box: ModelMaskAdmissionBox,
        candidates: List<ModelMaskAdmissionCandidate>,
    ): ModelMaskAdmissionResult {
        if (registration.pixelCount == null) {
            return ModelMaskAdmissionResult.Incomplete(ModelMaskAdmissionIncomplete.INVALID_REGISTRATION)
        }
        if (box.left < 0 || box.top < 0 || box.right > registration.width || box.bottom > registration.height ||
            box.left >= box.right || box.top >= box.bottom
        ) {
            return ModelMaskAdmissionResult.Incomplete(ModelMaskAdmissionIncomplete.INVALID_BOX)
        }
        if (candidates.size !in 1..MAX_CANDIDATES) {
            return ModelMaskAdmissionResult.Incomplete(ModelMaskAdmissionIncomplete.INVALID_BATCH_SIZE)
        }
        val width = box.right - box.left
        val height = box.bottom - box.top
        val area = width * height
        val perimeter = 2L * (width + height)
        var workspace: Workspace? = null
        var best: ModelMaskAdmissionResult.Proposal? = null
        for ((index, candidate) in candidates.withIndex()) {
            val scan = scan(candidate, registration, box)
            val error = scan.error
            if (error != null) return ModelMaskAdmissionResult.Incomplete(error, index)
            if (scan.outsideBox) continue
            val stability = scan.stability
            val score = candidate.predictedIou * stability
            if (score < MIN_SCORE || (best != null && score <= best.score)) continue

            val scratch = workspace ?: Workspace(area, width, height).also { workspace = it }
            val largest = scratch.largestComponent(candidate, box)
            if (100L * largest.pixels < 5L * area || 100L * largest.pixels > 95L * area ||
                100L * largest.perimeterSides > 30L * perimeter
            ) {
                continue
            }
            best = ModelMaskAdmissionResult.Proposal(
                index, candidate, box, score, stability, largest.pixels, largest.perimeterSides,
            )
        }
        return best ?: ModelMaskAdmissionResult.Refused(ModelMaskAdmissionRefusal.OUTLINE_AMBIGUOUS)
    }

    private class Scan(
        val error: ModelMaskAdmissionIncomplete? = null,
        val stability: Double = 0.0,
        val outsideBox: Boolean = false,
    )

    private fun scan(
        candidate: ModelMaskAdmissionCandidate,
        registration: ModelMaskAdmissionRegistration,
        box: ModelMaskAdmissionBox,
    ): Scan {
        if (candidate.registration !== registration) return Scan(ModelMaskAdmissionIncomplete.REGISTRATION_MISMATCH)
        if (!candidate.hasRaster) return Scan(ModelMaskAdmissionIncomplete.INVALID_RASTER_SIZE)
        if (!candidate.predictedIou.isFinite() || candidate.predictedIou !in 0.0..1.0) {
            return Scan(ModelMaskAdmissionIncomplete.INVALID_PREDICTED_IOU)
        }

        var lowerArea = 0
        var upperArea = 0
        var outside = false
        var index = 0
        for (y in 0 until registration.height) {
            for (x in 0 until registration.width) {
                val p = candidate.probabilityAtIndex(index++)
                if (!p.isFinite() || p !in 0f..1f) return Scan(ModelMaskAdmissionIncomplete.INVALID_PROBABILITY)
                if (p >= FOREGROUND && (x < box.left || x >= box.right || y < box.top || y >= box.bottom)) {
                    outside = true
                }
                if (p >= LOW) lowerArea++
                if (p >= HIGH) upperArea++
            }
        }
        return Scan(null, if (lowerArea == 0) 0.0 else upperArea.toDouble() / lowerArea, outside)
    }

    private class Component(val pixels: Int, val perimeterSides: Int)

    private class Workspace(private val area: Int, private val width: Int, private val height: Int) {
        private val seen = BitSet(area)
        private val queue = IntArray(area)

        /**
         * Read §3.4's "inside it" as inside the largest component, not any foreground fragment.
         * Count box boundary unit sides shared with that 4-connected component. A corner shares two.
         * When several components tie for largest, use the greatest contact so none bypasses the gate.
         */
        fun largestComponent(candidate: ModelMaskAdmissionCandidate, box: ModelMaskAdmissionBox): Component {
            seen.clear()
            var largest = 0
            var maxContact = 0
            val stride = candidate.registration.width
            val offset = box.top * stride + box.left
            for (start in 0 until area) {
                var tail = enqueue(start, 0, candidate, offset, stride)
                if (tail == 0) continue
                var head = 0
                var contact = 0
                while (head < tail) {
                    val index = queue[head++]
                    val x = index % width
                    val y = index / width
                    if (x == 0) contact++ else tail = enqueue(index - 1, tail, candidate, offset, stride)
                    if (x == width - 1) contact++ else tail = enqueue(index + 1, tail, candidate, offset, stride)
                    if (y == 0) contact++ else tail = enqueue(index - width, tail, candidate, offset, stride)
                    if (y == height - 1) contact++ else tail = enqueue(index + width, tail, candidate, offset, stride)
                }
                if (tail > largest || (tail == largest && contact > maxContact)) {
                    largest = tail
                    maxContact = contact
                }
            }
            return Component(largest, maxContact)
        }

        private fun enqueue(
            index: Int,
            tail: Int,
            candidate: ModelMaskAdmissionCandidate,
            offset: Int,
            stride: Int,
        ): Int {
            if (seen[index]) return tail
            seen.set(index)
            val p = candidate.probabilityAtIndex(offset + (index / width) * stride + index % width)
            if (p < FOREGROUND) return tail
            queue[tail] = index
            return tail + 1
        }
    }
}
