package com.onelastcut.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.onelastcut.app.design.OlcActionCard
import com.onelastcut.app.design.OlcHeader
import com.onelastcut.app.design.OlcPage
import com.onelastcut.app.design.OlcPrimaryButton
import com.onelastcut.app.design.OlcTone
import com.onelastcut.vision.capture.TableSurveyScreen

@Composable
internal fun FirstRunScreen(
    state: FirstRunState,
    model: FirstRunViewModel,
    onRehearse: () -> Unit,
    onDemoOrder: () -> Unit,
    onResumeDemo: (() -> Unit)?,
) {
    if (state.route == StoryRoute.HOME) {
        OlcPage(bottomBar = { OlcPrimaryButton(stringResource(R.string.setup_new_order), model::openOrder) }) {
            OlcHeader(stringResource(R.string.app_name), body = stringResource(R.string.home_value_line))
            StatusLabel(stringResource(R.string.setup_table_not_surveyed), isError = true)
            Text(stringResource(R.string.setup_orders_blocked))
            OlcActionCard(
                stringResource(R.string.story_action_practice),
                model::openPractice,
                subtitle = stringResource(R.string.home_practice_subtitle),
                tone = OlcTone.Inverse,
            )
            OlcActionCard(stringResource(R.string.story_action_new_order), onDemoOrder)
            if (onResumeDemo != null) {
                OlcActionCard(stringResource(R.string.story_action_resume), onResumeDemo)
            }
            OlcActionCard(stringResource(R.string.story_action_survey), model::openSurvey)
            OlcActionCard(stringResource(R.string.story_action_settings), model::openSettings)
            if (state.saveFailed) Text(stringResource(R.string.setup_save_failed))
        }
        return
    }
    if (state.route == StoryRoute.SURVEY) {
        Scaffold { insets ->
            Column(Modifier.fillMaxSize().padding(insets)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusLabel(stringResource(R.string.setup_table_not_surveyed), isError = true)
                    if (state.anchorUnavailable) Text(stringResource(R.string.setup_anchor_unavailable))
                    if (state.saveFailed) Text(stringResource(R.string.setup_save_failed))
                    SecondaryAction(model::openPractice) { Text(stringResource(R.string.story_action_practice)) }
                    SecondaryAction(model::openLog) { Text(stringResource(R.string.story_action_log)) }
                    SecondaryAction(model::back) { Text(stringResource(R.string.story_back)) }
                }
                TableSurveyScreen(onRequestAnchor = { model.requestAnchor() }, modifier = Modifier.weight(1f))
            }
        }
        return
    }
    SetupPage(state.route.title) {
        when (state.route) {
            StoryRoute.LANGUAGE -> {
                Text(stringResource(R.string.setup_language))
                PrimaryAction(model::chooseEnglish) { Text(stringResource(R.string.story_action_english)) }
            }
            StoryRoute.KIT -> {
                KitChecklist()
                Text(stringResource(R.string.kit_print))
                Text(stringResource(R.string.kit_check_bars))
                Text(stringResource(R.string.kit_field_limits))
                PrimaryAction(model::openKit) { Text(stringResource(R.string.story_action_save_kit)) }
                SecondaryAction(model::openSurvey) { Text(stringResource(R.string.story_action_survey)) }
                Text(stringResource(R.string.kit_no_printer_note))
                SecondaryAction(model::openPractice) { Text(stringResource(R.string.kit_no_printer)) }
            }
            StoryRoute.PRACTICE -> {
                StatusLabel(stringResource(R.string.sample_banner))
                Text(stringResource(R.string.story_practice_body))
                PrimaryAction(model::openSolver) { Text(stringResource(R.string.story_action_solver)) }
                SecondaryAction(onRehearse) { Text(stringResource(R.string.setup_rehearse_all_screens)) }
                SecondaryAction(model::openSampleOptions) { Text(stringResource(R.string.setup_sample_options)) }
            }
            StoryRoute.SETTINGS -> {
                SecondaryAction(model::openKit) { Text(stringResource(R.string.story_action_save_kit)) }
                SecondaryAction(model::openSurvey) { Text(stringResource(R.string.story_action_survey)) }
                SecondaryAction(model::openLog) { Text(stringResource(R.string.story_action_log)) }
                SecondaryAction(model::openOrders) { Text(stringResource(R.string.story_action_orders)) }
                SecondaryAction(model::openProbe) { Text(stringResource(R.string.story_action_probe)) }
            }
            StoryRoute.LOG -> {
                Text(stringResource(R.string.setup_log_scope))
                if (state.anchorUnavailable) {
                    StatusLabel(stringResource(R.string.log_refused), isError = true)
                    Text(stringResource(R.string.setup_anchor_unavailable))
                } else {
                    Text(stringResource(R.string.setup_log_empty))
                }
            }
            else -> Unit
        }
        if (state.saveFailed) Text(stringResource(R.string.setup_save_failed))
        if (state.route != StoryRoute.HOME && (state.route != StoryRoute.LANGUAGE || state.completed)) {
            SecondaryAction(model::back) { Text(stringResource(R.string.story_back)) }
        }
    }
}

@Composable
private fun SetupPage(title: Int, content: @Composable ColumnScope.() -> Unit) {
    Scaffold { insets ->
        Column(
            Modifier.fillMaxSize().padding(insets).verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(title), style = MaterialTheme.typography.headlineMedium)
            content()
        }
    }
}
