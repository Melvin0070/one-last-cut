package com.onelastcut.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    private val viewModel: WalkViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                val state by viewModel.state.collectAsState()
                WalkScreen(state, onNext = viewModel::next, onStop = viewModel::stop, onRestart = viewModel::restart)
            }
        }
    }
}

@Composable
private fun WalkScreen(state: WalkState, onNext: () -> Unit, onStop: () -> Unit, onRestart: () -> Unit) {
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
