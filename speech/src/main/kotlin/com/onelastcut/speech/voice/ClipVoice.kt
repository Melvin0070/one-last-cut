package com.onelastcut.speech.voice

import java.util.Locale

/**
 * The recorded clip voice from decision 0022. The clips are not recorded yet (they wait for the Hindi number words), so
 * the default plays nothing and every step goes to the system voice.
 */
fun interface ClipVoice {
    /** Returns true only if every fragment of the step had a clip and playback started. */
    fun play(text: String, textKey: String, locale: Locale): Boolean

    companion object {
        val NONE = ClipVoice { _, _, _ -> false }
    }
}
