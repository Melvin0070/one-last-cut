package com.onelastcut.app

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
    OlcPage(
        bottomBar = primary?.let { action ->
            { OlcPrimaryButton(stringResource(action.label), { onAction(action) }) }
        },
    ) {
        OlcPill(stringResource(R.string.story_banner))
        OlcOutlineButton(stringResource(R.string.setup_exit_rehearsal), onBack)
        Text(
            stringResource(R.string.app_name),
            style = MaterialTheme.typography.displaySmall,
            modifier = Modifier.padding(top = OlcSpace.sm),
        )
        Text(
            stringResource(state.route.description),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        actions.filter { it != primary }.forEach { action ->
            OlcActionCard(stringResource(action.label), { onAction(action) })
        }
    }
}
