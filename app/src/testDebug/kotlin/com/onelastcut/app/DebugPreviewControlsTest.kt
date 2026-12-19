package com.onelastcut.app

import kotlin.test.Test
import kotlin.test.assertEquals

class DebugPreviewControlsTest {
    private val calls = mutableListOf<String>()
    private val controls = DebugPreviewControls(
        requestPermission = { calls += "permission" },
        start = { calls += "start" },
        stop = { calls += "stop" },
        close = { calls += "close" },
    )

    @Test
    fun `grant and resume never start preview without another explicit press`() {
        controls.resume()
        controls.pressStart(hasPermission = false)
        controls.pause()
        controls.resume()
        assertEquals(listOf("permission", "stop"), calls)
        controls.pressStart(hasPermission = true)
        assertEquals(listOf("permission", "stop", "start"), calls)
    }

    @Test
    fun `pause stops and blocks a late press until resumed`() {
        controls.resume()
        controls.pressStart(hasPermission = true)
        controls.pause()
        controls.pressStart(hasPermission = true)
        controls.resume()
        assertEquals(listOf("start", "stop"), calls)
        controls.pressStart(hasPermission = true)
        assertEquals(listOf("start", "stop", "start"), calls)
    }

    @Test
    fun `visible exit stops before closing and permanently blocks starts`() {
        controls.resume()
        controls.pressStart(hasPermission = true)
        controls.exit()
        controls.pause()
        controls.exit()
        controls.resume()
        controls.pressStart(hasPermission = true)
        assertEquals(listOf("start", "stop", "close"), calls)
    }
}
