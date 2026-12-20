package com.onelastcut.app

import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Um
import com.onelastcut.speech.voice.TtsEngine
import com.onelastcut.speech.voice.VoiceInfo
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LiveGuideTest {
    private val polygon = PolygonUm(
        listOf(PointUm(Um(100_003), Um(20_500)), PointUm(Um(500_000), Um(20_500)), PointUm(Um(500_000), Um(900_000))),
    )
    private val outlines = listOf("front", "back", "sleeve_r", "sleeve").map { Outline(it, polygon) }
    private val context = RuntimeEnvironment.getApplication()
    private val en = guideResources(context, MarkingLanguage.EN)
    private val hi = guideResources(context, MarkingLanguage.HI)

    @Test
    fun `guide tracks global position but resets numbering and closure at each piece`() {
        assertNull(guidePoint(outlines, -1))
        assertNull(guidePoint(outlines, 12))
        val end = assertNotNull(guidePoint(outlines, 5))
        assertTrue(end.closes)
        assertEquals("Back · Point 3 of 3", end.heading(en))
        val next = assertNotNull(guidePoint(outlines, 6))
        assertFalse(next.closes)
        assertEquals("Right sleeve · Point 1 of 3", next.heading(en))
        assertTrue(next.heading(hi).contains("दाईं बाँह"))
        assertTrue(assertNotNull(guidePoint(outlines, 9)).heading(hi).contains("बाईं बाँह"))
        assertNull(guidePoint(listOf(Outline("unknown", polygon)), 0))
    }

    @Test
    fun `upcoming points stay in sequence and stop at the piece boundary`() {
        assertEquals(listOf(2, 3), upcomingPoints(outlines, 3).map { it.position })
        assertEquals("back", upcomingPoints(outlines, 4).single().piece)
        assertTrue(upcomingPoints(outlines, 5).isEmpty())
        assertTrue(upcomingPoints(outlines, 12).isEmpty())
    }

    @Test
    fun `spoken instructions preserve both coordinates including leading fractional zeroes`() {
        val first = assertNotNull(guidePoint(outlines, 0))
        assertEquals("100.003", first.left)
        assertEquals("20.5", first.top)
        assertTrue(first.instruction(en).contains("100 point 0 0 3 millimetres from the left"))
        assertTrue(first.instruction(hi).contains("ऊपर से 20 दशमलव 5 मिलीमीटर"))
        val end = assertNotNull(guidePoint(outlines, 11))
        assertTrue(end.instruction(en).contains("900 millimetres from the top"))
        assertTrue(end.instruction(en).contains("first point"))
        assertTrue(end.instruction(hi).contains("पहले निशान"))
    }

    @Test
    fun `missing local voice never falls back to online or another language and pause cancels binding`() = runTest {
        val engine = TestVoice()
        val voice = GuideVoice({ engine }, {})
        assertEquals(R.string.guide_no_voice, voice.read("निशान", MarkingLanguage.HI))
        assertTrue(engine.spoken.isEmpty())
        assertNull(voice.read("Front", MarkingLanguage.EN))
        assertEquals(listOf("Front"), engine.spoken)
        engine.bound = false
        val job = async { voice.read("Back", MarkingLanguage.EN) }
        testScheduler.runCurrent()
        voice.close()
        job.await()
        assertTrue(engine.stopped)
        assertEquals(listOf("Front"), engine.spoken)
    }

    private class TestVoice : TtsEngine {
        var bound = true
        var stopped = false
        val spoken = mutableListOf<String>()
        override val ready get() = bound
        override fun engines() = emptyList<Nothing>()
        override fun voices() = listOf(
            VoiceInfo("network", Locale.forLanguageTag("hi-IN"), true, true, 500),
            VoiceInfo("absent", Locale.forLanguageTag("hi-IN"), false, false, 300),
            VoiceInfo("installed", Locale.ENGLISH, false, true, 300),
        )
        override fun speak(text: String, voice: VoiceInfo, utteranceId: String): Boolean {
            assertEquals("installed", voice.name)
            stopped = false
            spoken += text
            return true
        }
        override fun stop() {
            stopped = true
        }
    }
}
