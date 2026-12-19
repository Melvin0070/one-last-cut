package com.onelastcut.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.onelastcut.core.model.SpokenText
import java.util.Locale

// Answer screens are dark with large numerals so they read from a propped phone (UX spec principle 5).
private val Night = Color(0xFF000000)
private val Panel = Color(0xFF161616)
private val Hairline = Color(0xFF2E2E2E)
private val Dim = Color(0xFFA6A6A6)
private val Paper = Color(0xFFFFFFFF)
private val Pill = RoundedCornerShape(28.dp)

@Composable
private fun DarkPage(band: String, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(Night).safeDrawingPadding()) {
        Column(Modifier.fillMaxSize()) {
            Text(
                band,
                Modifier.fillMaxWidth().background(Panel).padding(horizontal = 20.dp, vertical = 10.dp),
                color = Dim, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            )
            content()
        }
    }
}

@Composable
private fun BigButton(
    label: String,
    primary: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val shape = Pill
    if (primary) {
        Button(
            onClick, modifier.heightIn(min = 72.dp), enabled = enabled, shape = shape,
            colors = ButtonDefaults.buttonColors(
                containerColor = Paper, contentColor = Night,
                disabledContainerColor = Hairline, disabledContentColor = Dim,
            ),
        ) { Text(label, fontSize = 20.sp, fontWeight = FontWeight.Bold) }
    } else {
        OutlinedButton(
            onClick, modifier.heightIn(min = 72.dp), enabled = enabled, shape = shape,
            border = BorderStroke(1.5.dp, Dim),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Paper),
        ) { Text(label, fontSize = 20.sp, fontWeight = FontWeight.SemiBold) }
    }
}

@Composable
private fun QuietLink(label: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick, Modifier.fillMaxWidth().heightIn(min = 56.dp), shape = Pill,
        border = BorderStroke(1.dp, Hairline),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Dim),
    ) { Text(label, fontSize = 16.sp) }
}

/** S13. The approve gate itself stays in [StoryNavigationViewModel]: Approve shows only when the model offers it. */
@Composable
internal fun CustomerApprovalScreen(state: StoryState, actions: List<StoryAction>, onAction: (StoryAction) -> Unit) {
    DarkPage(stringResource(R.string.approval_band)) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                stringResource(R.string.approval_title), Modifier.semantics { heading() },
                color = Paper, fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold,
            )
            Text(stringResource(R.string.approval_demo_notice), color = Dim, fontSize = 15.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ViewTile(
                    stringResource(R.string.approval_front), state.frontSeen,
                    { onAction(StoryAction.FRONT) }, Modifier.weight(1f),
                )
                ViewTile(
                    stringResource(R.string.approval_back), state.backSeen,
                    { onAction(StoryAction.BACK_VIEW) }, Modifier.weight(1f),
                )
            }
            val ready = StoryAction.APPROVE in actions
            Text(
                stringResource(if (ready) R.string.approval_ready else R.string.approval_view_both),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = if (ready) Paper else Dim, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
            )
            Text(stringResource(R.string.approval_consent), color = Paper, fontSize = 22.sp, lineHeight = 28.sp)
        }
        // Equal size, 24 dp apart, approve on the right (UX spec 7.3 rule 2).
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            BigButton(
                stringResource(R.string.approval_refuse), primary = false,
                onClick = { onAction(StoryAction.REFUSE) }, modifier = Modifier.weight(1f),
            )
            BigButton(
                stringResource(R.string.approval_approve), primary = true,
                onClick = { onAction(StoryAction.APPROVE) },
                modifier = Modifier.weight(1f),
                enabled = StoryAction.APPROVE in actions,
            )
        }
    }
}

@Composable
private fun ViewTile(label: String, seen: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val status = stringResource(if (seen) R.string.approval_seen else R.string.approval_tap_to_view)
    OutlinedButton(
        onClick, modifier.height(160.dp).semantics { contentDescription = "$label, $status" },
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(if (seen) 2.dp else 1.dp, if (seen) Paper else Hairline),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = Panel, contentColor = Paper),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(if (seen) "✓ $status" else status, color = if (seen) Paper else Dim, fontSize = 14.sp)
        }
    }
}

