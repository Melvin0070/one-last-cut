package com.onelastcut.app

import android.content.res.Configuration
import java.util.Locale
import kotlin.test.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class InferenceBadgeLabelTest {
    @Test
    fun `badge formats delegate milliseconds without converting the recorded value`() {
        val app = RuntimeEnvironment.getApplication()
        val config = Configuration(app.resources.configuration).apply { setLocale(Locale.US) }
        val context = app.createConfigurationContext(config)
        val gpu = context.getString(R.string.log_inference_gpu)

        assertEquals("GPU · 12.75 ms", context.getString(R.string.log_inference_badge, gpu, 12.75))
        assertEquals(
            "GPU · 12.75 ms · load 40.00 ms",
            context.getString(R.string.log_inference_badge_cold, gpu, 12.75, 40.0),
        )
    }
}
