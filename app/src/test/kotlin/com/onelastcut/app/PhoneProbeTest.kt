package com.onelastcut.app

import android.content.Context
import com.onelastcut.core.model.Backend
import kotlin.test.assertContains
import kotlin.test.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class PhoneProbeTest {
    @Test
    fun `export includes each section even when platform facts are unavailable`() {
        val probe = PhoneProbe(
            "M", "X", "unknown", "15", null, null, null, Backend.entries,
            VoiceProbe.VoiceListUnavailable, internetPermission = false,
        )
        val text = PhoneProbeText.export(probe)
        listOf(
            "SoC: unknown", "RAM: unknown", "Page size: unknown", "Cameras:\n  unavailable",
            "ML backend candidates:", "Voices: voice list unavailable", "Internet permission: none",
        ).forEach { assertContains(text, it) }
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
