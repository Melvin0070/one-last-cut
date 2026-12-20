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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.onelastcut.app.design.OlcColors
import com.onelastcut.core.model.SpokenText
import java.util.Locale

// Answer screens are dark with large numerals so they read from a propped phone (UX spec principle 5).
private val Ground = OlcColors.Paper
private val Panel = OlcColors.Wash
private val Hairline = OlcColors.Line
private val Dim = OlcColors.MutedInk
private val Ink = OlcColors.Ink
private val Pill = RoundedCornerShape(28.dp)

@Composable
private fun BoardPage(band: String, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(Ground).safeDrawingPadding()) {
        Column(Modifier.fillMaxSize()) {
            Text(
                band,
                Modifier.fillMaxWidth().background(Panel).padding(horizontal = 20.dp, vertical = 10.dp),
                color = Dim, fontSize = 14.sp, fontWeight = FontWeight.Medium,
            )
            CompositionLocalProvider(LocalContentColor provides Ink) { content() }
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
                containerColor = Ink, contentColor = Ground,
                disabledContainerColor = Hairline, disabledContentColor = Dim,
            ),
        ) { Text(label, fontSize = 20.sp, fontWeight = FontWeight.Medium) }
    } else {
        OutlinedButton(
            onClick, modifier.heightIn(min = 72.dp), enabled = enabled, shape = shape,
            border = BorderStroke(1.5.dp, Dim),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Ink),
        ) { Text(label, fontSize = 20.sp, fontWeight = FontWeight.Medium) }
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

@Composable
internal fun CustomerApprovalRehearsalScreen(
    canRespond: Boolean,
    onRespond: (Boolean) -> Unit,
    onBack: () -> Unit,
    sampleSummary: @Composable () -> Unit,
) {
    BoardPage(stringResource(R.string.approval_band)) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                stringResource(R.string.approval_title), Modifier.semantics { heading() },
                color = Ink, fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.Medium,
            )
            Text(stringResource(R.string.approval_demo_notice), color = Dim, fontSize = 15.sp)
            SeamProgress(4, 5)
            sampleSummary()
            QuietLink(stringResource(R.string.sample_back_results), onBack)
        }
        // Equal size, 24 dp apart, approve on the right (UX spec 7.3 rule 2).
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            BigButton(
                stringResource(R.string.approval_refuse), primary = false,
                onClick = { onRespond(false) }, modifier = Modifier.weight(1f), enabled = canRespond,
            )
            BigButton(
                stringResource(R.string.approval_approve), primary = true,
                onClick = { onRespond(true) }, modifier = Modifier.weight(1f), enabled = canRespond,
            )
        }
    }
}

@Composable
internal fun MarkingRehearsalScreen(
    rehearsalApproved: Boolean,
    onBack: () -> Unit,
    say: (SpokenText, Locale) -> Unit,
) {
    var language by remember { mutableStateOf(MarkingLanguage.EN) }
    var guide by remember(rehearsalApproved) {
        mutableStateOf(MarkingGuidance.open(MarkingGuidance.rehearsalPlan, rehearsalApproved))
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    // Speak on every new step and every Repeat; the repeats counter makes Repeat a fresh key.
    val ready = guide as? MarkingGuide.Ready
    val speak by rememberUpdatedState(say)
    LaunchedEffect(ready?.position, ready?.repeats, language) {
        ready?.let { speak(it.card.spoken, language.locale) }
    }
    BoardPage(stringResource(R.string.marking_band)) {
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
                        border = BorderStroke(if (chosen) 2.dp else 1.dp, if (chosen) Ink else Hairline),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = if (chosen) Ink else Dim),
                    ) { Text(label, fontSize = 17.sp, fontWeight = FontWeight.Medium) }
                }
            }
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().focusRequester(focus)
                .onPreviewKeyEvent { event ->
                    if (ready == null || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (MarkingGuidance.key(event.nativeKeyEvent.keyCode)) {
                        MarkingKey.NEXT -> guide = MarkingGuidance.next(guide)
                        MarkingKey.REPEAT -> guide = MarkingGuidance.repeat(guide)
                        null -> return@onPreviewKeyEvent false
                    }
                    true
                }.focusable(),
        ) {
            when (val g = guide) {
                is MarkingGuide.Locked -> Column(
                    Modifier.weight(1f).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        stringResource(R.string.marking_locked),
                        color = Ink, fontSize = 28.sp, fontWeight = FontWeight.Medium,
                    )
                    Text(g.reason, color = Dim, fontSize = 18.sp)
                    Spacer(Modifier.weight(1f))
                    QuietLink(stringResource(R.string.story_back), onBack)
                }
                is MarkingGuide.Ready -> MarkingBody(g, language, onBack) { guide = it }
            }
        }
    }
}

@Composable
private fun ColumnScope.MarkingBody(
    g: MarkingGuide.Ready,
    language: MarkingLanguage,
    onBack: () -> Unit,
    update: (MarkingGuide) -> Unit,
) {
    val card = g.card
    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SeamProgress(g.position + 1, g.cards.size)
        Text(stringResource(R.string.marking_never_cut), color = Ink, fontWeight = FontWeight.Medium)
        Text(
            stringResource(R.string.marking_progress, g.position + 1, g.cards.size),
            color = Dim, fontSize = 16.sp, fontWeight = FontWeight.Medium,
        )
        Box(
            Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(20.dp))
                .border(1.dp, Hairline, RoundedCornerShape(20.dp)).padding(24.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    card.figure ?: stringResource(R.string.marking_no_figure),
                    color = Ink, fontSize = if (card.figure != null) 88.sp else 40.sp,
                    lineHeight = if (card.figure != null) 92.sp else 46.sp, fontWeight = FontWeight.Medium,
                )
                card.edge?.let {
                    Text(
                        stringResource(R.string.marking_from, it),
                        color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
        Text(
            if (language == MarkingLanguage.EN) card.english else card.hindi,
            color = Ink, fontSize = 20.sp, lineHeight = 28.sp,
        )
        if (g.repeats > 0) Text(stringResource(R.string.marking_repeated, g.repeats), color = Dim, fontSize = 14.sp)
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
            BigButton(
                stringResource(if (g.isLast) R.string.marking_finish else R.string.marking_next), primary = true,
                onClick = { if (g.isLast) onBack() else update(MarkingGuidance.next(g)) },
                modifier = Modifier.weight(1.6f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(Modifier.weight(1f)) {
                QuietLink(stringResource(R.string.marking_previous)) { update(MarkingGuidance.previous(g)) }
            }
            Box(Modifier.weight(1f)) { QuietLink(stringResource(R.string.story_back), onBack) }
        }
    }
}
