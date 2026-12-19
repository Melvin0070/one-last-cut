package com.onelastcut.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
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
        Text(stringResource(R.string.kit_layout))
    }
}
