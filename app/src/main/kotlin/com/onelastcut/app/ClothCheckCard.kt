package com.onelastcut.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.onelastcut.app.design.OlcCard
import com.onelastcut.app.design.OlcColors
import com.onelastcut.core.model.Um
import com.onelastcut.vision.reading.DifferenceKind

/** What the model said about the colour reading, and the ways to answer when it disagrees. */
@Composable
internal fun ClothCheckCard(
    check: ClothCheck,
    input: TapeInput,
    enabled: Boolean,
    onRetake: () -> Unit,
    onDropPhoto: () -> Unit,
    onAnswer: (Int, Boolean) -> Unit,
) {
    OlcCard {
        Text(stringResource(R.string.check_title), style = MaterialTheme.typography.titleMedium)
        when (check.outcome) {
            CheckOutcome.COULD_NOT_CHECK -> {
                Small(stringResource(checkNotNull(check.fault).message()))
                Small(stringResource(R.string.check_none))
                if (check.fault == CheckFault.REFUSED_FILES || check.fault == CheckFault.SELF_TEST) {
                    check.cause?.let { Small(it) }
                }
            }
            CheckOutcome.AGREES -> {
                Small(stringResource(R.string.check_agrees, checkNotNull(check.tolerance).value / 1e3))
                Small(stringResource(R.string.check_changes_nothing))
            }
            CheckOutcome.DISAGREES -> {
                Text(stringResource(R.string.check_disagrees), color = OlcColors.Warning)
                check.later?.let {
                    Small(stringResource(it.message()))
                    Small(stringResource(R.string.check_kept))
                }
                for ((i, place) in check.places.withIndex()) {
                    Place(i + 1, place, place.answeredFor(input), enabled && input.measured) { onAnswer(i, it) }
                }
                SecondaryAction(onRetake, enabled) { Text(stringResource(R.string.check_retake)) }
                SecondaryAction(onDropPhoto, enabled) { Text(stringResource(R.string.scan_drop_photo)) }
            }
        }
        check.backend?.let { Small(stringResource(R.string.check_time, check.millis / 1e3, it.name)) }
    }
}

@Composable
private fun Place(number: Int, place: CheckedPlace, right: Boolean, enabled: Boolean, onAnswer: (Boolean) -> Unit) {
    fun mm(size: Um) = size.value / 1e3
    Column(Modifier.fillMaxWidth()) {
        Text(
            stringResource(
                place.kind.label(), number, mm(place.length), mm(place.width), mm(place.depth),
            ),
        )
        Small(stringResource(R.string.check_at, mm(place.left), mm(place.top)))
        if (place.left.value < 0 || place.top.value < 0) Small(stringResource(R.string.check_outside))
        ConfirmLine(stringResource(R.string.check_looked, number), right) { if (enabled) onAnswer(it) }
    }
}

private fun DifferenceKind.label() = when (this) {
    DifferenceKind.MODEL_BEYOND -> R.string.check_beyond
    DifferenceKind.MODEL_SHORT -> R.string.check_short
    DifferenceKind.MODEL_OPENING -> R.string.check_opening
    DifferenceKind.MODEL_PIECE -> R.string.check_piece
}

private fun CheckFault.message() = when (this) {
    CheckFault.NOT_IN_BUILD -> R.string.check_not_in_build
    CheckFault.NOT_INSTALLED -> R.string.check_not_installed
    CheckFault.REFUSED_FILES -> R.string.check_refused_files
    CheckFault.SELF_TEST -> R.string.check_self_test
    CheckFault.LOW_MEMORY -> R.string.check_low_memory
    CheckFault.RUN_FAILED -> R.string.check_run_failed
    CheckFault.NO_CLEAR_OUTLINE -> R.string.check_no_outline
    CheckFault.TIMED_OUT -> R.string.check_timed_out
    CheckFault.INTERRUPTED -> R.string.check_interrupted
    CheckFault.TOO_HOT -> R.string.check_too_hot
}

@Composable
private fun Small(text: String) {
    Text(text, color = OlcColors.MutedInk, style = MaterialTheme.typography.bodySmall)
}
