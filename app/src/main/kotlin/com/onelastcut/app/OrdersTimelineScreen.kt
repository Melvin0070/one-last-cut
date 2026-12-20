package com.onelastcut.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

@Composable
internal fun OrdersTimelineScreen(timeline: OrdersTimeline, onBack: () -> Unit) {
    val state by timeline.state.collectAsState()
    val selected = state.orders.firstOrNull { it.id == state.selected }
    val back = { if (selected != null) timeline.select(null) else onBack() }
    BackHandler(onBack = back)
    Scaffold { insets ->
        Column(
            Modifier.fillMaxSize().padding(insets).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.orders_title), style = MaterialTheme.typography.headlineMedium)
            if (state.failed) StatusLabel(stringResource(R.string.orders_delete_failed), isError = true)
            if (selected == null) {
                if (state.orders.isEmpty()) {
                    Text(stringResource(R.string.orders_empty))
                } else {
                    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(state.orders, key = { it.id.value }) { order ->
                            SecondaryAction({ timeline.select(order.id) }) {
                                Text(
                                    stringResource(
                                        R.string.orders_row, order.orderNo, order.label ?: "", order.state.name,
                                    ),
                                )
                            }
                        }
                    }
                    SecondaryAction(timeline::askDeleteAll) { Text(stringResource(R.string.orders_delete_all)) }
                }
            } else {
                Text(stringResource(R.string.orders_row, selected.orderNo, selected.label ?: "", selected.state.name))
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(state.events, key = { it.seq }) { event ->
                        Text(stringResource(R.string.orders_event, event.seq, event.type.name, event.time.toString()))
                    }
                }
                SecondaryAction({
                    timeline.askDeleteOne(selected.id)
                }) { Text(stringResource(R.string.orders_delete_one)) }
            }
            SecondaryAction(back) { Text(stringResource(R.string.story_back)) }
        }
    }
    state.confirm?.let { request ->
        AlertDialog(
            onDismissRequest = timeline::cancelDelete,
            title = {
                Text(
                    when (request) {
                        is DeleteRequest.One -> stringResource(R.string.orders_confirm_one, request.order.orderNo)
                        is DeleteRequest.All -> stringResource(R.string.orders_confirm_all, request.count)
                    },
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.orders_confirm_shared_cards))
                    if (state.failed) StatusLabel(stringResource(R.string.orders_delete_failed), isError = true)
                }
            },
            confirmButton = {
                TextButton({ timeline.confirmDelete() }, enabled = !state.deleting) {
                    Text(stringResource(R.string.orders_confirm_delete))
                }
            },
            dismissButton = {
                TextButton(timeline::cancelDelete, enabled = !state.deleting) {
                    Text(stringResource(R.string.orders_cancel))
                }
            },
        )
    }
}
