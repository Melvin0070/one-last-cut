package com.onelastcut.vision.reading

import com.onelastcut.core.model.CaptureId
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.ReadEdit
import java.util.Collections

/** One token per exact metric raster of a single still. [topLeft] is its outer corner in table mm, with table Y up. */
internal class MaskTapRaster(
    val captureId: CaptureId,
    val topLeft: PointMm,
    val mmPerPixel: Mm,
    val width: Int,
    val height: Int,
)

internal enum class MaskTapRotation { NONE, CLOCKWISE, HALF_TURN, COUNTERCLOCKWISE }

/**
 * The preprocessor supplies the realized crop in raster pixels, its rotation (not camera rotation),
 * uniform model-pixels-per-raster-pixel scale and placement of the rotated crop's upper-left edge.
 */
internal data class MaskTapTransform(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
    val rotation: MaskTapRotation,
    val scale: Double,
    val offsetX: Double,
    val offsetY: Double,
    val modelWidth: Int,
    val modelHeight: Int,
)

internal enum class MaskTapSign { POSITIVE, NEGATIVE }

/** Continuous model coordinates from the upper-left pixel edge. Pixel centres are at half-integers. */
internal data class MaskTapPoint(val x: Double, val y: Double, val sign: MaskTapSign)

/** Identity, not point equality or a reused sequence number, binds asynchronous work to a revision. */
internal class MaskTapRevision(points: List<MaskTapPoint>) {
    val points: List<MaskTapPoint> = Collections.unmodifiableList(ArrayList(points))
}

internal enum class MaskTapRefusal {
    WRONG_RASTER,
    STALE_REVISION,
    LIMIT_REACHED,
    NONFINITE_POINT,
    OUTSIDE_CROP,
    OUTSIDE_OCCUPIED_MODEL,
}

internal sealed interface MaskTapUpdate {
    data class Appended(val revision: MaskTapRevision) : MaskTapUpdate
    data class Rejected(val reason: MaskTapRefusal) : MaskTapUpdate
}

/**
 * Keeps signed refinements to the existing box prompt, in tap order, without an encoder or decoder.
 * The owner stamps a tap with the raster and revision from its originating view, not the latest view.
 * A future inference owner must bind its embedding to the same raster and preprocessing, and serialize
 * result publication with edits and session replacement. A current revision is not mask acceptance.
 */
internal class MaskTapPrompts private constructor(
    private val raster: MaskTapRaster,
    private val transform: MaskTapTransform,
    private val limit: Int,
    private val right: Double,
    private val bottom: Double,
) {
    private var revision = MaskTapRevision(emptyList())

    @Synchronized
    fun current(): MaskTapRevision = revision

    @Synchronized
    fun isCurrent(candidate: MaskTapRevision): Boolean = candidate === revision

    @Synchronized
    fun append(source: MaskTapRaster, expected: MaskTapRevision, tap: ReadEdit.Tap): MaskTapUpdate {
        fun reject(reason: MaskTapRefusal) = MaskTapUpdate.Rejected(reason)

        if (source !== raster) return reject(MaskTapRefusal.WRONG_RASTER)
        if (expected !== revision) return reject(MaskTapRefusal.STALE_REVISION)
        if (revision.points.size == limit) return reject(MaskTapRefusal.LIMIT_REACHED)
        if (!tap.at.x.value.isFinite() || !tap.at.y.value.isFinite()) return reject(MaskTapRefusal.NONFINITE_POINT)

        val u = (tap.at.x.value - raster.topLeft.x.value) / raster.mmPerPixel.value - transform.left
        val v = (raster.topLeft.y.value - tap.at.y.value) / raster.mmPerPixel.value - transform.top
        if (!inside(u, 0.0, transform.width.toDouble()) || !inside(v, 0.0, transform.height.toDouble())) {
            return reject(MaskTapRefusal.OUTSIDE_CROP)
        }
        val (x, y) = when (transform.rotation) {
            MaskTapRotation.NONE -> u to v
            MaskTapRotation.CLOCKWISE -> transform.height - v to u
            MaskTapRotation.HALF_TURN -> transform.width - u to transform.height - v
            MaskTapRotation.COUNTERCLOCKWISE -> v to transform.width - u
        }
        val modelX = transform.offsetX + x * transform.scale
        val modelY = transform.offsetY + y * transform.scale
        // Check the occupied rectangle rather than the tensor's bounds, since its remaining pixels are padding.
        if (!inside(modelX, transform.offsetX, right) || !inside(modelY, transform.offsetY, bottom)) {
            return reject(MaskTapRefusal.OUTSIDE_OCCUPIED_MODEL)
        }
        val sign = if (tap.onCloth) MaskTapSign.POSITIVE else MaskTapSign.NEGATIVE
        revision = MaskTapRevision(revision.points + MaskTapPoint(modelX, modelY, sign))
        return MaskTapUpdate.Appended(revision)
    }

    companion object {
        // A resource ceiling, not a model tensor contract or field-tuned prompt budget.
        const val MAX_TAPS = 64

        fun create(raster: MaskTapRaster, transform: MaskTapTransform, limit: Int): MaskTapPrompts? {
            if (limit !in 1..MAX_TAPS || !validRaster(raster)) return null
            val (left, top, width, height, rotation, scale, offsetX, offsetY, modelWidth, modelHeight) = transform
            if (left < 0 || top < 0 || width <= 0 || height <= 0 ||
                left.toLong() + width > raster.width || top.toLong() + height > raster.height ||
                !scale.isFinite() || scale <= 0.0 || offsetX < 0.0 || offsetY < 0.0 ||
                modelWidth <= 0 || modelHeight <= 0
            ) {
                return null
            }
            val swapped = rotation == MaskTapRotation.CLOCKWISE || rotation == MaskTapRotation.COUNTERCLOCKWISE
            val right = offsetX + (if (swapped) height else width) * scale
            val bottom = offsetY + (if (swapped) width else height) * scale
            if (!(right > offsetX && right <= modelWidth && bottom > offsetY && bottom <= modelHeight)) return null
            return MaskTapPrompts(raster, transform, limit, right, bottom)
        }

        private fun validRaster(raster: MaskTapRaster): Boolean {
            val step = raster.mmPerPixel.value
            if (raster.captureId.value.isBlank() || !step.isFinite() || step <= 0 || raster.width <= 0 ||
                raster.height <= 0
            ) {
                return false
            }
            val left = raster.topLeft.x.value
            val top = raster.topLeft.y.value
            val right = left + raster.width * step
            val bottom = top - raster.height * step
            return listOf(left, top, right, bottom).all { it.isFinite() && Math.ulp(it) <= step / 2 }
        }

        private fun inside(value: Double, min: Double, max: Double) = value >= min && value < max
    }
}
