package com.onelastcut.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.onelastcut.core.model.Backend
import kotlinx.coroutines.flow.Flow

@Composable
internal fun RunLogScreen(states: Flow<RunLogReadState>, usesDisk: Boolean, writeFailed: Boolean, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val state by states.collectAsState(initial = RunLogReadState.Loading)
    Scaffold { insets ->
        Column(
            Modifier.fillMaxSize().padding(insets).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(onBack) { Text(stringResource(R.string.log_back_to_timeline)) }
            Text(stringResource(R.string.log_title), style = MaterialTheme.typography.headlineLarge)
            Text(stringResource(R.string.log_skeleton_sources))
            Text(stringResource(if (usesDisk) R.string.log_debug_disk else R.string.log_temporary))
            if (writeFailed) Text(stringResource(R.string.log_write_failed))
            when (val recorded = state) {
                RunLogReadState.Loading -> Text(stringResource(R.string.log_loading))
                RunLogReadState.Unavailable -> Text(stringResource(R.string.log_read_unavailable))
                is RunLogReadState.Available -> if (recorded.rows.isEmpty()) {
                    Text(stringResource(R.string.log_empty))
                } else {
                    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(recorded.rows) { row ->
                            Column {
                                Text(stringResource(row.kind), style = MaterialTheme.typography.titleMedium)
                                Text(row.time.toString())
                                if (row.status != null) {
                                    Text(stringResource(row.status, *row.details.toTypedArray()))
                                } else if (row.details.isNotEmpty()) {
                                    Text(row.details.joinToString(" · "))
                                }
                                row.inferenceBadge?.let { InferenceBadgeLabel(it) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InferenceBadgeLabel(badge: InferenceBadge) {
    val backend = stringResource(
        when (badge.backend) {
            Backend.NPU_QNN -> R.string.log_inference_npu
            Backend.GPU -> R.string.log_inference_gpu
            Backend.CPU -> R.string.log_inference_cpu
        },
    )
    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.secondaryContainer) {
        Text(
            badge.initMs?.let { stringResource(R.string.log_inference_badge_cold, backend, badge.runMs, it) }
                ?: stringResource(R.string.log_inference_badge, backend, badge.runMs),
            Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}
