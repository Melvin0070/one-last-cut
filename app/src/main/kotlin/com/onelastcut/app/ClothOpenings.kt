package com.onelastcut.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.onelastcut.app.design.OlcCard
import com.onelastcut.app.design.OlcColors

/** One question per opening the reading closed or skipped, numbered as on the photo. Nothing is chosen in advance. */
@Composable
internal fun ClothOpenings(gaps: List<ScanGap>, enabled: Boolean, answer: (Int, GapAnswer) -> Unit) {
    if (gaps.isEmpty()) return
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.opening_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.opening_help), style = MaterialTheme.typography.bodyMedium)
        for ((index, gap) in gaps.withIndex()) {
            OlcCard {
                val kind = if (gap.slit) R.string.opening_slit else R.string.opening_hole
                Text(
                    stringResource(kind, index + 1, gap.area.wideMm(), gap.area.highMm()),
                    style = MaterialTheme.typography.titleSmall,
                )
                Column(Modifier.selectableGroup()) {
                    Answer(R.string.opening_sound, gap.answer == GapAnswer.NOT_A_HOLE, enabled) {
                        answer(index, GapAnswer.NOT_A_HOLE)
                    }
                    Answer(R.string.opening_damage, gap.answer == GapAnswer.DAMAGE, enabled) {
                        answer(index, GapAnswer.DAMAGE)
                    }
                }
            }
        }
    }
}

@Composable
private fun Answer(label: Int, chosen: Boolean, enabled: Boolean, choose: () -> Unit) {
    androidx.compose.foundation.layout.Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .selectable(chosen, enabled, role = Role.RadioButton, onClick = choose),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(chosen, null, enabled = enabled)
        Text(stringResource(label))
    }
}

/** What still stands between this cloth and its measurements being used. */
@Composable
internal fun ClothBlockNote(block: ClothBlock, onPhotoSizes: () -> Unit, onDropPhoto: () -> Unit, enabled: Boolean) {
    val text = when (block) {
        ClothBlock.BOX_NOT_CONFIRMED -> R.string.opening_box_unconfirmed
        ClothBlock.SIZE_DIFFERS -> R.string.scan_size_differs
        ClothBlock.UNANSWERED -> R.string.opening_unanswered
        ClothBlock.DAMAGE_NOT_PLACED -> R.string.opening_not_placed
        ClothBlock.SCAN_OUTDATED -> R.string.scan_outdated
        ClothBlock.MODEL_DISAGREES -> R.string.check_unanswered
        ClothBlock.TAPE_DIFFERS -> R.string.check_tape_differs
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(text), color = OlcColors.Warning)
        if (block == ClothBlock.SIZE_DIFFERS) {
            SecondaryAction(onPhotoSizes, enabled) { Text(stringResource(R.string.scan_photo_sizes)) }
        }
        if (block in setOf(ClothBlock.SIZE_DIFFERS, ClothBlock.SCAN_OUTDATED, ClothBlock.TAPE_DIFFERS)) {
            SecondaryAction(onDropPhoto, enabled) { Text(stringResource(R.string.scan_drop_photo)) }
        }
    }
}

private fun PhotoArea.wideMm() = (right.value - left.value + 500) / 1000

private fun PhotoArea.highMm() = (bottom.value - top.value + 500) / 1000
