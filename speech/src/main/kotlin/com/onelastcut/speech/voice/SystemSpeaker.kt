package com.onelastcut.speech.voice

import com.onelastcut.core.model.Speaker
import com.onelastcut.core.model.SpokenText
import com.onelastcut.speech.MarkingTextResult
import com.onelastcut.speech.renderMarkingText
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Speaks a step in English or Hindi: recorded clips first, then an offline system voice, otherwise silence that is
 * reported in [lastOutcome]. A network voice is never used, because the venue is in aeroplane mode and a voice that
 * silently fails there is worse than an honest "no voice".
 */
class SystemSpeaker(
    private val engine: TtsEngine,
    private val clips: ClipVoice = ClipVoice.NONE,
    private val render: (SpokenText) -> MarkingTextResult = ::renderMarkingText,
) : Speaker {
    private val outcome = MutableStateFlow<SpeechOutcome?>(null)
    val lastOutcome: StateFlow<SpeechOutcome?> = outcome.asStateFlow()
    private var counter = 0

    override fun say(step: SpokenText, locale: Locale) {
        outcome.value = speak(step, locale)
    }

    private fun speak(step: SpokenText, locale: Locale): SpeechOutcome {
        val key = step.textKey
        val rendered = render(step) as? MarkingTextResult.Rendered
            ?: return SpeechOutcome.Silent(key, SilentReason.TEXT_NOT_RENDERABLE)
        val hindi = locale.language == HINDI.language
        val text = if (hindi) rendered.hindi else rendered.english
        val target = if (hindi) HINDI else Locale.ENGLISH
        if (clips.play(text, key, target)) return SpeechOutcome.Clips(key, target)
        if (!engine.ready) return SpeechOutcome.Silent(key, SilentReason.ENGINE_NOT_READY)
        val voice = bestOfflineVoice(engine.voices(), target)
            ?: return SpeechOutcome.Silent(key, SilentReason.NO_OFFLINE_VOICE)
        engine.stop()
        if (!engine.speak(text, voice, "step-${counter++}")) {
            return SpeechOutcome.Silent(key, SilentReason.ENGINE_REFUSED)
        }
        return SpeechOutcome.SystemVoice(key, voice.name, target)
    }

    companion object {
        val HINDI: Locale = Locale.forLanguageTag("hi-IN")
    }
}

/** Prefers the Indian variant of the language, then quality. Only offline voices qualify. */
fun bestOfflineVoice(voices: List<VoiceInfo>, target: Locale): VoiceInfo? = voices
    .filter { it.offline && it.locale.language == target.language }
    .sortedWith(compareByDescending<VoiceInfo> { it.locale.country == "IN" }.thenByDescending { it.quality })
    .firstOrNull()
