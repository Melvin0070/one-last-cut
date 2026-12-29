package com.onelastcut.vision.reading

import com.onelastcut.core.model.CaptureMode
import com.onelastcut.core.model.ClothReader
import com.onelastcut.core.model.ModelRuntime
import com.onelastcut.core.model.ReadHints
import com.onelastcut.core.model.ReadResult
import com.onelastcut.core.model.ReadSession
import com.onelastcut.core.model.RectifiedPlan
import com.onelastcut.core.model.Refused
import com.onelastcut.core.model.SpokenText
import com.onelastcut.ml.MobileSamAbi
import kotlin.math.abs

/**
 * AI mode behind the same interface as [ClassicClothReader], with the same refusals for what a record cannot carry. It
 * never falls back by itself: the caller decides what to read with instead, and says so.
 */
class ModelClothReader(
    private val source: ClassicRasterSource,
    private val runtime: ModelRuntime,
    private val abi: MobileSamAbi,
    private val record: (MobileSamCall) -> Unit,
) : ClothReader {
    override suspend fun open(plan: RectifiedPlan, hints: ReadHints): ReadSession =
        ClassicReadSession(read(plan, hints))

    internal suspend fun read(plan: RectifiedPlan, hints: ReadHints): ReadResult {
        if (hints.mode != CaptureMode.AI) return refused("wrong_mode")
        if (abs(plan.mmPerPx - CLASSIC_MM_PER_PIXEL) > 1e-9) return refused("invalid_crop")
        val crop = source.crop(plan) ?: return refused("raster_missing")
        if (!crop.left.value.isFinite() || !crop.top.value.isFinite()) return refused("invalid_crop")
        val segmenter = ModelClothSegmenter(runtime, abi, record)
        return when (val result = segmenter.segment(crop.width, crop.height, crop.rgb, hints.matPresent)) {
            is ModelClothResult.Refusal -> refused(result.fault.name.lowercase())
            is ModelClothResult.Outline -> if (result.shape.skipped.isEmpty()) {
                result.shape.record(crop, plan, CaptureMode.AI, result.uncertainty)
            } else {
                refused("unconfirmed_gaps")
            }
        }
    }

    private fun refused(reason: String) = Refused(SpokenText("ai_read.$reason"), SpokenText("ai_read.use_another_mode"))
}
