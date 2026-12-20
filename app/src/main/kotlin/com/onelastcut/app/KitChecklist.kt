package com.onelastcut.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp

internal val KIT_NEEDS = listOf(
    R.string.kit_need_sheets,
    R.string.kit_need_rule,
    R.string.kit_need_tape,
    R.string.kit_need_mat,
    R.string.kit_need_fixing,
)

/** Static list: nothing here is checked by the app, so nothing is shown as ticked. */
@Composable
internal fun KitChecklist() {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.kit_need_title), style = MaterialTheme.typography.titleMedium)
        KIT_NEEDS.forEach { Text("• " + stringResource(it)) }
        KitLayoutDiagram()
        Text(stringResource(R.string.kit_layout))
    }
}

@Composable
private fun KitLayoutDiagram() {
    // The placement sentence below the diagram conveys the same information to screen readers.
    Surface(
        modifier = Modifier.fillMaxWidth().clearAndSetSemantics { },
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.kit_layout_far))
            MarkerRow(firstMarker = 3)
            Surface(color = MaterialTheme.colorScheme.inverseSurface, shape = MaterialTheme.shapes.small) {
                Text(stringResource(R.string.kit_layout_mat), Modifier.padding(8.dp))
            }
            MarkerRow(firstMarker = 0)
            Text(stringResource(R.string.kit_layout_near))
        }
    }
}

@Composable
private fun MarkerRow(firstMarker: Int) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
        repeat(3) { Text("T${firstMarker + it}", style = MaterialTheme.typography.labelLarge) }
    }
}
