package com.onelastcut.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** One answer to "what would fit?". Lengths are whole millimetres; sleeves are inches as the order form shows them. */
internal sealed interface LiveHint {
    /** `longerFails` only when half an inch more is proven not to fit. */
    data class Sleeve(val inches: String, val longerFails: Boolean) : LiveHint
    data class NoSleeve(val shortest: String) : LiveHint
    data object SleeveUndecided : LiveHint
    data class Length(val mm: Long, val shorterFails: Boolean) : LiveHint
    data class NoLength(val longestMm: Long) : LiveHint
    data object LengthUndecided : LiveHint
    data class Clash(val pieces: List<String>) : LiveHint
}

/** The work belongs to this row: leaving the screen, stopping it or changing the order ends the search. */
@Composable
internal fun LiveHints(input: TapeInput, option: LiveOption, board: List<LiveOption>) {
    if (option.fit != null || option.decision == LiveDecision.DRAFT) return
    val scope = rememberCoroutineScope()
    var work by remember(input, option) { mutableStateOf<Job?>(null) }
    var hints by remember(input, option) { mutableStateOf<List<LiveHint>?>(null) }
    androidx.compose.runtime.DisposableEffect(input, option) { onDispose { work?.cancel() } }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        hints?.forEach { Text(it.text(), style = MaterialTheme.typography.bodyMedium) }
        if (work != null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            SecondaryAction({
                work?.cancel()
                work = null
            }) { Text(stringResource(R.string.live_hint_stop)) }
        } else if (hints == null) {
            SecondaryAction({
                hints = emptyList()
                work = scope.launch {
                    LivePlanning.hints(input, option.shorter, board = board).collect { hints = hints.orEmpty() + it }
                    work = null
                }
            }) { Text(stringResource(R.string.live_hint_ask)) }
        }
    }
}

@Composable
private fun LiveHint.text(): String = when (this) {
    is LiveHint.Sleeve ->
        stringResource(if (longerFails) R.string.live_hint_sleeve_most else R.string.live_hint_sleeve, inches)
    is LiveHint.NoSleeve -> stringResource(R.string.live_hint_no_sleeve, shortest)
    LiveHint.SleeveUndecided -> stringResource(R.string.live_hint_sleeve_open)
    is LiveHint.Length ->
        stringResource(if (shorterFails) R.string.live_hint_length_least else R.string.live_hint_length, mm)
    is LiveHint.NoLength -> stringResource(R.string.live_hint_no_length, longestMm)
    LiveHint.LengthUndecided -> stringResource(R.string.live_hint_length_open)
    is LiveHint.Clash -> {
        val names = pieces.map { pieceName(it) }
        if (names.size == 1) {
            stringResource(R.string.live_hint_alone, names.single())
        } else {
            stringResource(R.string.live_hint_clash, names.joinToString(", "))
        }
    }
}

@Composable
internal fun pieceName(id: String) = pieceText(id)?.let { stringResource(it) } ?: id

internal fun pieceText(id: String): Int? = when (id) {
    "front" -> R.string.live_hint_front
    "back" -> R.string.live_hint_back
    "sleeve" -> R.string.live_hint_left_sleeve
    "sleeve_r" -> R.string.live_hint_right_sleeve
    else -> null
}
