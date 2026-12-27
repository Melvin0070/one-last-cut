package com.onelastcut.vision.capture

import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.TagId
import java.util.Collections
import kotlin.math.abs
import kotlin.math.sqrt

enum class TagPair(a: Int, b: Int) {
    T0_T1(0, 1),
    T1_T4(1, 4),
    T4_T3(4, 3),
    T3_T0(3, 0),
    T0_T4(0, 4),
    T1_T3(1, 3),
    T1_T2(1, 2),
    T2_T5(2, 5),
    T5_T4(5, 4),
    T1_T5(1, 5),
    T2_T4(2, 4),
    T0_T2(0, 2),
    T3_T5(3, 5),
    T0_T5(0, 5),
    T2_T3(2, 3),
    ;

    val first = TagId(a)
    val second = TagId(b)
    val optional get() = ordinal >= T0_T2.ordinal
}

internal val tableTags = (0..5).map(::TagId)
internal fun <K, V> snapshot(map: Map<K, V>): Map<K, V> = Collections.unmodifiableMap(LinkedHashMap(map))

enum class SurveyGroup { LEFT, RIGHT, BOTH }

internal fun SurveyGroup.pairs(): List<TagPair> = TagPair.entries.filter {
    when (this) {
        SurveyGroup.LEFT -> it.ordinal <= TagPair.T1_T3.ordinal
        SurveyGroup.RIGHT -> it == TagPair.T1_T4 || it.ordinal in TagPair.T1_T2.ordinal..TagPair.T2_T4.ordinal
        SurveyGroup.BOTH -> !it.optional
    }
}

data class SurveyInput(val distances: Map<TagPair, Mm>, val checkBars: Map<TagId, Mm>)

sealed interface SurveyResult {
    class Solved internal constructor(
        val input: SurveyInput,
        val centres: Map<TagId, PointMm>,
        val rms: Mm,
        val residuals: Map<TagPair, Mm>,
    ) : SurveyResult

    data class Refused(val cause: SurveyCause, val action: SurveyAction) : SurveyResult
}

sealed interface SurveyCause {
    data class InvalidDistance(val pair: TagPair) : SurveyCause
    data class InvalidCheckBar(val tag: TagId) : SurveyCause
    data class PrintScale(val tag: TagId, val percent: Double) : SurveyCause
    data class InconsistentDistances(val group: SurveyGroup, val rms: Mm) : SurveyCause
    data class OverlappingMarkers(val pair: TagPair) : SurveyCause
    data object UnknownCheckBar : SurveyCause
    data object UnreliableLayout : SurveyCause
}

sealed interface SurveyAction {
    data class EnterDistance(val pair: TagPair) : SurveyAction
    data class EnterCheckBar(val tag: TagId) : SurveyAction
    data class Reprint(val tag: TagId) : SurveyAction
    data class ReMeasure(val group: SurveyGroup) : SurveyAction
    data class ReMeasureReading(val pair: TagPair) : SurveyAction
    data object CheckLayout : SurveyAction
}

private const val MAX_RMS_MM = 1.0

// Provisional conservative guard: averaging over all readings can hide a large individual discrepancy.
private const val MAX_PEAK_MM = 1.0

/** The largest residual an accepted survey can carry. The still audit must be able to live with it (decision 0028). */
const val SURVEY_RESIDUAL_LIMIT_MM = MAX_RMS_MM

fun solveSurvey(input: SurveyInput): SurveyResult {
    val readings = SurveyInput(snapshot(input.distances), snapshot(input.checkBars))
    fun refuse(cause: SurveyCause, action: SurveyAction) = SurveyResult.Refused(cause, action)
    if (readings.checkBars.keys.any { it !in tableTags }) {
        return refuse(SurveyCause.UnknownCheckBar, SurveyAction.CheckLayout)
    }
    for (tag in tableTags) {
        val value = readings.checkBars[tag]?.value
        if (value == null || !value.isFinite() || value <= 0) {
            return refuse(SurveyCause.InvalidCheckBar(tag), SurveyAction.EnterCheckBar(tag))
        }
        if (abs(value - 100) > 0.5) return refuse(SurveyCause.PrintScale(tag, value), SurveyAction.Reprint(tag))
    }
    val extra = readings.distances.keys.any(TagPair::optional)
    val pairs = TagPair.entries.filter { extra || !it.optional }
    for (pair in pairs) {
        val value = readings.distances[pair]?.value
        // Bound the computation far above any tape measurement for this kit.
        if (value == null || !value.isFinite() || value <= 0 || value > 1_000_000) {
            return refuse(SurveyCause.InvalidDistance(pair), SurveyAction.EnterDistance(pair))
        }
    }
    val data = pairs.associateWith { readings.distances.getValue(it).value }
    val seed = rectangleSeed(data)
    val fit = fitDistances(data, seed)
    if (fit == null) {
        val outlier = if (extra) uniqueOutlier(data, seed) else null
        return refuse(
            SurveyCause.UnreliableLayout,
            outlier?.let(SurveyAction::ReMeasureReading) ?: SurveyAction.CheckLayout,
        )
    }
    if (!fit.consistent()) {
        val left = groupError(fit, SurveyGroup.LEFT)
        val right = groupError(fit, SurveyGroup.RIGHT)
        val group = when {
            left > 1.5 * right -> SurveyGroup.LEFT
            right > 1.5 * left -> SurveyGroup.RIGHT
            else -> SurveyGroup.BOTH
        }
        val outlier = if (extra) uniqueOutlier(data, seed) else null
        return refuse(
            SurveyCause.InconsistentDistances(group, Mm(fit.rms)),
            outlier?.let(SurveyAction::ReMeasureReading)
                ?: SurveyAction.ReMeasure(if (extra) SurveyGroup.BOTH else group),
        )
    }
    // The inscribed disks overlap at this spacing for every possible square orientation.
    val tooClose = TagPair.entries.firstOrNull { fit.length(it) < TAG_SIZE.value / 1000.0 }
    if (tooClose != null) return refuse(SurveyCause.OverlappingMarkers(tooClose), SurveyAction.CheckLayout)
    return SurveyResult.Solved(
        readings,
        snapshot(tableTags.associateWith { PointMm(Mm(fit.x(it.value)), Mm(fit.y(it.value))) }),
        Mm(fit.rms),
        snapshot(fit.residuals.mapValues { Mm(it.value) }),
    )
}

private fun DistanceFit.consistent() = rms <= MAX_RMS_MM && residuals.values.all { abs(it) <= MAX_PEAK_MM }

private fun groupError(fit: DistanceFit, group: SurveyGroup): Double {
    val values = group.pairs().map(fit.residuals::getValue)
    return sqrt(values.sumOf { it * it } / values.size)
}

private fun uniqueOutlier(data: Map<TagPair, Double>, seed: DoubleArray): TagPair? = data.keys.filter { omitted ->
    val fit = fitDistances(data - omitted, seed) ?: return@filter false
    fit.consistent() && abs(fit.length(omitted) - data.getValue(omitted)) > MAX_PEAK_MM
}.singleOrNull()
