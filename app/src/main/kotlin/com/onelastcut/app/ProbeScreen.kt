package com.onelastcut.app

import android.app.Application
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal sealed interface ProbeState {
    data object Idle : ProbeState
    data object Running : ProbeState
    data class Ready(val probe: PhoneProbe) : ProbeState
}

internal class ProbeViewModel(application: Application) : AndroidViewModel(application) {
    private val current = MutableStateFlow<ProbeState>(ProbeState.Idle)
    val state = current.asStateFlow()

    init {
        run()
    }

    fun run() {
        if (current.value == ProbeState.Running) return
        current.value = ProbeState.Running
        viewModelScope.launch { current.value = ProbeState.Ready(PhoneProber(getApplication()).probe()) }
    }
}

@Composable
internal fun ProbeScreen(
    state: ProbeState,
    onRun: () -> Unit,
    onExport: (String) -> Unit,
    onBack: () -> Unit,
    model: ModelTester? = null,
) {
    Scaffold { insets ->
        Column(
            Modifier.fillMaxSize().padding(insets).verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.story_probe_title), style = MaterialTheme.typography.headlineMedium)
            when (state) {
                ProbeState.Idle, ProbeState.Running -> Text(stringResource(R.string.probe_running))
                is ProbeState.Ready -> ProbeBody(state.probe, onExport, model)
            }
            SecondaryAction(onRun) { Text(stringResource(R.string.probe_again)) }
            SecondaryAction(onBack) { Text(stringResource(R.string.story_back)) }
        }
    }
}

@Composable
private fun ColumnScope.ProbeBody(probe: PhoneProbe, onExport: (String) -> Unit, model: ModelTester?) {
    if (probe.internetPermission) {
        StatusLabel(stringResource(R.string.probe_internet_requested), isError = true)
    } else {
        StatusLabel(stringResource(R.string.probe_no_internet))
    }
    Fact(R.string.probe_device, "${probe.manufacturer} ${probe.model}")
    Fact(R.string.probe_soc, probe.soc)
    Fact(R.string.probe_android, probe.android)
    Fact(R.string.probe_ram, PhoneProbeText.ram(probe.totalRamBytes))
    Fact(R.string.probe_page_size, PhoneProbeText.pageSize(probe.pageSizeBytes))
    HorizontalDivider()
    Text(stringResource(R.string.probe_cameras), style = MaterialTheme.typography.titleMedium)
    val cameras = probe.cameras
    if (cameras == null) {
        Text(stringResource(R.string.probe_cameras_unavailable))
    } else if (cameras.isEmpty()) {
        Text(stringResource(R.string.probe_cameras_none))
    } else {
        cameras.forEach {
            Text(
                stringResource(
                    R.string.probe_camera_row, it.id, it.facing, it.largestStill ?: PhoneProbeText.UNKNOWN,
                    it.hardwareLevel, it.focusModes.joinToString(", ").ifEmpty { PhoneProbeText.UNKNOWN },
                ),
            )
        }
    }
    HorizontalDivider()
    Text(stringResource(R.string.probe_backends), style = MaterialTheme.typography.titleMedium)
    if (model == null) {
        Text(probe.backends.joinToString(", "))
        Text(stringResource(R.string.probe_selftest_not_run))
    } else {
        ModelTestSection(model)
    }
    HorizontalDivider()
    Text(stringResource(R.string.probe_voices), style = MaterialTheme.typography.titleMedium)
    when (val voices = probe.voices) {
        is VoiceProbe.Listed -> {
            Text(stringResource(R.string.probe_voice_engine, voices.engine ?: PhoneProbeText.UNKNOWN))
            if (voices.voices.isEmpty()) {
                Text(stringResource(R.string.probe_voices_none))
            } else {
                var expanded by remember(voices) { mutableStateOf(false) }
                SecondaryAction({ expanded = !expanded }) {
                    val label = if (expanded) R.string.hide_details else R.string.live_voices
                    Text(stringResource(label, voices.voices.size))
                }
                if (expanded) voices.voices.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
        VoiceProbe.EngineUnavailable -> Text(stringResource(R.string.probe_voices_no_engine))
        VoiceProbe.VoiceListUnavailable -> Text(stringResource(R.string.probe_voice_list_unavailable))
        VoiceProbe.TimedOut -> Text(stringResource(R.string.probe_voices_timeout))
    }
    PrimaryAction({
        onExport(PhoneProbeText.export(probe, model?.state?.value))
    }) { Text(stringResource(R.string.probe_export)) }
}

@Composable
private fun Fact(label: Int, value: String) {
    Text(stringResource(R.string.probe_fact, stringResource(label), value))
}

internal fun probeShareIntent(text: String): Intent = Intent.createChooser(
    Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text),
    null,
)
