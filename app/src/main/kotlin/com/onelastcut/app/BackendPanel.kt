package com.onelastcut.app

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.onelastcut.app.design.OlcCard
import com.onelastcut.app.design.OlcPill
import com.onelastcut.app.design.OlcTone
import com.onelastcut.core.model.Backend
import com.onelastcut.core.model.ModelId

/** Under the cross-check: what the last look ran on, and the switch for the next one. */
@Composable
internal fun ClothCheckBackends(
    check: ClothCheck,
    preference: BackendPreference,
    enabled: Boolean,
    onUseCpu: (Boolean) -> Unit,
) {
    if (check.fault == CheckFault.NOT_IN_BUILD || check.fault == CheckFault.NOT_INSTALLED) return
    val cpuOnly by preference.cpuOnly.collectAsState()
    OlcCard {
        Text(stringResource(R.string.backend_title), style = MaterialTheme.typography.titleMedium)
        check.backends?.let { BackendRunView(it) } ?: Small(stringResource(R.string.backend_unknown))
        check.laterBackends?.let {
            Small(stringResource(R.string.backend_later))
            BackendRunView(it)
        }
        UseCpuLine(cpuOnly, enabled, onUseCpu)
    }
}

/** On the phone check: the build's backends, the self-test when it was run, and the same switch. */
@Composable
internal fun ColumnScope.ModelTestSection(model: ModelTester) {
    val state by model.state.collectAsState()
    val cpuOnly by model.preference.cpuOnly.collectAsState()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (backend in Backend.entries) {
            val here = backend in model.inBuild
            val status = if (here) R.string.backend_in_build else R.string.backend_not_in_build
            OlcPill(
                stringResource(R.string.backend_chip, stringResource(backend.label()), stringResource(status)),
                tone = if (here) OlcTone.Info else OlcTone.Neutral,
            )
        }
    }
    if (model.inBuild.isEmpty()) {
        Text(stringResource(R.string.check_not_in_build))
        return
    }
    when (val now = state) {
        ModelTestState.NotRun -> Text(stringResource(R.string.model_test_not_run))
        ModelTestState.Running -> Text(stringResource(R.string.model_test_running))
        is ModelTestState.Done -> {
            Text(stringResource(now.test.fault?.message() ?: R.string.model_test_passed))
            now.test.cause?.let { Small(it) }
            now.test.backends?.let { BackendRunView(it) }
        }
    }
    val idle = state != ModelTestState.Running
    SecondaryAction(model::start, idle) { Text(stringResource(R.string.model_test_run)) }
    UseCpuLine(cpuOnly, idle) { model.preference.useCpu(it) }
}

@Composable
private fun UseCpuLine(cpuOnly: Boolean, enabled: Boolean, onUseCpu: (Boolean) -> Unit) {
    ConfirmLine(stringResource(R.string.backend_use_cpu), cpuOnly) { if (enabled) onUseCpu(it) }
    Small(stringResource(R.string.backend_use_cpu_help))
}

@Composable
internal fun BackendRunView(run: BackendRun) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (run.cpuOnly) OlcPill(stringResource(R.string.backend_forced), tone = OlcTone.Warning)
        for (model in run.models) ModelRunView(model)
    }
}

@Composable
private fun ModelRunView(model: ModelRun) {
    val encoder = model.model == ModelId.MOBILESAM_ENC
    val name = stringResource(if (encoder) R.string.backend_encoder else R.string.backend_decoder)
    val used = model.used
    val chip = stringResource(used?.backend?.label() ?: R.string.backend_none)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OlcPill(
            stringResource(R.string.backend_chip, name, chip),
            tone = if (used == null) OlcTone.Negative else OlcTone.Info,
        )
        if (used != null) {
            val load = model.loadMs
            val run = model.runMs
            if (load != null && run != null) {
                Small(stringResource(R.string.backend_times, load, run, model.runs))
            } else {
                Small(stringResource(R.string.backend_no_times))
            }
            Small(stringResource(R.string.backend_share, used.share.text()))
            used.agreement?.let { Small(stringResource(R.string.backend_agrees, it)) }
        }
        for (step in model.passedOver) {
            val backend = stringResource(step.backend.label())
            Small(stringResource(R.string.backend_step, backend, stringResource(step.why.text())))
            if (step.why == StepWhy.NOT_ENOUGH_SHARE) Small(stringResource(R.string.backend_share, step.share.text()))
            step.detail?.let { Small(it) }
        }
    }
}

@Composable
private fun ShareSeen.text(): String = when (kind) {
    ShareKind.COUNTED -> stringResource(R.string.backend_share_counted, delegated, total)
    ShareKind.ALL -> stringResource(R.string.backend_share_all)
    ShareKind.NOT_ALL -> stringResource(R.string.backend_share_not_all)
    ShareKind.NOT_REPORTED -> stringResource(R.string.backend_share_not_reported)
    ShareKind.NO_ACCELERATOR -> stringResource(R.string.backend_share_cpu)
}

@StringRes
internal fun Backend.label() = when (this) {
    Backend.NPU_QNN -> R.string.log_inference_npu
    Backend.GPU -> R.string.log_inference_gpu
    Backend.CPU -> R.string.log_inference_cpu
}

@StringRes
internal fun StepWhy.text() = when (this) {
    StepWhy.USED -> R.string.backend_used
    StepWhy.NOT_NEEDED -> R.string.backend_not_needed
    StepWhy.NOT_IN_BUILD -> R.string.backend_not_in_build
    StepWhy.FORCED_OFF -> R.string.backend_forced_off
    StepWhy.NOT_ON_PHONE -> R.string.backend_not_on_phone
    StepWhy.LOAD_FAILED -> R.string.backend_load_failed
    StepWhy.RUN_FAILED -> R.string.backend_run_failed
    StepWhy.RELEASE_FAILED -> R.string.backend_release_failed
    StepWhy.NOT_ENOUGH_SHARE -> R.string.backend_not_enough_share
    StepWhy.DIFFERS_FROM_REFERENCE -> R.string.backend_differs_reference
    StepWhy.DIFFERS_FROM_CPU -> R.string.backend_differs_cpu
    StepWhy.NO_CPU_TO_COMPARE -> R.string.backend_no_cpu
    StepWhy.NOT_TRIED -> R.string.backend_not_tried
}
