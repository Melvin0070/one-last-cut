package com.onelastcut.app

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.media.AudioManager
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.onelastcut.app.design.OlcCard
import com.onelastcut.app.design.OlcColors
import com.onelastcut.app.design.OlcOutlineButton
import com.onelastcut.app.design.OlcPrimaryButton
import com.onelastcut.app.design.OlcSecondaryButton
import com.onelastcut.app.design.OlcShapes
import com.onelastcut.app.design.OlcTone
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.TapeDistance
import com.onelastcut.speech.MarkingTextResult
import com.onelastcut.speech.voice.AndroidTtsEngine
import com.onelastcut.speech.voice.TtsEngine
import com.onelastcut.speech.voice.bestOfflineVoice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Shared by the guide and the buttons pinned below it. */
internal class GuideControls {
    var marking by mutableStateOf<StudioMarking?>(null)
    var repeats by mutableIntStateOf(0)
}

internal fun StudioStep.heading(res: Resources, language: MarkingLanguage): String {
    val key = when {
        chalks -> R.string.guide_chalk_heading
        mark != null -> R.string.guide_heading
        else -> R.string.guide_line_heading
    }
    return res.getString(key, name.said(language).replaceFirstChar(Char::uppercase), number, count)
}

internal fun MarkingTextResult.Rendered.said(language: MarkingLanguage) =
    if (language == MarkingLanguage.HI) hindi else english

/** The bare figure: its unit is in the label, so the digits can be as large as the card allows. */
internal fun figure(distance: TapeDistance) = MarkingGuidance.tape(distance).removeSuffix(" in")

internal fun guideResources(context: Context, language: MarkingLanguage): Resources {
    val config = Configuration(context.resources.configuration).apply { setLocale(language.locale) }
    return context.createConfigurationContext(config).resources
}

internal class GuideVoice(
    private val open: () -> TtsEngine,
    private val shutdown: (TtsEngine) -> Unit,
) {
    private var engine: TtsEngine? = null
    private var closed = false
    private var serial = 0

    fun stop() {
        serial++
        runCatching { engine?.stop() }
    }

    fun close() {
        closed = true
        stop()
        runCatching { engine?.let(shutdown) }
        engine = null
    }

    suspend fun read(text: String, language: MarkingLanguage): Int? {
        if (closed) return null
        stop()
        val token = serial
        val tts = engine ?: runCatching { open() }.getOrNull()?.also { engine = it }
            ?: return R.string.guide_unavailable
        val ready = withTimeoutOrNull(3_000) {
            while (token == serial && !tts.ready) delay(50)
            true
        }
        if (token != serial) return null
        if (ready != true) {
            engine = null
            runCatching { shutdown(tts) }
            return R.string.guide_unavailable
        }
        return try {
            val voice = bestOfflineVoice(tts.voices(), language.locale) ?: return R.string.guide_no_voice
            if (tts.speak(text, voice, "outline-$token")) null else R.string.guide_unavailable
        } catch (_: RuntimeException) {
            R.string.guide_unavailable
        }
    }
}

@Composable
internal fun LiveGuide(
    ticket: LiveTicket,
    shapes: List<Outline>,
    controls: GuideControls = remember { GuideControls() },
    onStep: (Int) -> Unit = {},
    drawing: @Composable (PointUm?, String) -> Unit,
) {
    if (ticket.step != LiveStep.MARK || ticket.approved == null || ticket.chosen?.fit == null || shapes.isEmpty()) {
        Text(stringResource(R.string.marking_locked), color = OlcColors.Negative)
        return
    }
    var checked by remember(ticket.input, ticket.chosen) { mutableStateOf(StudioMarker.ready(ticket) != null) }
    LaunchedEffect(ticket.input, ticket.chosen) {
        StudioMarker.ready(ticket)?.let { controls.marking = it }
        controls.marking = withContext(Dispatchers.Default) { StudioMarker.marking(ticket) }
        checked = true
    }
    val marking = StudioMarker.ready(ticket)
    val step = marking?.steps?.getOrNull(ticket.point)
    if (step != null || !checked) KeepScreenOn()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (step != null) {
            StepGuide(ticket, marking, step, controls, onStep, drawing)
        } else if (checked) {
            Text(
                stringResource(R.string.guide_refused), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = OlcColors.Negative,
            )
        } else {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(stringResource(R.string.guide_preparing))
        }
    }
}

