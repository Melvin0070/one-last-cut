package com.onelastcut.app

internal class DebugPreviewControls(
    private val requestPermission: () -> Unit,
    private val start: () -> Unit,
    private val stop: () -> Unit,
    private val close: () -> Unit,
    private val markStop: (DebugPreviewTrigger) -> Unit,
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

    fun pause(userLeaving: Boolean) {
        if (!resumed) return
        resumed = false
        if (userLeaving) markStop(DebugPreviewTrigger.PAUSE)
        stop()
    }

    fun exit() {
        if (closed) return
        closed = true
        resumed = false
        stop()
        close()
    }

    fun userExit() {
        if (closed) return
        markStop(DebugPreviewTrigger.EXIT)
        exit()
    }
}

internal enum class DebugPreviewTrigger(val wireValue: String) {
    EXIT("exit"),
    PAUSE("pause"),
    ;

    companion object {
        const val KEY = "olc_trigger"

        fun parse(value: String?): DebugPreviewTrigger? =
            if (value == null) EXIT else entries.firstOrNull { it.wireValue == value }
    }
}

internal enum class DebugPreviewReason {
    NOT_OPEN_PREVIEW,
    WRONG_TRIGGER,
    CAMERA_ERROR,
    CLOSE_TIMEOUT,
    INVALID_CLOSE_TIME,
    UNEXPECTED_REOPEN,
    ABORTED,
    PERMISSION_DENIED,
    CAMERA_UNAVAILABLE,
    NO_PREVIEW,
    NOT_USER_LEAVING,
    RUNNER_TIMEOUT,
    ;

    val wireValue: String get() = name.lowercase()
}

internal sealed interface DebugPreviewOutcome {
    data class Sample(val elapsedNanos: Long) : DebugPreviewOutcome
    data class Inconclusive(val reason: DebugPreviewReason) : DebugPreviewOutcome
}

internal class DebugPreviewRelease(private val expectedTrigger: DebugPreviewTrigger) {
    private var open = false
    private var stopNanos: Long? = null
    var outcome: DebugPreviewOutcome? = null
        private set

    fun cameraOpened() {
        open = true
    }

    fun cameraNotOpen() {
        open = false
    }

    fun beginStop(trigger: DebugPreviewTrigger, previewReadyAndOpen: Boolean, nowNanos: Long): Boolean {
        if (outcome != null || stopNanos != null) return false
        if (trigger != expectedTrigger) {
            reject(DebugPreviewReason.WRONG_TRIGGER)
            return false
        }
        if (!open || !previewReadyAndOpen) {
            reject(DebugPreviewReason.NOT_OPEN_PREVIEW)
            return false
        }
        stopNanos = nowNanos
        return true
    }

    fun cameraClosed(nowNanos: Long): DebugPreviewOutcome? {
        cameraNotOpen()
        val stop = stopNanos ?: return null
        val elapsed = nowNanos - stop
        return if (elapsed in 1..CLOSE_TIMEOUT_NANOS) {
            DebugPreviewOutcome.Sample(elapsed).also {
                outcome = it
                stopNanos = null
            }
        } else {
            reject(DebugPreviewReason.INVALID_CLOSE_TIME)
        }
    }

    fun reject(reason: DebugPreviewReason): DebugPreviewOutcome? {
        if (outcome != null) return null
        stopNanos = null
        return DebugPreviewOutcome.Inconclusive(reason).also { outcome = it }
    }

    companion object {
        const val CLOSE_TIMEOUT_MS = 5_000L
        private const val CLOSE_TIMEOUT_NANOS = CLOSE_TIMEOUT_MS * 1_000_000
    }
}
