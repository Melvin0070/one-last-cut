package com.onelastcut.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    private val viewModel: WalkViewModel by viewModels()
    private val kitViewModel: MarkerKitViewModel by viewModels()
    private val createMarkerKit = registerForActivityResult(LocalPdfDocument()) { kitViewModel.export(it) }

    private fun chooseMarkerKitDestination() {
        try {
            createMarkerKit.launch(MARKER_KIT_FILENAME)
        } catch (_: ActivityNotFoundException) {
            kitViewModel.pickerUnavailable()
        } catch (_: SecurityException) {
            kitViewModel.pickerUnavailable()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                val state by viewModel.state.collectAsState()
                val orderId = state.orderId
                var openLogFor by rememberSaveable { mutableStateOf<String?>(null) }
                var kitOpen by rememberSaveable { mutableStateOf(false) }
                BackHandler(enabled = kitOpen) { kitOpen = false }
                if (kitOpen) {
                    val save by kitViewModel.save.collectAsState()
                    MarkerKitScreen(save, ::chooseMarkerKitDestination) { kitOpen = false }
                } else if (orderId != null && openLogFor == orderId.value) {
                    key(orderId) {
                        val states = remember(orderId) { viewModel.runLog.states(orderId) }
                        val writeFailed by viewModel.skeletonLogWriteFailed.collectAsState()
                        RunLogScreen(states, viewModel.usesDiskForSkeletonLog, writeFailed) { openLogFor = null }
                    }
                } else {
                    WalkScreen(
                        state,
                        onNext = viewModel::next,
                        onStop = viewModel::stop,
                        onRestart = {
                            openLogFor = null
                            viewModel.restart()
                        },
                        onShowLog = { openLogFor = orderId?.value },
                        onShowKit = { kitOpen = true },
                    )
                }
            }
        }
    }
}

private class LocalPdfDocument : ActivityResultContracts.CreateDocument("application/pdf") {
    override fun createIntent(context: Context, input: String): Intent =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

@Composable
private fun WalkScreen(
    state: WalkState,
    onNext: () -> Unit,
    onStop: () -> Unit,
    onRestart: () -> Unit,
    onShowLog: () -> Unit,
    onShowKit: () -> Unit,
) {
    Scaffold { insets ->
        Column(
            Modifier.fillMaxSize().padding(insets).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.walk_on_fakes), style = MaterialTheme.typography.labelLarge)
            Text(
                state.order?.name ?: stringResource(R.string.walk_no_order),
                style = MaterialTheme.typography.headlineLarge,
            )
            LazyColumn(Modifier.weight(1f)) {
                items(state.events) { Text(stringResource(R.string.walk_event, it.seq, it.type.name)) }
            }
            val button = Modifier.fillMaxWidth().heightIn(min = 56.dp)
            if (state.orderId == null) OutlinedButton(onShowKit, button) { Text(stringResource(R.string.kit_title)) }
            if (state.orderId != null) OutlinedButton(onShowLog, button) { Text(stringResource(R.string.log_title)) }
            state.next?.let { step ->
                Button(onNext, button) { Text(stringResource(R.string.walk_next, stringResource(step.label()))) }
            }
            if (state.canStop) OutlinedButton(onStop, button) { Text(stringResource(R.string.walk_stop)) }
            if (state.closed) Button(onRestart, button) { Text(stringResource(R.string.walk_restart)) }
        }
    }
}

private fun WalkStep.label() = when (this) {
    WalkStep.CONSENT -> R.string.step_consent
    WalkStep.CAPTURE -> R.string.step_capture
    WalkStep.READ -> R.string.step_read
    WalkStep.ENTER_ORDER -> R.string.step_enter_order
    WalkStep.DECIDE -> R.string.step_decide
    WalkStep.APPROVE -> R.string.step_approve
    WalkStep.CUT -> R.string.step_cut
    WalkStep.FINISH -> R.string.step_finish
}
