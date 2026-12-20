package com.onelastcut.speech.voice

import java.util.Locale

/** What happened to the last step handed to the speaker. The screen still shows the text in every case. */
sealed interface SpeechOutcome {
    val textKey: String

    /** Spoken by a recorded clip set (decision 0022). */
    data class Clips(override val textKey: String, val locale: Locale) : SpeechOutcome

    /** Spoken by the system engine with an offline voice, the 0022 fallback. */
    data class SystemVoice(override val textKey: String, val voice: String, val locale: Locale) : SpeechOutcome

    /** Nothing spoke. Silence is reported, never hidden. */
    data class Silent(override val textKey: String, val reason: SilentReason) : SpeechOutcome
}

enum class SilentReason {
    ENGINE_NOT_READY,
    NO_OFFLINE_VOICE,
    TEXT_NOT_RENDERABLE,
    ENGINE_REFUSED,
}
