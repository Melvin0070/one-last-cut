package com.onelastcut.vision.reading

import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.ReadEdit
import com.onelastcut.core.model.RepeatSource
import com.onelastcut.core.model.VecMm
import kotlin.math.abs
import kotlin.math.hypot

sealed interface RepeatProposal {
    data object Plain : RepeatProposal
    data object Irregular : RepeatProposal
    data class NoEstimate(val reason: RepeatRefusal) : RepeatProposal

    /** A suggestion, not a cloth rule. Autocorrelation gives displacement, not absolute motif phase. */
    class Regular internal constructor(
        val v1: VecMm,
        val v2: VecMm?,
        val confidence: Double,
        val hits: Int,
        val predicted: Int,
        val sampledArea: RepeatArea,
    ) : RepeatProposal {
        val strong: Boolean get() = hits >= 6 && confidence >= 0.5
    }
}

enum class RepeatRefusal {
    MISSING_RASTER,
    INVALID_RASTER,
    UNSUPPORTED_PITCH,
    RASTER_LIMIT,
    NO_USABLE_WINDOW,
    MISSING_LUMA,
    UNDERSAMPLED_TEXTURE,
    PEAK_LIMIT,
}

/** Sampled footprint in table mm, for displaying the proposal and selecting a visible motif. */
class RepeatArea internal constructor(val left: Mm, val top: Mm, val side: Mm) {
    internal fun contains(point: PointMm) =
        point.x.value >= left.value && point.x.value < left.value + side.value &&
            point.y.value <= top.value && point.y.value > top.value - side.value
}

sealed interface RepeatChoice {
    data object Plain : RepeatChoice
    data object Irregular : RepeatChoice
    data class AcceptMeasured(val motifAtTable: PointMm) : RepeatChoice
    data class Enter(val v1: VecMm, val v2: VecMm?, val motifAtTable: PointMm) : RepeatChoice
}

/** Pattern analysis only. Run on the reading worker, not the UI thread. */
class RepeatEstimator {
    fun estimate(raster: MetricRepeatRaster?): RepeatProposal {
        if (raster == null) return RepeatProposal.NoEstimate(RepeatRefusal.MISSING_RASTER)
        raster.inputRefusal()?.let { return RepeatProposal.NoEstimate(it) }
        val window = raster.largestWindow() ?: return RepeatProposal.NoEstimate(RepeatRefusal.NO_USABLE_WINDOW)
        val samples = raster.sample(window) ?: return RepeatProposal.NoEstimate(RepeatRefusal.MISSING_LUMA)
        return analyzeRepeat(samples, window.bounds(raster.topLeftTable))
    }

    /** No proposal writes a print rule until the tailor makes a choice. Null means invalid selection. */
    fun resolve(proposal: RepeatProposal, choice: RepeatChoice): ReadEdit.SetRepeat? {
        val repeat = when (choice) {
            RepeatChoice.Plain -> PrintRepeat.None
            RepeatChoice.Irregular -> PrintRepeat.Irregular
            is RepeatChoice.AcceptMeasured -> {
                if (proposal !is RepeatProposal.Regular ||
                    !proposal.sampledArea.contains(choice.motifAtTable)
                ) {
                    return null
                }
                PrintRepeat.Regular(
                    proposal.v1, proposal.v2, choice.motifAtTable.vector(), proposal.confidence, RepeatSource.MEASURED,
                )
            }
            is RepeatChoice.Enter -> {
                if (!choice.motifAtTable.isFinite() || !validBasis(choice.v1, choice.v2)) return null
                // No autocorrelation confidence is claimed for a tailor entry.
                PrintRepeat.Regular(choice.v1, choice.v2, choice.motifAtTable.vector(), 0.0, RepeatSource.TAILOR)
            }
        }
        return ReadEdit.SetRepeat(repeat)
    }
}

private fun PointMm.vector() = VecMm(x, y)

private fun validBasis(v1: VecMm, v2: VecMm?): Boolean {
    val a = hypot(v1.dx.value, v1.dy.value)
    if (!a.isFinite() || a <= 0.0) return false
    if (v2 == null) return true
    val b = hypot(v2.dx.value, v2.dy.value)
    if (!b.isFinite() || b <= 0.0) return false
    val determinant = (v1.dx.value / a) * (v2.dy.value / b) - (v1.dy.value / a) * (v2.dx.value / b)
    return abs(determinant) > 1e-6
}

internal fun mmVector(x: Double, y: Double) = VecMm(Mm(x), Mm(-y))