@Composable
private fun StepGuide(
    ticket: LiveTicket,
    marking: StudioMarking,
    step: StudioStep,
    controls: GuideControls,
    onStep: (Int) -> Unit,
    drawing: @Composable (PointUm?, String) -> Unit,
) {
    val context = LocalContext.current
    val default = if (LocalConfiguration.current.locales[0].language == "hi") MarkingLanguage.HI else MarkingLanguage.EN
    var language by remember(default) { mutableStateOf(default) }
    val res = remember(context, language) { guideResources(context, language) }
    val instruction = step.text.said(language)
    var auto by remember { mutableStateOf(speaksOnArrival(context)) }
    // A repeat belongs to the step it was asked on, so the next step is not read out because of it.
    val asked = remember(ticket.point, language, auto) { controls.repeats }
    val message = guideSpeech(ticket.id, ticket.point, instruction, language, auto, controls.repeats - asked)
    StepTick(ticket.point)
    MarkingKeys { key ->
        when (key) {
            // Finishing leaves the guide, so it takes a tap on the button and never a key pressed by feel.
            MarkingKey.NEXT -> if (ticket.point < marking.steps.lastIndex) onStep(1)
            MarkingKey.REPEAT -> controls.repeats++
        }
    }
    val readings = remember { BringIntoViewRequester() }
    LaunchedEffect(ticket.point) { readings.bringIntoView() }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        StepCard(step, marking.chalked, res, language, auto, Modifier.bringIntoViewRequester(readings))
        if (!step.chalks) PieceDiagram(marking, ticket.point, res, language)
        if (message != null) {
            Text(
                res.getString(message),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = if (message == R.string.guide_loading) OlcColors.MutedInk else OlcColors.Negative,
            )
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(auto, role = Role.Switch) { auto = it },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(res.getString(R.string.guide_automatic), Modifier.weight(1f))
            Switch(auto, null)
        }
        val hindi = language == MarkingLanguage.HI
        OlcOutlineButton(
            stringResource(if (hindi) R.string.marking_english else R.string.marking_hindi),
            { language = if (hindi) MarkingLanguage.EN else MarkingLanguage.HI },
        )
        drawing(step.mark?.at ?: step.chalkAt, step.piece)
        val direction = if (marking.chalked) R.string.guide_direction_chalk else R.string.guide_direction
        Text(res.getString(direction), style = MaterialTheme.typography.bodyMedium)
        Text(res.getString(R.string.guide_keys), style = MaterialTheme.typography.bodyMedium)
        Text(
            res.getString(R.string.guide_warning), style = MaterialTheme.typography.bodySmall,
            color = OlcColors.MutedInk,
        )
    }
}

@Composable
private fun StepCard(
    step: StudioStep,
    chalked: Boolean,
    res: Resources,
    language: MarkingLanguage,
    auto: Boolean,
    modifier: Modifier = Modifier,
) {
    val spoken = "${step.heading(res, language)}. ${step.text.said(language)}"
    OlcCard(
        modifier = modifier.clearAndSetSemantics {
            contentDescription = spoken
            if (!auto) liveRegion = LiveRegionMode.Polite
        },
        tone = OlcTone.Inverse,
    ) {
        Text(step.heading(res, language), style = MaterialTheme.typography.titleLarge, color = OlcColors.Marigold)
        LinearProgressIndicator(
            progress = { step.number.toFloat() / step.count },
            modifier = Modifier.fillMaxWidth(),
            color = OlcColors.Marigold,
            trackColor = OlcColors.MutedInk,
        )
        step.mark?.let {
            val left = if (chalked) R.string.guide_left_line else R.string.guide_left_edge
            val top = if (chalked) R.string.guide_top_line else R.string.guide_top_edge
            EdgeReading(res.getString(left), figure(it.left))
            EdgeReading(res.getString(top), figure(it.top))
        }
        val style = if (step.mark ==
            null
        ) {
            MaterialTheme.typography.headlineSmall
        } else {
            MaterialTheme.typography.titleMedium
        }
        Text(step.text.said(language), style = style)
    }
}

@Composable
private fun EdgeReading(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.titleMedium)
        Text(value, fontSize = 64.sp, lineHeight = 68.sp, fontWeight = FontWeight.Medium)
    }
}

/** The active piece alone, filling the width, with the marks made so far and the one to make now. */
@Composable
private fun PieceDiagram(marking: StudioMarking, index: Int, res: Resources, language: MarkingLanguage) {
    val step = marking.steps[index]
    val outline = marking.cuts.getValue(step.piece).vertices
    val marks = marking.steps.withIndex().filter { it.value.piece == step.piece }.mapNotNull { (i, other) ->
        other.mark?.let { i to it.at }
    }
    val label = res.getString(R.string.guide_piece_diagram, step.name.said(language), step.heading(res, language))
    Canvas(
        Modifier.fillMaxWidth().height(200.dp).clip(OlcShapes.card).background(OlcColors.WashStrong)
            .semantics { contentDescription = label },
    ) {
        val left = outline.minOf { it.x.value }
        val top = outline.minOf { it.y.value }
        val length = (outline.maxOf { it.x.value } - left).toFloat()
        val width = (outline.maxOf { it.y.value } - top).toFloat()
        val margin = 16.dp.toPx()
        val scale = minOf((size.width - 2 * margin) / length, (size.height - 2 * margin) / width)
        val start = Offset((size.width - length * scale) / 2, (size.height - width * scale) / 2)
        fun xy(p: PointUm) = start + Offset((p.x.value - left) * scale, (p.y.value - top) * scale)
        val path = Path()
        outline.forEachIndexed { i, p ->
            xy(p).let {
                if (i ==
                    0
                ) {
                    path.moveTo(it.x, it.y)
                } else {
                    path.lineTo(it.x, it.y)
                }
            }
        }
        path.close()
        drawPath(path, Color.White)
        drawPath(path, OlcColors.Ink, style = Stroke(1.dp.toPx()))
        for ((i, at) in marks) {
            when {
                i < index -> drawCircle(OlcColors.Ink, 4.dp.toPx(), xy(at))
                i > index -> drawCircle(OlcColors.MutedInk, 4.dp.toPx(), xy(at), style = Stroke(1.dp.toPx()))
                else -> {
                    drawCircle(OlcColors.Marigold, 11.dp.toPx(), xy(at))
                    drawCircle(OlcColors.Ink, 11.dp.toPx(), xy(at), style = Stroke(2.dp.toPx()))
                }
            }
        }
    }
}

