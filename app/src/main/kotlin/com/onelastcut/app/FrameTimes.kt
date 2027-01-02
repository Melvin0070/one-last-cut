package com.onelastcut.app

import android.app.Activity
import android.os.Handler
import android.os.HandlerThread
import android.view.FrameMetrics
import android.view.Window

internal data class FrameSummary(
    val frames: Int,
    val late: Int,
    val medianMs: Double,
    val p90Ms: Double,
    val p99Ms: Double,
)

/** Times of the newest [size] frames. A frame is late when it missed the deadline the system gave it. */
internal class FrameTimes(private val size: Int = 2_000) {
    private val took = LongArray(size)
    private val missed = BooleanArray(size)
    private var count = 0

    @Synchronized
    fun add(nanos: Long, deadlineNanos: Long) {
        took[count % size] = nanos
        missed[count % size] = nanos > deadlineNanos
        count++
    }

    @Synchronized
    fun summary(): FrameSummary? {
        if (count == 0) return null
        val kept = minOf(count, size)
        val sorted = took.take(kept).sorted()
        fun ms(share: Int) = sorted.percentile(share) / 1e6
        return FrameSummary(kept, missed.take(kept).count { it }, ms(50), ms(90), ms(99))
    }
}

/** Feeds [times] from the platform's own frame metrics. Needs no library, and nothing runs while no frame is drawn. */
internal fun watchFrames(activity: Activity, times: FrameTimes): AutoCloseable {
    val thread = HandlerThread("frame-times").apply { start() }
    val listener = Window.OnFrameMetricsAvailableListener { _, frame, _ ->
        // The first frame of a window includes building it, which says nothing about how it scrolls.
        if (frame.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 0L) {
            times.add(frame.getMetric(FrameMetrics.TOTAL_DURATION), frame.getMetric(FrameMetrics.DEADLINE))
        }
    }
    activity.window.addOnFrameMetricsAvailableListener(listener, Handler(thread.looper))
    return AutoCloseable {
        activity.window.removeOnFrameMetricsAvailableListener(listener)
        thread.quit()
    }
}
