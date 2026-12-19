package com.onelastcut.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable
internal fun StoryScreen(
    state: StoryState,
    actions: List<StoryAction>,
    onAction: (StoryAction) -> Unit,
    onConsent: (Boolean) -> Unit,
    onOrderEdit: (OrderEntryState) -> Unit,
    onBack: () -> Unit,
) {
    Scaffold { insets ->
        Column(
            Modifier.fillMaxSize().padding(insets).verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            StatusLabel(stringResource(R.string.story_banner))
            Text(stringResource(state.route.title), style = MaterialTheme.typography.headlineMedium)
            Text(stringResource(state.route.description))
            if (state.route == StoryRoute.NOTICE) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .toggleable(state.consent, role = Role.Checkbox, onValueChange = onConsent),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(state.consent, onCheckedChange = null)
                    Text(stringResource(R.string.story_acknowledge))
                }
            }
            if (state.route == StoryRoute.ORDER) {
                OrderEntryForm(state.orderEntry, onOrderEdit)
                PrimaryAction(
                    { onAction(StoryAction.CONTINUE) },
                    enabled = StoryAction.CONTINUE in actions,
                ) { Text(stringResource(R.string.order_draw_pieces)) }
            }
            if (state.route == StoryRoute.CARD) {
                StatusLabel(stringResource(if (state.approved) R.string.story_approved else R.string.story_proposal))
            }
            if (state.route == StoryRoute.CUSTOMER) {
                if (state.frontSeen) Text(stringResource(R.string.story_view_front))
                if (state.backSeen) Text(stringResource(R.string.story_view_back))
                Text(
                    stringResource(
                        R.string.story_views,
                        stringResource(if (state.frontSeen) R.string.story_yes else R.string.story_no),
                        stringResource(if (state.backSeen) R.string.story_yes else R.string.story_no),
                    ),
                )
            }
            actions.filterNot { state.route == StoryRoute.ORDER && it == StoryAction.CONTINUE }.forEach { action ->
                SecondaryAction({ onAction(action) }) { Text(stringResource(action.label)) }
            }
            if (state.route != StoryRoute.HOME) {
                SecondaryAction(onBack) { Text(stringResource(R.string.story_back)) }
            }
        }
    }
}
