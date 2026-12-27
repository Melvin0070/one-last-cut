package com.onelastcut.app

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.onelastcut.app.design.OlcColors

/** Below the order list: what the last load could not read or had to change, and deletion of everything. */
@Composable
internal fun StudioRecords(model: LiveOrders) {
    val logFailed by model.logFailures.collectAsState()
    Column {
        if (logFailed) Text(stringResource(R.string.studio_log_failed))
        if (model.approvalsToRepeat > 0) {
            Text(stringResource(R.string.studio_imported, model.approvalsToRepeat))
        }
        for (item in model.unreadable) {
            key(item.id) {
                val text = if (item.saved) R.string.studio_unreadable_file else R.string.studio_unreadable
                Text(stringResource(text, item.reference))
                ConfirmedDelete(
                    stringResource(R.string.live_delete), stringResource(R.string.live_remove, item.reference),
                    !model.busy,
                ) { model.delete(item) }
            }
        }
        if (model.orders.isNotEmpty() || model.unreadable.isNotEmpty()) {
            val count = model.orders.size + model.unreadable.size
            ConfirmedDelete(
                stringResource(R.string.orders_delete_all), stringResource(R.string.orders_confirm_all, count),
                !model.busy, model::deleteAll,
            )
        }
    }
}

@Composable
private fun ConfirmedDelete(label: String, question: String, enabled: Boolean, delete: () -> Unit) {
    var asking by remember { mutableStateOf(false) }
    TextButton({ asking = true }, enabled = enabled) { Text(label, color = OlcColors.Negative) }
    if (!asking) return
    AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text(question) },
        text = { Text(stringResource(R.string.live_notice)) },
        confirmButton = {
            TextButton({
                asking = false
                delete()
            }) { Text(stringResource(R.string.live_delete)) }
        },
        dismissButton = { TextButton({ asking = false }) { Text(stringResource(R.string.live_cancel)) } },
    )
}
