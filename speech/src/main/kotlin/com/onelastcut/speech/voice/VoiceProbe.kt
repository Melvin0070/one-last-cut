package com.onelastcut.speech.voice

import java.util.Locale

/** What the probe screen lists, and what the device sheet records: engines, and which languages can speak offline. */
data class VoiceProbe(
    val ready: Boolean,
    val engines: List<EngineInfo>,
    val offlineVoices: Map<String, List<VoiceInfo>>,
) {
    fun canSpeakOffline(locale: Locale): Boolean = offlineVoices[locale.language].orEmpty().isNotEmpty()
}

fun probeVoices(engine: TtsEngine, languages: List<Locale> = listOf(Locale.ENGLISH, SystemSpeaker.HINDI)): VoiceProbe {
    if (!engine.ready) return VoiceProbe(false, emptyList(), emptyMap())
    val voices = engine.voices()
    return VoiceProbe(
        ready = true,
        engines = engine.engines(),
        offlineVoices = languages.associate { lang ->
            lang.language to voices.filter { it.offline && it.locale.language == lang.language }
        },
    )
}
