package com.onelastcut.speech.voice

import java.util.Locale

/** The narrow slice of the system text-to-speech service that [SystemSpeaker] needs, so its rules run on the JVM. */
interface TtsEngine {
    /** False until the engine has bound, and forever false if binding failed. */
    val ready: Boolean

    fun engines(): List<EngineInfo>

    fun voices(): List<VoiceInfo>

    /** Returns false if the engine refused the voice or the utterance. */
    fun speak(text: String, voice: VoiceInfo, utteranceId: String): Boolean

    fun stop()
}

data class EngineInfo(val packageName: String, val label: String, val isDefault: Boolean)

data class VoiceInfo(
    val name: String,
    val locale: Locale,
    val needsNetwork: Boolean,
    val installed: Boolean,
    val quality: Int,
) {
    /** Aeroplane mode at the venue means only an installed voice that never calls out can count. */
    val offline: Boolean get() = installed && !needsNetwork
}
