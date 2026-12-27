package com.onelastcut.app

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import java.time.Duration
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KeepScreenOnTest {
    private fun View.keepsOn(): Boolean = keepScreenOn ||
        (this is ViewGroup && (0 until childCount).any { getChildAt(it).keepsOn() })

    @Test
    fun `only the marking guide keeps the screen on`() = runBlocking<Unit> {
        val input = TapeInput("1800", "1300", sampleSizeM, "6")
        val review = LiveTicket(
            "A", tapeOnly = true, consentAt = 1, input = input,
            options = LivePlanning.solve(input), step = LiveStep.LAYOUT,
        ).select(0)
        val check = assertNotNull(review?.decide(true))
        val marking = check.copy(step = LiveStep.MARK)
        val shapes = assertNotNull(LivePlanning.replay(input, assertNotNull(check.chosen)))
        val shown = mutableStateOf<LiveTicket?>(null)
        Robolectric.buildActivity(ComponentActivity::class.java).use { controller ->
            val activity = controller.setup().get()
            fun show(ticket: LiveTicket?): Boolean {
                shown.value = ticket
                shadowOf(Looper.getMainLooper()).idle()
                return activity.window.decorView.keepsOn()
            }
            activity.setContent {
                WorkwearTheme { shown.value?.let { LiveGuide(it, shapes) { _, _ -> } } }
            }
            assertFalse(show(null))
            assertTrue(show(marking))
            assertTrue(show(marking.copy(point = 1)))
            assertFalse(show(check), "A locked guide must let the screen sleep")
            assertTrue(show(marking))
            assertFalse(show(null), "Leaving the guide must release the screen")
        }
        // Compose shares one frame clock between tests, so its last frame must not be left waiting.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
    }
}
