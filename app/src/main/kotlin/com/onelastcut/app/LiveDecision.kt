package com.onelastcut.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.onelastcut.core.model.Shortfall
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.planning.PlanOutcome
import kotlinx.serialization.Serializable

@Serializable
internal enum class LiveDecision { ROWS, GRID, SHORT, NARROW, AREA, DRAFT, NO_FIT, TIGHT, UNKNOWN, ESTIMATE, BOXED }

internal fun gridDecision(result: Verdict): LiveDecision = when (OptionBoardPresenter.tone(result)) {
    VerdictTone.NO_FIT -> LiveDecision.NO_FIT
    VerdictTone.TIGHT -> LiveDecision.TIGHT
    else -> LiveDecision.UNKNOWN
}

/** The reason for a miss and, when size alone proves it, the least length or width in whole millimetres. */
internal fun missDecision(miss: PlanOutcome.Decided): Pair<LiveDecision, Long> {
    val verdict = miss.verdict
    val decision = gridDecision(verdict)
    if (decision != LiveDecision.NO_FIT || verdict !is Verdict.NoFit) return decision to 0L
    val cloth = miss.problem.cloth.vertices
    // The outer rectangle of a photographed cloth does not start at zero.
    val long = cloth.maxOf { it.x.value } - cloth.minOf { it.x.value }
    val wide = cloth.maxOf { it.y.value } - cloth.minOf { it.y.value }
    return when (val short = verdict.diagnostics.firstOrNull()) {
        is Shortfall.PieceTooLarge -> {
            val across = short.needs.height.value - short.largestClear.height.value
            val along = short.needs.width.value - short.largestClear.width.value
            if (across > 0) {
                LiveDecision.NARROW to wholeMm(wide + across)
            } else {
                LiveDecision.SHORT to wholeMm(long + along)
            }
        }
        is Shortfall.Area -> LiveDecision.AREA to wholeMm(long + short.shortLength.value)
        else -> decision to 0L
    }
}

private fun wholeMm(um: Long) = (um + 999) / 1000

@Composable
internal fun LiveOption.statusText(): String = stringResource(
    when (decision) {
        LiveDecision.ROWS, LiveDecision.GRID -> R.string.live_fits
        LiveDecision.SHORT, LiveDecision.NARROW, LiveDecision.AREA, LiveDecision.NO_FIT -> R.string.live_no_fit
        LiveDecision.TIGHT -> R.string.live_tight
        LiveDecision.DRAFT -> R.string.live_check_size
        LiveDecision.UNKNOWN, LiveDecision.ESTIMATE, LiveDecision.BOXED -> R.string.live_undecided
    },
)

@Composable
internal fun LiveOption.adviceText(): String = when (decision) {
    LiveDecision.GRID, LiveDecision.ROWS -> {
        val path = stringResource(if (decision == LiveDecision.GRID) R.string.live_grid else R.string.live_columns)
        if (remainingMm < 0) path else stringResource(R.string.live_remaining, path, remainingMm)
    }
    LiveDecision.SHORT -> stringResource(R.string.live_short, minimumMm)
    LiveDecision.NARROW -> stringResource(R.string.live_narrow, minimumMm)
    LiveDecision.AREA -> stringResource(R.string.live_area, minimumMm)
    LiveDecision.DRAFT -> stringResource(R.string.live_draft_refused)
    LiveDecision.NO_FIT -> stringResource(R.string.live_none)
    LiveDecision.TIGHT -> stringResource(R.string.live_try_smaller)
    LiveDecision.UNKNOWN -> stringResource(R.string.live_retry)
    LiveDecision.ESTIMATE -> stringResource(R.string.live_estimate_miss)
    LiveDecision.BOXED -> stringResource(R.string.live_boxed_miss)
}
