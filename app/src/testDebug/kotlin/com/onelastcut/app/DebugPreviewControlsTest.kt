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
        markStop = { calls += it.name },
    )

    @Test
    fun `grant and resume never start preview without another explicit press`() {
        controls.resume()
        controls.pressStart(hasPermission = false)
        controls.pause(userLeaving = false)
        controls.resume()
        assertEquals(listOf("permission", "stop"), calls)
        controls.pressStart(hasPermission = true)
        assertEquals(listOf("permission", "stop", "start"), calls)
    }

    @Test
    fun `pause stops and blocks a late press until resumed`() {
        controls.resume()
        controls.pressStart(hasPermission = true)
        controls.pause(userLeaving = false)
        controls.pressStart(hasPermission = true)
        controls.resume()
        assertEquals(listOf("start", "stop"), calls)
        controls.pressStart(hasPermission = true)
        assertEquals(listOf("start", "stop", "start"), calls)
    }

    @Test
    fun `user leaving marks pause before stop and never restarts on resume`() {
        controls.resume()
        controls.pressStart(hasPermission = true)
        controls.pause(userLeaving = true)
        controls.pause(userLeaving = true)
        controls.resume()
        assertEquals(listOf("start", "PAUSE", "stop"), calls)
    }

    @Test
    fun `visible exit stops before closing and permanently blocks starts`() {
        controls.resume()
        controls.pressStart(hasPermission = true)
        controls.userExit()
        controls.pause(userLeaving = false)
        controls.exit()
        controls.resume()
        controls.pressStart(hasPermission = true)
        assertEquals(listOf("start", "EXIT", "stop", "close"), calls)
    }

    @Test
    fun `only user exit marks the observation before teardown`() {
        controls.resume()
        controls.exit()
        controls.userExit()
        assertEquals(listOf("stop", "close"), calls)
    }
}
