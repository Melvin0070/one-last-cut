package com.onelastcut.speech.voice

import com.onelastcut.core.model.SpokenText
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private class FakeEngine(
    override var ready: Boolean = true,
    var voiceList: List<VoiceInfo> = emptyList(),
    var accept: Boolean = true,
) : TtsEngine {
    val spoken = mutableListOf<Pair<String, String>>()
    override fun engines() = listOf(EngineInfo("com.google.android.tts", "Speech Services", true))
    override fun voices() = voiceList
    override fun speak(text: String, voice: VoiceInfo, utteranceId: String): Boolean {
        if (accept) spoken += text to voice.name
        return accept
    }
    override fun stop() = Unit
}

private val hiIn = Locale.forLanguageTag("hi-IN")
private val enIn = Locale.forLanguageTag("en-IN")
private val enUs = Locale.forLanguageTag("en-US")

private fun voice(
    name: String,
    locale: Locale,
    network: Boolean = false,
    installed: Boolean = true,
    quality: Int = 300,
) =
    VoiceInfo(name, locale, network, installed, quality)

private val step = SpokenText("mark.reference.flat_square")

class SystemSpeakerTest {
    @Test
    fun `english step speaks with the offline Indian english voice`() {
        val engine = FakeEngine(voiceList = listOf(voice("us", enUs, quality = 400), voice("in", enIn)))
        val speaker = SystemSpeaker(engine)
        speaker.say(step, Locale.ENGLISH)
        assertEquals("in", engine.spoken.single().second)
        assertEquals(SpeechOutcome.SystemVoice(step.textKey, "in", Locale.ENGLISH), speaker.lastOutcome.value)
    }

    @Test
    fun `hindi step speaks the hindi rendering`() {
        val engine = FakeEngine(voiceList = listOf(voice("en", enIn), voice("hi", hiIn)))
        SystemSpeaker(engine).say(step, hiIn)
        val (text, name) = engine.spoken.single()
        assertEquals("hi", name)
        assertTrue(text.contains("समकोण"))
    }

    @Test
    fun `a network or uninstalled voice is never used`() {
        val engine = FakeEngine(
            voiceList = listOf(voice("net", hiIn, network = true), voice("missing", hiIn, installed = false)),
        )
        val speaker = SystemSpeaker(engine)
        speaker.say(step, hiIn)
        assertTrue(engine.spoken.isEmpty())
        assertEquals(SpeechOutcome.Silent(step.textKey, SilentReason.NO_OFFLINE_VOICE), speaker.lastOutcome.value)
    }

    @Test
    fun `an unbound engine reports silence`() {
        val speaker = SystemSpeaker(FakeEngine(ready = false))
        speaker.say(step, Locale.ENGLISH)
        assertEquals(SpeechOutcome.Silent(step.textKey, SilentReason.ENGINE_NOT_READY), speaker.lastOutcome.value)
    }

    @Test
    fun `a refused utterance reports silence`() {
        val speaker = SystemSpeaker(FakeEngine(voiceList = listOf(voice("en", enIn)), accept = false))
        speaker.say(step, Locale.ENGLISH)
        assertEquals(SpeechOutcome.Silent(step.textKey, SilentReason.ENGINE_REFUSED), speaker.lastOutcome.value)
    }

    @Test
    fun `unrenderable text is not guessed at`() {
        val engine = FakeEngine(voiceList = listOf(voice("en", enIn)))
        val speaker = SystemSpeaker(engine)
        speaker.say(SpokenText("fold.gate"), Locale.ENGLISH)
        assertTrue(engine.spoken.isEmpty())
        assertEquals(SpeechOutcome.Silent("fold.gate", SilentReason.TEXT_NOT_RENDERABLE), speaker.lastOutcome.value)
    }

    @Test
    fun `recorded clips win over the system voice`() {
        val engine = FakeEngine(voiceList = listOf(voice("hi", hiIn)))
        val speaker = SystemSpeaker(engine, clips = { _, _, _ -> true })
        speaker.say(step, hiIn)
        assertTrue(engine.spoken.isEmpty())
        assertEquals(SpeechOutcome.Clips(step.textKey, SystemSpeaker.HINDI), speaker.lastOutcome.value)
    }

    @Test
    fun `probe lists engines and offline voices per language`() {
        val engine = FakeEngine(voiceList = listOf(voice("en", enIn), voice("hinet", hiIn, network = true)))
        val probe = probeVoices(engine)
        assertTrue(probe.ready)
        assertEquals(1, probe.engines.size)
        assertTrue(probe.canSpeakOffline(Locale.ENGLISH))
        assertFalse(probe.canSpeakOffline(hiIn))
        assertFalse(probeVoices(FakeEngine(ready = false)).ready)
    }
}
