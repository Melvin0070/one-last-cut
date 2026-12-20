package com.onelastcut.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.onelastcut.app.design.OlcActionCard
import com.onelastcut.app.design.OlcCard
import com.onelastcut.app.design.OlcHeader
import com.onelastcut.app.design.OlcOutlineButton
import com.onelastcut.app.design.OlcPage
import com.onelastcut.app.design.OlcPill
import com.onelastcut.app.design.OlcPrimaryButton
import com.onelastcut.app.design.OlcSecondaryButton
import com.onelastcut.app.design.OlcSectionLabel
import com.onelastcut.app.design.OlcShapes
import com.onelastcut.app.design.OlcSpace
import com.onelastcut.app.design.OlcTone

@Composable
internal fun StoryScreen(
    state: StoryState,
    actions: List<StoryAction>,
    onAction: (StoryAction) -> Unit,
    onConsent: (Boolean) -> Unit,
    onOrderEdit: (OrderEntryState) -> Unit,
    onBack: () -> Unit,
) {
    if (state.route == StoryRoute.HOME) {
        HomeScreen(state, actions, onAction, onBack)
        return
    }
    OlcPage(
        bottomBar = {
            OlcOutlineButton(stringResource(R.string.story_back), onBack)
        },
    ) {
        OlcHeader(
            stringResource(state.route.title),
            eyebrow = stringResource(R.string.story_banner),
            body = stringResource(state.route.description),
        )
        if (state.route == StoryRoute.NOTICE) {
            OlcCard {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = OlcSpace.buttonHeight)
                        .toggleable(state.consent, role = Role.Checkbox, onValueChange = onConsent),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Checkbox(state.consent, onCheckedChange = null)
                    Text(stringResource(R.string.story_acknowledge), style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
        val isOrder = state.route == StoryRoute.ORDER
        if (isOrder) {
            OrderEntryForm(state.orderEntry, onOrderEdit)
            OlcPrimaryButton(
                stringResource(R.string.order_draw_pieces),
                { onAction(StoryAction.CONTINUE) },
                enabled = StoryAction.CONTINUE in actions,
            )
        }
        if (state.route == StoryRoute.CARD) {
            OlcPill(
                stringResource(if (state.approved) R.string.story_approved else R.string.story_proposal),
                tone = if (state.approved) OlcTone.Positive else OlcTone.Neutral,
            )
        }
        if (state.route == StoryRoute.CUSTOMER) {
            OlcCard {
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
        }
        val pageActions = if (isOrder) actions - StoryAction.CONTINUE else actions
        pageActions.forEachIndexed { index, action ->
            val label = stringResource(action.label)
            if (!isOrder && index == 0 && action != StoryAction.HOME) {
                OlcPrimaryButton(label, { onAction(action) })
            } else {
                OlcSecondaryButton(label, { onAction(action) })
            }
        }
    }
}

@Composable
private fun HomeScreen(
    state: StoryState,
    actions: List<StoryAction>,
    onAction: (StoryAction) -> Unit,
    onBack: () -> Unit,
) {
    val primary = actions.firstOrNull { it == StoryAction.NEW_ORDER }
    val hero = actions.firstOrNull { it == StoryAction.PRACTICE }
    OlcPage(
        bottomBar = primary?.let { action ->
            { OlcPrimaryButton(stringResource(action.label), { onAction(action) }) }
        },
    ) {
        // Fake-data notice stays visible but quiet so it does not compete with the title.
        Text(
            stringResource(R.string.story_banner),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.background(MaterialTheme.colorScheme.surfaceVariant, OlcShapes.chip)
                .padding(horizontal = 10.dp, vertical = 4.dp),
        )
        OlcOutlineButton(stringResource(R.string.setup_exit_rehearsal), onBack)
        Text(
            stringResource(R.string.app_name),
            style = MaterialTheme.typography.displaySmall,
            modifier = Modifier.padding(top = OlcSpace.sm),
        )
        Text(stringResource(R.string.home_value_line), style = MaterialTheme.typography.titleLarge)
        Text(
            stringResource(state.route.description),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OlcSectionLabel(stringResource(R.string.home_how_it_works))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(OlcSpace.sm)) {
            listOf(R.string.home_step_photo, R.string.home_step_options, R.string.home_step_approve)
                .forEachIndexed { index, step ->
                    OlcCard(Modifier.weight(1f)) {
                        Text("${index + 1}", style = MaterialTheme.typography.headlineSmall)
                        Text(stringResource(step), style = MaterialTheme.typography.labelMedium)
                    }
                }
        }
        if (hero != null) {
            OlcCard(Modifier.padding(top = OlcSpace.sm), tone = OlcTone.Inverse, onClick = { onAction(hero) }) {
                Text(stringResource(hero.label), style = MaterialTheme.typography.headlineSmall)
                Text(stringResource(R.string.home_practice_subtitle), style = MaterialTheme.typography.bodyMedium)
                Text("→", style = MaterialTheme.typography.headlineSmall)
            }
        }
        actions.filter { it != primary && it != hero }.forEach { action ->
            OlcActionCard(stringResource(action.label), { onAction(action) })
        }
    }
}
