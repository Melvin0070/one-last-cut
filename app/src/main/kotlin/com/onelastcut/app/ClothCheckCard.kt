package com.onelastcut.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.onelastcut.app.design.OlcCard
import com.onelastcut.app.design.OlcColors
import com.onelastcut.vision.reading.ClothSide
import com.onelastcut.vision.reading.DifferenceKind

/** What the model said about the colour reading, and the ways to answer when it disagrees. */
@Composable
internal fun ClothCheckCard(
    check: ClothCheck,
    asks: Boolean,
    enabled: Boolean,
    onRetake: () -> Unit,
    onAnswer: (CheckAnswer) -> Unit,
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
                for ((i, place) in check.places.withIndex()) {
                    val side = stringResource(place.side.label())
                    Text(stringResource(place.kind.label(), i + 1, side, place.farthest.value / 1e3))
                }
                if (asks) {
                    Answers(check, enabled, onRetake, onAnswer)
                } else {
                    Small(stringResource(R.string.check_answered))
                }
            }
        }
        check.backend?.let { Small(stringResource(R.string.check_time, check.millis / 1e3, it.name)) }
    }
}

@Composable
private fun Answers(check: ClothCheck, enabled: Boolean, onRetake: () -> Unit, onAnswer: (CheckAnswer) -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SecondaryAction(onRetake, enabled) { Text(stringResource(R.string.check_retake)) }
        if (check.tapeAnswers) TapeAnswer(check, enabled, onAnswer)
        // A tape that contradicts the photo cannot be waved away by looking.
        if (check.answer == null) {
            SecondaryAction({ onAnswer(CheckAnswer(looked = true)) }, enabled) {
                Text(stringResource(R.string.check_looked))
            }
        }
    }
}

@Composable
private fun TapeAnswer(check: ClothCheck, enabled: Boolean, onAnswer: (CheckAnswer) -> Unit) {
    var length by rememberSaveable { mutableStateOf(check.answer?.length?.toString().orEmpty()) }
    var width by rememberSaveable { mutableStateOf(check.answer?.width?.toString().orEmpty()) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.check_measure))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (check.asksLength) {
                Dimension(stringResource(R.string.live_grain), length, Modifier.weight(1f)) { length = it }
            }
            if (check.asksWidth) {
                Dimension(stringResource(R.string.live_width), width, Modifier.weight(1f)) { width = it }
            }
        }
        val answer = CheckAnswer(
            looked = false, length.toIntOrNull().takeIf { check.asksLength },
            width.toIntOrNull().takeIf { check.asksWidth },
        )
        val whole = check.asksLength == (answer.length != null) && check.asksWidth == (answer.width != null)
        SecondaryAction({ onAnswer(answer) }, enabled && whole) { Text(stringResource(R.string.check_use_tape)) }
    }
}

private fun DifferenceKind.label() = when (this) {
    DifferenceKind.MODEL_BEYOND -> R.string.check_beyond
    DifferenceKind.MODEL_SHORT -> R.string.check_short
    DifferenceKind.MODEL_OPENING -> R.string.check_opening
}

private fun ClothSide.label() = when (this) {
    ClothSide.LEFT -> R.string.check_left
    ClothSide.RIGHT -> R.string.check_right
    ClothSide.TOP -> R.string.check_top
    ClothSide.BOTTOM -> R.string.check_bottom
}

private fun CheckFault.message() = when (this) {
    CheckFault.NOT_IN_BUILD -> R.string.check_not_in_build
    CheckFault.NOT_INSTALLED -> R.string.check_not_installed
    CheckFault.REFUSED_FILES -> R.string.check_refused_files
    CheckFault.SELF_TEST -> R.string.check_self_test
    CheckFault.LOW_MEMORY -> R.string.check_low_memory
    CheckFault.RUN_FAILED -> R.string.check_run_failed
    CheckFault.NO_CLEAR_OUTLINE -> R.string.check_no_outline
}

@Composable
private fun Small(text: String) {
    Text(text, color = OlcColors.MutedInk, style = MaterialTheme.typography.bodySmall)
}