/** S15. The approval check reads the story state; the guide never shows a step until the whole plan renders. */
@Composable
internal fun MarkingGuidanceScreen(
    state: StoryState,
    actions: List<StoryAction>,
    onAction: (StoryAction) -> Unit,
    onBack: () -> Unit,
    say: (SpokenText, Locale) -> Unit = { _, _ -> },
) {
    var language by remember { mutableStateOf(MarkingLanguage.EN) }
    var guide by remember(state.approved) {
        mutableStateOf(MarkingGuidance.open(MarkingGuidance.rehearsalPlan, state.approved))
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    // Speak on every new step and every Repeat; the repeats counter makes Repeat a fresh key.
    val ready = guide as? MarkingGuide.Ready
    val speak by rememberUpdatedState(say)
    LaunchedEffect(ready?.position, ready?.repeats, language) {
        ready?.let { speak(it.card.spoken, language.locale) }
    }
    DarkPage(stringResource(R.string.marking_band)) {
        if (ready != null) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MarkingLanguage.entries.forEach { option ->
                    val label = stringResource(
                        if (option == MarkingLanguage.EN) R.string.marking_english else R.string.marking_hindi,
                    )
                    val chosen = option == language
                    OutlinedButton(
                        { language = option }, Modifier.weight(1f).heightIn(min = 56.dp), shape = Pill,
                        border = BorderStroke(if (chosen) 2.dp else 1.dp, if (chosen) Paper else Hairline),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = if (chosen) Paper else Dim),
                    ) { Text(label, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
                }
            }
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().focusRequester(focus).focusable()
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (MarkingGuidance.key(event.key.nativeKeyCode)) {
                        MarkingKey.NEXT -> guide = MarkingGuidance.next(guide)
                        MarkingKey.REPEAT -> guide = MarkingGuidance.repeat(guide)
                        null -> return@onPreviewKeyEvent false
                    }
                    true
                },
        ) {
            when (val g = guide) {
                is MarkingGuide.Locked -> Column(
                    Modifier.weight(1f).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        stringResource(R.string.marking_locked),
                        color = Paper, fontSize = 28.sp, fontWeight = FontWeight.Bold,
                    )
                    Text(g.reason, color = Dim, fontSize = 18.sp)
                    Spacer(Modifier.weight(1f))
                    QuietLink(stringResource(R.string.story_back), onBack)
                }
                is MarkingGuide.Ready -> MarkingBody(g, actions, onAction, onBack) { guide = it }
            }
        }
    }
}

@Composable
private fun ColumnScope.MarkingBody(
    g: MarkingGuide.Ready,
    actions: List<StoryAction>,
    onAction: (StoryAction) -> Unit,
    onBack: () -> Unit,
    update: (MarkingGuide) -> Unit,
) {
    val card = g.card
    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(R.string.marking_progress, g.position + 1, g.cards.size),
            color = Dim, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
        )
        Box(
            Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(20.dp))
                .border(1.dp, Hairline, RoundedCornerShape(20.dp)).padding(24.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    card.figure ?: stringResource(R.string.marking_no_figure),
                    color = Paper, fontSize = if (card.figure != null) 88.sp else 40.sp,
                    lineHeight = if (card.figure != null) 92.sp else 46.sp, fontWeight = FontWeight.Black,
                )
                card.edge?.let {
                    Text(
                        stringResource(R.string.marking_from, it),
                        color = Paper, fontSize = 24.sp, fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        Text(card.english, color = Paper, fontSize = 20.sp, lineHeight = 28.sp)
        if (g.repeats > 0) Text(stringResource(R.string.marking_repeated, g.repeats), color = Dim, fontSize = 14.sp)
        Text(card.hindi, color = Dim, fontSize = 18.sp, lineHeight = 26.sp)
        Text(stringResource(R.string.marking_keys_hint), color = Dim, fontSize = 14.sp)
    }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            BigButton(
                stringResource(R.string.marking_repeat), primary = false, modifier = Modifier.weight(1f),
                onClick = {
                    update(MarkingGuidance.repeat(g))
                },
            )
            if (g.isLast && StoryAction.PHOTO_AFTER_CUT in actions) {
                BigButton(
                    stringResource(R.string.marking_photo), primary = true, modifier = Modifier.weight(1.6f),
                    onClick = {
                        onAction(StoryAction.PHOTO_AFTER_CUT)
                    },
                )
            } else {
                BigButton(
                    stringResource(R.string.marking_next), primary = true,
                    onClick = { update(MarkingGuidance.next(g)) },
                    modifier = Modifier.weight(1.6f), enabled = !g.isLast,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(Modifier.weight(1f)) {
                QuietLink(stringResource(R.string.marking_previous)) { update(MarkingGuidance.previous(g)) }
            }
            Box(Modifier.weight(1f)) { QuietLink(stringResource(R.string.story_back), onBack) }
        }
    }
}
