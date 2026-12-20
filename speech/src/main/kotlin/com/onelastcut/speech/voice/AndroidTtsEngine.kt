package com.onelastcut.speech.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice

/** Binds the default system engine once. Until the bind callback succeeds, [ready] stays false and nothing speaks. */
class AndroidTtsEngine(context: Context) : TtsEngine {
    @Volatile
    private var bound = false

    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        bound = status == TextToSpeech.SUCCESS
    }

    override val ready: Boolean get() = bound

    override fun engines(): List<EngineInfo> {
        val default = tts.defaultEngine
        return tts.engines.map { EngineInfo(it.name, it.label, it.name == default) }
    }

    override fun voices(): List<VoiceInfo> = tts.voices.orEmpty().map { it.toInfo() }

    override fun speak(text: String, voice: VoiceInfo, utteranceId: String): Boolean {
        val match = tts.voices.orEmpty().firstOrNull { it.name == voice.name } ?: return false
        if (tts.setVoice(match) != TextToSpeech.SUCCESS) return false
        return tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId) == TextToSpeech.SUCCESS
    }

    override fun stop() {
        tts.stop()
    }

    fun shutdown() = tts.shutdown()
}

private fun Voice.toInfo() = VoiceInfo(
    name = name,
    locale = locale,
    needsNetwork = isNetworkConnectionRequired,
    installed = TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in features.orEmpty(),
    quality = quality,
)
