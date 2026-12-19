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
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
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
                BackHandler(enabled = state.route != WalkRoute.HOME, onBack = viewModel::back)
                when (state.route) {
                    WalkRoute.HOME -> HomeScreen(state, viewModel::openOrder, viewModel::newOrder, viewModel::openKit)
                    WalkRoute.KIT -> {
                        val save by kitViewModel.save.collectAsState()
                        MarkerKitScreen(save, ::chooseMarkerKitDestination, viewModel::back)
                    }
                    WalkRoute.ORDER -> OrderScreen(state, viewModel)
                    WalkRoute.TIMELINE -> TimelineScreen(state, viewModel::openLog, viewModel::back)
                    WalkRoute.LOG -> state.orderId?.let { id ->
                        key(id) {
                            val states = remember(id) { viewModel.runLog.states(id) }
                            val writeFailed by viewModel.skeletonLogWriteFailed.collectAsState()
                            RunLogScreen(states, viewModel.usesDiskForSkeletonLog, writeFailed, viewModel::back)
                        }
                    }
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
private fun WalkPage(title: String, scroll: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Scaffold { insets ->
        val body = Modifier.fillMaxSize().padding(insets)
        Column(
            (if (scroll) body.verticalScroll(rememberScrollState()) else body).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.walk_on_fakes), style = MaterialTheme.typography.labelLarge)
            Text(title, style = MaterialTheme.typography.headlineMedium)
            content()
        }
    }
}

private val walkButton = Modifier.fillMaxWidth().heightIn(min = 56.dp)

@Composable
private fun HomeScreen(state: WalkState, onOpen: () -> Unit, onNew: () -> Unit, onKit: () -> Unit) {
    WalkPage(stringResource(R.string.walk_home)) {
        if (state.summary == null) Text(stringResource(R.string.walk_no_order)) else Text(orderLabel(state))
        val action = when {
            state.closed -> R.string.walk_timeline
            state.summary != null || state.next != null -> R.string.walk_resume
            else -> R.string.walk_start
        }
        Button(onOpen, walkButton) { Text(stringResource(action)) }
        if (state.closed) OutlinedButton(onNew, walkButton) { Text(stringResource(R.string.walk_restart)) }
        OutlinedButton(onKit, walkButton) { Text(stringResource(R.string.kit_title)) }
    }
}

@Composable
private fun orderLabel(state: WalkState): String = state.summary?.let {
    stringResource(R.string.walk_order_label, it.orderNo, it.state.name)
} ?: stringResource(R.string.walk_no_order)

@Composable
private fun TimelineScreen(state: WalkState, onLog: () -> Unit, onBack: () -> Unit) {
    WalkPage(stringResource(R.string.walk_timeline)) {
        Text(orderLabel(state))
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.events, key = { it.seq }) {
                Text(stringResource(R.string.walk_event, it.seq, it.type.name))
                Text(it.time.toString(), style = MaterialTheme.typography.bodySmall)
            }
        }
        OutlinedButton(onLog, walkButton) { Text(stringResource(R.string.log_title)) }
        OutlinedButton(onBack, walkButton) {
            Text(stringResource(if (state.closed) R.string.kit_back else R.string.log_back))
        }
    }
}

@Composable
private fun OrderScreen(state: WalkState, viewModel: WalkViewModel) {
    val step = state.next
    WalkPage(stringResource(step?.label() ?: R.string.walk_working), scroll = true) {
        Text(orderLabel(state))
        when (step) {
            WalkStep.CONSENT -> {
                Text(stringResource(R.string.walk_notice))
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .toggleable(state.consentChecked, role = Role.Checkbox, onValueChange = viewModel::setConsent),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Checkbox(state.consentChecked, onCheckedChange = null)
                    Text(stringResource(R.string.walk_consent_check))
                }
            }
            WalkStep.APPROVE -> Text(stringResource(R.string.walk_waiting_for_ok))
            WalkStep.CUSTOMER_RESPONSE -> Text(stringResource(R.string.walk_approval_explanation))
            WalkStep.NO_APPROVABLE_OPTION -> Text(stringResource(R.string.walk_no_option))
            WalkStep.CUT -> Text(stringResource(R.string.walk_cut_explanation))
            else -> Unit
        }
        if (step != null && step != WalkStep.NO_APPROVABLE_OPTION) {
            Button(
                onClick = { viewModel.respond(step) },
                modifier = walkButton,
                enabled = state.allows(step, WalkReply.CONTINUE),
            ) { Text(stringResource(step.action())) }
        }
        if (step == WalkStep.CUSTOMER_RESPONSE) {
            OutlinedButton(
                { viewModel.respond(step, WalkReply.REFUSE) }, walkButton,
                enabled = state.allows(step, WalkReply.REFUSE),
            ) { Text(stringResource(R.string.walk_refuse)) }
        }
        if (state.orderId !=
            null
        ) {
            OutlinedButton(viewModel::openTimeline, walkButton) { Text(stringResource(R.string.walk_timeline)) }
        }
        if (state.canStop) OutlinedButton(viewModel::stop, walkButton) { Text(stringResource(R.string.walk_stop)) }
        OutlinedButton(viewModel::back, walkButton) { Text(stringResource(R.string.kit_back)) }
    }
}

private fun WalkStep.label() = when (this) {
    WalkStep.CONSENT -> R.string.step_consent
    WalkStep.CAPTURE -> R.string.step_capture
    WalkStep.READ -> R.string.step_read
    WalkStep.ENTER_ORDER -> R.string.step_enter_order
    WalkStep.DECIDE -> R.string.step_decide
    WalkStep.APPROVE, WalkStep.NO_APPROVABLE_OPTION -> R.string.step_option
    WalkStep.CUSTOMER_RESPONSE -> R.string.step_customer_response
    WalkStep.CUT -> R.string.step_cut
    WalkStep.FINISH -> R.string.step_finish
}

private fun WalkStep.action() = when (this) {
    WalkStep.CONSENT -> R.string.walk_agree
    WalkStep.APPROVE -> R.string.step_approve
    WalkStep.CUSTOMER_RESPONSE -> R.string.walk_approve
    else -> label()
}
