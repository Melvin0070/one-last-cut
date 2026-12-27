package com.onelastcut.app

import android.os.Looper
import android.view.InputEvent
import android.view.KeyEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.TapeDistance
import com.onelastcut.core.model.TapeUnit
import com.onelastcut.core.model.Um
import com.onelastcut.speech.voice.TtsEngine
import com.onelastcut.speech.voice.VoiceInfo
import java.time.Duration
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LiveGuideTest {
    private val context = RuntimeEnvironment.getApplication()
    private val en = guideResources(context, MarkingLanguage.EN)
    private val hi = guideResources(context, MarkingLanguage.HI)
    private val input = TapeInput("1800", "1300", sampleSizeM)
    private val marking by lazy {
        runBlocking {
            val review = LiveTicket(
                "A", tapeOnly = true, consentAt = 1, input = input,
                options = LivePlanning.solve(input), step = LiveStep.LAYOUT,
            ).select(0)
            assertNotNull(review?.decide(true)).copy(step = LiveStep.MARK)
        }
    }

    @Test
    fun `a size M blouse takes at most 75 taps where its outline has 348 vertices`() {
        val shapes = assertNotNull(LivePlanning.replay(input, assertNotNull(marking.chosen)))
        assertEquals(348, shapes.sumOf { it.outline.vertices.size })
        val steps = assertNotNull(markingStepCount(marking))
        assertTrue(steps <= 75, "Steps: $steps")
    }

    @Test
    fun `headings count marks and lines separately within each piece`() {
        val steps = assertNotNull(StudioMarker.marking(marking)).steps
        for ((piece, group) in steps.groupBy { it.piece }) {
            val (marks, lines) = group.partition { it.mark != null }
            for (part in listOf(marks, lines)) {
                assertEquals(part.indices.map { it + 1 }, part.map { it.number }, piece)
                assertTrue(part.all { it.count == part.size }, piece)
            }
        }
        val front = steps.first { it.piece == "front" && it.number == 3 }
        assertEquals("Front · Point 3 of 18", front.heading(en, MarkingLanguage.EN))
        assertTrue(front.heading(hi, MarkingLanguage.HI).startsWith("फ़्रंट · कुल 18 में से निशान 3"))
        val line = steps.first { it.piece == "sleeve" && it.mark == null }
        assertEquals("Left sleeve · Line 1 of 4", line.heading(en, MarkingLanguage.EN))
    }

    @Test
    fun `the figures on screen are the distances that are spoken`() {
        fun eighths(count: Int) = TapeDistance(count, TapeUnit.EIGHTH_INCH)
        assertEquals("12⅜", figure(eighths(99)))
        assertEquals("½", figure(eighths(4)))
        assertEquals("0", figure(eighths(0)))
        for (step in assertNotNull(StudioMarker.marking(marking)).steps) {
            val mark = step.mark ?: continue
            assertEquals(mark.at, PointUm(Um(mark.left.count * 3175L), Um(mark.top.count * 3175L)))
        }
    }

    @Test
    fun `volume keys work without focus, a held key counts once and only the guide takes them`() {
        val shapes = assertNotNull(LivePlanning.replay(input, assertNotNull(marking.chosen)))
        assertNotNull(StudioMarker.marking(marking))
        val controls = GuideControls()
        val shown = mutableStateOf<LiveTicket?>(marking)
        val asked = mutableListOf<Int>()
        Robolectric.buildActivity(ComponentActivity::class.java).use { controller ->
            val activity = controller.setup().windowFocusChanged(true).get()
            activity.setContent {
                WorkwearTheme {
                    shown.value?.let { LiveGuide(it, shapes, controls, asked::add) { _, _ -> } }
                }
            }
            fun idle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))

            // The view root's input queue is where a real key arrives; Activity.dispatchKeyEvent skips its first stage.
            fun press(code: Int, repeat: Int = 0) {
                val root = View::class.java.getMethod("getViewRootImpl").invoke(activity.window.decorView)
                val send = root.javaClass.getMethod("dispatchInputEvent", InputEvent::class.java)
                send.invoke(root, KeyEvent(0, 0, KeyEvent.ACTION_DOWN, code, repeat))
                idle()
            }
            idle()
            press(KeyEvent.KEYCODE_VOLUME_DOWN)
            press(KeyEvent.KEYCODE_VOLUME_DOWN, repeat = 1)
            assertEquals(listOf(1), asked)
            press(KeyEvent.KEYCODE_VOLUME_UP)
            assertEquals(1, controls.repeats)

            shown.value = marking.copy(point = assertNotNull(markingStepCount(marking)) - 1)
            idle()
            press(KeyEvent.KEYCODE_VOLUME_DOWN)
            assertEquals(listOf(1), asked, "The last step finishes by a tap, not by a key")

            shown.value = null
            idle()
            press(KeyEvent.KEYCODE_VOLUME_DOWN)
            press(KeyEvent.KEYCODE_VOLUME_UP)
            assertEquals(listOf(1), asked)
            assertEquals(1, controls.repeats)
        }
        // Compose shares one frame clock between tests, so its last frame must not be left waiting.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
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
