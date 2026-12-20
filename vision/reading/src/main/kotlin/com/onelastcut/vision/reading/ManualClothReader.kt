package com.onelastcut.vision.reading

import com.onelastcut.core.model.CaptureResult
import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.FileRef
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.Polygon
import com.onelastcut.core.model.ReadEdit
import com.onelastcut.core.model.ReadResult
import com.onelastcut.core.model.RectifiedPlan
import com.onelastcut.core.model.RectifyResult
import com.onelastcut.core.model.Refused
import com.onelastcut.core.model.SpokenText
import com.onelastcut.core.model.Still

/**
 * Registration from the trusted rectification/raster producer, after accepting the still and storing the
 * metric image. [left] and [top] describe the upper-left pixel edge in table mm, not the source image origin.
 * For a partial still, [partialCoverage] is the already inset, audited usable region, not the raw tag hull.
 */
data class AcceptedManualRaster(
    val frame: ManualFrameId,
    val sourceImageRef: FileRef,
    val imageRef: FileRef,
    val left: Mm,
    val top: Mm,
    val widthPx: Int,
    val heightPx: Int,
    val partialCoverage: Polygon? = null,
)

sealed interface ManualReadOpen {
    data class Opened(val session: ManualReadSession) : ManualReadOpen
    data class Rejected(val refusal: Refused) : ManualReadOpen
}

sealed interface ManualReadHandoff {
    /** Keep the calibration guard separate from the record's per-segment placement uncertainty. */
    class Confirmed internal constructor(
        val frame: ManualFrameId,
        val imageRef: FileRef,
        val baseGuard: Mm,
        val accuracyMeasured: Boolean,
        val record: ClothRecord,
    ) : ManualReadHandoff

    data class Rejected(val refusal: Refused) : ManualReadHandoff
}

/**
 * Manual-only entry point for accepted metric stills. This checks registration, not measurement accuracy.
 * The bare ClothReader contract cannot carry capture identity, the accepted raster bounds, or stamped edits.
 */
class ManualClothReader {
    fun open(
        capture: CaptureResult,
        rectification: RectifyResult,
        raster: AcceptedManualRaster?,
        repeat: ManualRepeatChoice,
    ): ManualReadOpen {
        val still = when (capture) {
            is Refused -> return ManualReadOpen.Rejected(capture)
            is Still -> capture
        }
        val plan = when (rectification) {
            is Refused -> return ManualReadOpen.Rejected(rectification)
            is RectifiedPlan -> rectification
        }
        val frame = ManualFrameId(still.meta.captureId, plan.surveyId)
        if (raster == null) return reject("raster_missing")
        if (frame.capture.value.isBlank() || frame.survey.value.isBlank() || still.imageRef.path.isBlank() ||
            plan.imageRef.path.isBlank() || raster.frame != frame || raster.sourceImageRef != still.imageRef ||
            raster.imageRef != plan.imageRef || plan.partial != (still.partial != null)
        ) {
            return reject("raster_mismatch")
        }
        if (plan.mmPerPx != METRIC_MM_PER_PIXEL || !plan.baseGuard.value.isFinite() || plan.baseGuard.value <= 0) {
            return reject("invalid_metric_plan")
        }
        val hull = convexRing(plan.tagHull) ?: return reject("invalid_coverage")
        val coverage = if (plan.partial) {
            val inset = raster.partialCoverage?.let(::convexRing) ?: return reject("invalid_coverage")
            if (!hull.strictlyContains(inset)) return reject("invalid_coverage")
            inset
        } else {
            if (raster.partialCoverage != null) return reject("invalid_coverage")
            hull
        }
        val footprint = raster.footprint() ?: return reject("invalid_raster")
        if (!footprint.covers(coverage)) return reject("invalid_coverage")
        val editor = ManualTableEditor(PrecertifiedManualFrame(frame, coverage.polygon, plan.partial), repeat)
        val session =
            ManualReadSession(editor, frame, plan.imageRef, plan.baseGuard, plan.accuracyMeasured, plan.partial)
        return ManualReadOpen.Opened(session)
    }

    private fun AcceptedManualRaster.footprint(): ManualRing? {
        if (widthPx <= 0 || heightPx <= 0) return null
        val right = Mm(left.value + widthPx * METRIC_MM_PER_PIXEL)
        val bottom = Mm(top.value - heightPx * METRIC_MM_PER_PIXEL)
        return convexRing(
            Polygon(listOf(PointMm(left, top), PointMm(right, top), PointMm(right, bottom), PointMm(left, bottom))),
        )
    }

    private companion object {
        const val METRIC_MM_PER_PIXEL = 0.5

        fun convexRing(polygon: Polygon) = ManualRing.read(polygon)?.takeIf { it.convex }
        fun reject(reason: String) = ManualReadOpen.Rejected(manualRefusal(reason, "retake"))
    }
}

/** Display [imageRef], edit against [snapshot], then confirm explicitly before passing a record downstream. */
class ManualReadSession internal constructor(
    private val editor: ManualTableEditor,
    val frame: ManualFrameId,
    val imageRef: FileRef,
    private val baseGuard: Mm,
    private val accuracyMeasured: Boolean,
    private val partial: Boolean,
) : AutoCloseable {
    val snapshot: ManualEditSnapshot get() = editor.snapshot

    /** [currentFrame] comes from the active still and mapping, not the queued edit or this session. */
    fun apply(
        currentFrame: ManualFrameId,
        stamp: ManualEditStamp,
        coordinates: ManualCoordinates,
        edit: ReadEdit,
        mmPerScreenPixel: List<Double>? = null,
    ): ReadResult {
        if (partial && edit is ReadEdit.ConfirmBorder) {
            // The editor cannot distinguish a physical edge from a clipped edge on a partial still.
            val current = editor.readSnapshot(currentFrame, stamp)
            return (current as? Refused) ?: manualRefusal("partial_border_unsupported", "capture_full_cloth")
        }
        return editor.apply(currentFrame, stamp, coordinates, edit, mmPerScreenPixel)
    }

    /** Rechecks the active frame and exact snapshot atomically; does not turn a refusal into a record. */
    fun confirm(currentFrame: ManualFrameId, stamp: ManualEditStamp): ManualReadHandoff =
        when (val result = editor.readSnapshot(currentFrame, stamp)) {
            is Refused -> ManualReadHandoff.Rejected(result)
            is ClothRecord -> ManualReadHandoff.Confirmed(frame, imageRef, baseGuard, accuracyMeasured, result)
        }

    override fun close() = editor.close()
}

private fun manualRefusal(reason: String, action: String) =
    Refused(SpokenText("manual_read.$reason"), SpokenText("manual_read.$action"))
