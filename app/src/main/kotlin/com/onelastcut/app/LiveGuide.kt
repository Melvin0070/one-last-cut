package com.onelastcut.app

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.onelastcut.app.design.OlcCard
import com.onelastcut.app.design.OlcColors
import com.onelastcut.app.design.OlcOutlineButton
import com.onelastcut.app.design.OlcSecondaryButton
import com.onelastcut.app.design.OlcTone
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Um
import com.onelastcut.speech.voice.AndroidTtsEngine
import com.onelastcut.speech.voice.TtsEngine
import com.onelastcut.speech.voice.bestOfflineVoice
import java.math.BigDecimal
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

internal data class GuidePoint(
    val piece: String,
    val name: Int,
    val point: PointUm,
    val position: Int,
    val count: Int,
) {
    val closes get() = position == count
    val left = exact(point.x)
    val top = exact(point.y)

    fun heading(res: Resources) = res.getString(R.string.guide_heading, res.getString(name), position, count)

    fun instruction(res: Resources): String {
        // Some engines parse three decimal places as a thousands group.
        fun number(value: String) = if ('.' in value) {
            val digits = value.substringAfter('.').toList().joinToString(" ")
            res.getString(R.string.guide_decimal, value.substringBefore('.'), digits)
        } else {
            value
        }
        val read = res.getString(R.string.guide_reading, heading(res), number(left), number(top))
        return if (closes) "$read ${res.getString(R.string.guide_close)}" else read
    }

    private fun exact(value: Um) = BigDecimal.valueOf(value.value, 3).stripTrailingZeros().toPlainString()
}

internal fun guidePoint(shapes: List<Outline>, index: Int): GuidePoint? {
    var offset = index
    for (shape in shapes) {
        val vertices = shape.outline.vertices
        if (offset in vertices.indices) {
            val name = when (shape.id) {
                "front" -> R.string.guide_front
                "back" -> R.string.guide_back
                "sleeve_r" -> R.string.guide_right_sleeve
                "sleeve" -> R.string.guide_left_sleeve
                else -> return null
            }
            return GuidePoint(shape.id, name, vertices[offset], offset + 1, vertices.size)
        }
        offset -= vertices.size
    }
    return null
}

internal fun upcomingPoints(shapes: List<Outline>, index: Int): List<GuidePoint> {
    val current = guidePoint(shapes, index) ?: return emptyList()
    return (1..minOf(4, current.count - current.position)).mapNotNull { offset ->
        guidePoint(shapes, index + offset)
    }
}

internal fun guideResources(context: Context, language: MarkingLanguage): Resources {
    val config = Configuration(context.resources.configuration).apply { setLocale(language.locale) }
    return context.createConfigurationContext(config).resources
}

// A studio point has two absolute distances in micrometres. Converting to the rehearsal
// speaker's whole eighths or millimetres would move it off the approved outline.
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
    drawing: @Composable (PointUm, String) -> Unit,
) {
    val mark = guidePoint(shapes, ticket.point)
    if (mark == null || ticket.step != LiveStep.MARK || ticket.approved == null || ticket.chosen?.fit == null) {
        Text(stringResource(R.string.marking_locked), color = OlcColors.Negative)
        return
    }
    KeepScreenOn()
    val context = LocalContext.current
    val default = if (LocalConfiguration.current.locales[0].language == "hi") MarkingLanguage.HI else MarkingLanguage.EN
    var language by remember(default) { mutableStateOf(default) }
    val res = remember(context, language) { guideResources(context, language) }
    val instruction = mark.instruction(res)
    var auto by remember { mutableStateOf(false) }
    var repeats by remember(ticket.point, language, auto) { mutableIntStateOf(0) }
    val message = guideSpeech(ticket.id, ticket.point, instruction, language, auto, repeats)
    val total = shapes.sumOf { it.outline.vertices.size }
    val readings = remember { BringIntoViewRequester() }
    LaunchedEffect(ticket.point) { readings.bringIntoView() }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OlcCard(
            modifier = Modifier.bringIntoViewRequester(readings).clearAndSetSemantics {
                contentDescription = instruction
                if (!auto) liveRegion = LiveRegionMode.Polite
            },
            tone = OlcTone.Inverse,
        ) {
            Text(mark.heading(res), style = MaterialTheme.typography.titleLarge, color = OlcColors.Marigold)
            LinearProgressIndicator(
                progress = { (ticket.point + 1f) / total },
                modifier = Modifier.fillMaxWidth(),
                color = OlcColors.Marigold,
                trackColor = OlcColors.MutedInk,
            )
            EdgeReading(res.getString(R.string.guide_from_left), res.getString(R.string.guide_measure, mark.left))
            EdgeReading(res.getString(R.string.guide_from_top), res.getString(R.string.guide_measure, mark.top))
            if (mark.closes) Text(res.getString(R.string.guide_close))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val label = if (auto || repeats > 0) R.string.marking_repeat else R.string.guide_listen
            OlcSecondaryButton(res.getString(label), { repeats++ }, Modifier.weight(1f))
            val hindi = language == MarkingLanguage.HI
            OlcOutlineButton(
                stringResource(if (hindi) R.string.marking_english else R.string.marking_hindi),
                { language = if (hindi) MarkingLanguage.EN else MarkingLanguage.HI },
                Modifier.weight(1f),
            )
        }
        if (message != null) {
            Text(
                res.getString(message),
                Modifier.clearAndSetSemantics {
                    liveRegion = LiveRegionMode.Polite
                    contentDescription = res.getString(message)
                },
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
        drawing(mark.point, mark.piece)
        Text(res.getString(R.string.guide_direction), style = MaterialTheme.typography.bodyMedium)
        if (!mark.closes) UpcomingPoints(res, mark, shapes, ticket.point)
        Text(
            res.getString(R.string.guide_warning), style = MaterialTheme.typography.bodySmall,
            color = OlcColors.MutedInk,
        )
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
private fun UpcomingPoints(res: Resources, mark: GuidePoint, shapes: List<Outline>, index: Int) {
    var expanded by remember(mark.piece) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val label = if (expanded) R.string.guide_collapse else R.string.guide_upcoming
        OlcOutlineButton(res.getString(label, res.getString(mark.name)), { expanded = !expanded })
        if (expanded) {
            upcomingPoints(shapes, index).forEach { next ->
                Text(
                    res.getString(R.string.guide_preview, next.position, next.left, next.top),
                    style = MaterialTheme.typography.bodyMedium,
                    color = OlcColors.MutedInk,
                )
            }
        }
    }
}

@Composable
private fun EdgeReading(label: String, value: String) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth / LocalDensity.current.fontScale >= 280.dp) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f))
                Text(value, style = MaterialTheme.typography.headlineMedium)
            }
        } else {
            Column {
                Text(label)
                Text(value, style = MaterialTheme.typography.headlineMedium)
            }
        }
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