/** Next is the largest target, at the bottom right; at large text sizes the buttons stack instead of squeezing. */
@Composable
internal fun MarkingActions(
    ticket: LiveTicket,
    controls: GuideControls,
    blocked: Boolean,
    onCheck: () -> Unit = {},
    onStep: (Int) -> Unit,
) {
    val marking = controls.marking ?: return
    val steps = marking.steps
    if (ticket.disputed) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.recheck_disputed), color = OlcColors.Negative)
            OlcPrimaryButton(stringResource(R.string.recheck_open), onCheck, Modifier.heightIn(min = 72.dp), !blocked)
        }
        return
    }
    val last = ticket.point >= steps.lastIndex
    val next = stringResource(if (last) R.string.live_finish else R.string.live_next)
    val repeat = stringResource(R.string.marking_repeat)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (LocalDensity.current.fontScale >= 1.3f) {
            OlcPrimaryButton(next, { onStep(1) }, Modifier.heightIn(min = 72.dp), !blocked)
            OlcSecondaryButton(repeat, { controls.repeats++ }, Modifier.heightIn(min = 72.dp))
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OlcSecondaryButton(repeat, { controls.repeats++ }, Modifier.weight(1f).heightIn(min = 72.dp))
                OlcPrimaryButton(next, { onStep(1) }, Modifier.weight(1.6f).heightIn(min = 72.dp), !blocked)
            }
        }
        if (!ticket.practice && ticket.uncheckedCuts(marking).isNotEmpty()) {
            OlcOutlineButton(stringResource(R.string.recheck_open), onCheck, enabled = !blocked)
        }
        OlcOutlineButton(stringResource(R.string.live_previous), { onStep(-1) }, enabled = !blocked && ticket.point > 0)
    }
}

// TalkBack already reads the card, and a phone on silent should not start talking by itself.
private fun speaksOnArrival(context: Context): Boolean {
    val access = context.getSystemService(AccessibilityManager::class.java)
    val audio = context.getSystemService(AudioManager::class.java)
    return !access.isTouchExplorationEnabled && audio.ringerMode == AudioManager.RINGER_MODE_NORMAL
}

@Composable
private fun StepTick(point: Int) {
    val view = LocalView.current
    var felt by remember { mutableIntStateOf(point) }
    LaunchedEffect(point) {
        if (felt != point) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        felt = point
    }
}

/**
 * Volume keys while the guide is on screen. A window-level listener is used because a key modifier only hears keys
 * while something inside it has focus, and tapping a button takes that away.
 */
@Composable
private fun MarkingKeys(onKey: (MarkingKey) -> Unit) {
    val view = LocalView.current
    val current by rememberUpdatedState(onKey)
    DisposableEffect(view) {
        val listener = View.OnUnhandledKeyEventListener { _, event ->
            val key = MarkingGuidance.key(event.keyCode)
            // A held key repeats. Only the press counts, so holding it cannot skip marks.
            if (key != null && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) current(key)
            key != null
        }
        view.addOnUnhandledKeyEventListener(listener)
        onDispose { view.removeOnUnhandledKeyEventListener(listener) }
    }
}

// A screen timeout pauses the app, and a pause sends the tailor back to the check before marking.
@Composable
private fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

@Composable
private fun guideSpeech(
    id: String,
    point: Int,
    instruction: String,
    language: MarkingLanguage,
    auto: Boolean,
    repeats: Int,
): Int? {
    val context = LocalContext.current.applicationContext
    val owner = LocalLifecycleOwner.current
    val voice = remember(id, owner, context) {
        GuideVoice({ AndroidTtsEngine(context) }, { (it as AndroidTtsEngine).shutdown() })
    }
    DisposableEffect(owner, voice) {
        val observer = LifecycleEventObserver { _, event ->
            // Studio returns to the cloth check on pause. Never resume a previous instruction.
            if (event == Lifecycle.Event.ON_PAUSE) voice.close()
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            voice.close()
        }
    }
    var message by remember(voice, point, language, auto, repeats) { mutableStateOf<Int?>(null) }
    LaunchedEffect(voice, point, language, instruction, auto, repeats) {
        if ((auto || repeats > 0) && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            message = R.string.guide_loading
            message = voice.read(instruction, language)
        } else {
            voice.stop()
        }
    }
    return message
}
