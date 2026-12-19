package com.onelastcut.app

internal class DebugPreviewControls(
    private val requestPermission: () -> Unit,
    private val start: () -> Unit,
    private val stop: () -> Unit,
    private val close: () -> Unit,
) {
    private var resumed = false
    private var closed = false

    fun resume() {
        resumed = !closed
    }

    fun pressStart(hasPermission: Boolean) {
        if (!resumed) return
        if (hasPermission) start() else requestPermission()
    }

    fun pause() {
        if (!resumed) return
        resumed = false
        stop()
    }

    fun exit() {
        if (closed) return
        closed = true
        resumed = false
        stop()
        close()
    }
}

internal class DebugPreviewRelease {
    private var open = false
    private var exitNanos: Long? = null

    fun cameraOpened() {
        open = true
    }

    fun beginExit(nowNanos: Long): Boolean {
        if (!open || exitNanos != null) return false
        exitNanos = nowNanos
        return true
    }

    fun cameraClosed(nowNanos: Long): Long? {
        open = false
        val exit = exitNanos ?: return null
        exitNanos = null
        return nowNanos - exit
    }
}
