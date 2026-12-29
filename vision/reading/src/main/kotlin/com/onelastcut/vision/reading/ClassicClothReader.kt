package com.onelastcut.vision.reading

import com.onelastcut.core.model.Axis
import com.onelastcut.core.model.CaptureMode
import com.onelastcut.core.model.ClothReader
import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.ReadEdit
import com.onelastcut.core.model.ReadHints
import com.onelastcut.core.model.ReadResult
import com.onelastcut.core.model.ReadSession
import com.onelastcut.core.model.RectifiedPlan
import com.onelastcut.core.model.Refused
import com.onelastcut.core.model.SpokenText
import com.onelastcut.core.model.UncertainPolygon
import java.util.Collections
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A crop of the metric raster at 0.5 mm/px. [left] and [top] are the table-frame position of the crop's
 * upper-left pixel edge. Table y grows upward while rows grow downward, as in the rectify raster frame.
 * [RectifiedPlan] does not carry the raster origin, so the loader must state it rather than have it guessed here.
 */
class ClassicRasterCrop(val left: Mm, val top: Mm, val width: Int, val height: Int, val rgb: IntArray)

/** Loads the prompt-box crop for a plan, or null when no raster is available for it. */
fun interface ClassicRasterSource {
    fun crop(plan: RectifiedPlan): ClassicRasterCrop?
}

/**
 * CLASSIC mode (section 5) without edge refinement: the pixel-edge outline from [ClassicMatSegmenter] is
 * moved into the table frame and every segment carries [CLASSIC_UNREFINED_UNCERTAINTY]. No ModelRuntime is
 * reachable from here. Mat presence is the tailor's explicit confirmation in [ReadHints.matPresent].
 */
class ClassicClothReader(private val source: ClassicRasterSource) : ClothReader {
    override suspend fun open(plan: RectifiedPlan, hints: ReadHints): ReadSession =
        ClassicReadSession(read(plan, hints))

    internal fun read(plan: RectifiedPlan, hints: ReadHints): ReadResult {
        if (hints.mode != CaptureMode.CLASSIC) return refused("wrong_mode", "switch_mode")
        if (!hints.matPresent) return refusal(ClassicMatResult.NeedsMat)
        if (abs(plan.mmPerPx - CLASSIC_MM_PER_PIXEL) > 1e-9) return refusal(ClassicMatResult.InvalidCrop)
        val crop = source.crop(plan) ?: return refused("raster_missing", "retake")
        if (!crop.left.value.isFinite() || !crop.top.value.isFinite()) return refusal(ClassicMatResult.InvalidCrop)
        return when (val result = ClassicMatSegmenter.segment(crop.width, crop.height, crop.rgb, matPresent = true)) {
            is ClassicMatResult.Refusal -> refusal(result)
            is ClassicMatResult.Outline -> if (result.skipped.isEmpty()) {
                result.record(crop, plan, CaptureMode.CLASSIC, CLASSIC_UNREFINED_UNCERTAINTY)
            } else {
                // ClothRecord cannot carry a region that awaits the tailor, so a record would hide it.
                refused("unconfirmed_gaps", "use_manual_mode")
            }
        }
    }

    private fun refusal(result: ClassicMatResult.Refusal): Refused {
        val reason = when (result) {
            ClassicMatResult.NeedsMat -> "needs_mat"
            ClassicMatResult.AmbiguousColor -> "ambiguous_color"
            ClassicMatResult.UnsafeShape -> "unsafe_shape"
            ClassicMatResult.InvalidCrop -> "invalid_crop"
        }
        return Refused(SpokenText("classic_read.$reason"), SpokenText(result.action))
    }

    internal companion object {
        /**
         * Not measured. It stands until the section 4 refinement replaces it.
         */
        val CLASSIC_UNREFINED_UNCERTAINTY = CLASSIC_EDGE_UNCERTAINTY

        fun refused(reason: String, action: String) =
            Refused(SpokenText("classic_read.$reason"), SpokenText("classic_read.$action"))

        fun <T> frozen(items: List<T>): List<T> = Collections.unmodifiableList(ArrayList(items))
    }
}

/** The outline in the table frame, with [uncertainty] on every segment. The caller must have dealt with `skipped`. */
internal fun ClassicMatResult.Outline.record(
    crop: ClassicRasterCrop,
    plan: RectifiedPlan,
    mode: CaptureMode,
    uncertainty: Mm,
): ClothRecord {
    fun toTable(ring: List<ClassicMatPoint>): UncertainPolygon {
        val vertices = ring.map { PointMm(Mm(crop.left.value + it.x.value), Mm(crop.top.value - it.y.value)) }
        return UncertainPolygon(
            ClassicClothReader.frozen(vertices), ClassicClothReader.frozen(List(vertices.size) { uncertainty }),
        )
    }
    return ClothRecord(
        outline = toTable(outer),
        holes = ClassicClothReader.frozen(holes.map(::toTable)),
        borders = emptyList(),
        flaws = emptyList(),
        // Irregular blocks phase rules until the tailor states the repeat; None would claim a plain cloth.
        repeat = PrintRepeat.Irregular,
        grainAxis = Axis.X,
        oneWay = false,
        tableToCloth = null,
        captureMode = mode,
        corrections = 0,
        partial = plan.partial,
    )
}

/**
 * Applies edits that need no geometry. Geometry edits, including removing a hole the mat showed through,
 * would add cloth this reader never saw, so they are refused without discarding the record.
 */
internal class ClassicReadSession(initial: ReadResult) : ReadSession {
    private val current = MutableStateFlow(initial)
    private var closed = false

    override val result: StateFlow<ReadResult> = current.asStateFlow()

    override suspend fun apply(edit: ReadEdit): ReadResult = synchronized(this) { edit(edit) }

    private fun edit(edit: ReadEdit): ReadResult {
        check(!closed) { "apply() after close()" }
        val record = current.value as? ClothRecord ?: return current.value
        val edited = when (edit) {
            is ReadEdit.AddFlaw -> record.copy(flaws = record.flaws + edit.flaw)
            is ReadEdit.RemoveFlaw -> record.copy(flaws = record.flaws.filterNot { it.id == edit.id })
            is ReadEdit.SetRepeat -> record.copy(repeat = edit.repeat)
            is ReadEdit.SetOneWay -> record.copy(oneWay = edit.oneWay)
            else -> return ClassicClothReader.refused("edit_unsupported", "use_manual_mode")
        }
        return edited.copy(corrections = record.corrections + 1).also { current.value = it }
    }

    override fun close() {
        closed = true
    }
}
