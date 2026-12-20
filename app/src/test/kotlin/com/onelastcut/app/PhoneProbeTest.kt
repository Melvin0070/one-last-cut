package com.onelastcut.app

import android.content.Context
import com.onelastcut.core.model.Backend
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class PhoneProbeTest {
    @Test
    fun `probe fills every section without opening a camera session`() = runBlocking {
        val probe = PhoneProber(RuntimeEnvironment.getApplication()).probe()
        assertNotNull(probe.pageSizeBytes)
        assertNotNull(probe.cameras)
        assertEquals(Backend.entries, probe.backends)
        assertFalse(probe.internetPermission)
        val text = PhoneProbeText.export(probe)
        listOf("SoC:", "RAM:", "Page size:", "Cameras:", "ML backends:", "Voices", "Internet permission: none")
            .forEach { assertContains(text, it) }
    }

    @Test
    fun `units are formatted for reading and unknowns are said plainly`() {
        assertEquals("4 KiB", PhoneProbeText.pageSize(4096))
        assertEquals("16 KiB", PhoneProbeText.pageSize(16384))
        assertEquals("unknown", PhoneProbeText.pageSize(null))
        assertEquals("8.0 GiB", PhoneProbeText.ram(8L * 1024 * 1024 * 1024))
        assertEquals("unknown", PhoneProbeText.ram(null))
        assertEquals("unknown", PhoneProbeText.soc("", "unknown"))
        assertEquals("QTI SM8650", PhoneProbeText.soc("QTI", "SM8650"))
    }

    @Test
    fun `export says the backend self-test did not run`() {
        val probe = PhoneProbe(
            "M", "X", "S", "15", null, 4096, emptyList(), Backend.entries,
            VoiceProbe.TimedOut, internetPermission = false,
        )
        val text = PhoneProbeText.export(probe)
        assertContains(text, "self-test not run")
        assertContains(text, "engine did not answer")
    }

    @Test
    fun `settings opens the phone check and back returns to settings`() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("probe-nav", Context.MODE_PRIVATE)
        prefs.edit().putBoolean("completed", true).commit()
        val setup = FirstRunViewModel(prefs)
        setup.openSettings()
        setup.openProbe()
        assertEquals(StoryRoute.PROBE, setup.state.value.route)
        setup.back()
        assertEquals(StoryRoute.SETTINGS, setup.state.value.route)
    }
}
