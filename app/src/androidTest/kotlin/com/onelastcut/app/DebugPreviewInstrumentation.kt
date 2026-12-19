package com.onelastcut.app

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import java.util.concurrent.TimeUnit

/** Same-process entry point for the non-exported debug preview. No test frameworks or permission bypass. */
class DebugPreviewInstrumentation : Instrumentation() {
    private var trigger: DebugPreviewTrigger? = null

    override fun onCreate(arguments: Bundle?) {
        trigger = DebugPreviewTrigger.parse(arguments?.getString(DebugPreviewTrigger.KEY))
        start()
    }

    override fun onStart() {
        val mode = trigger
        if (mode == null) {
            finish(
                Activity.RESULT_CANCELED,
                Bundle().apply {
                    putString("olc_sample_status", "inconclusive")
                    putString("olc_workload", "preview")
                    putString("olc_reason", "invalid_trigger")
                    putString("stream", "Specify olc_trigger=exit or olc_trigger=pause.\n")
                },
            )
            return
        }
        val activity = startActivitySync(
            Intent(targetContext, DebugPreviewActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(DebugPreviewTrigger.KEY, mode.wireValue),
        ) as DebugPreviewActivity
        val exited = activity.finished.await(5, TimeUnit.MINUTES)
        // A runner timeout must never stand in for a user stop, even if a previous pause was measured.
        if (!exited) runOnMainSync { activity.finish() }
        val result = if (exited) {
            activity.result
        } else {
            DebugPreviewOutcome.Inconclusive(DebugPreviewReason.RUNNER_TIMEOUT)
        }
        finish(
            if (exited) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply {
                putString(DebugPreviewTrigger.KEY, mode.wireValue)
                putString("olc_workload", "preview")
                when (result) {
                    is DebugPreviewOutcome.Sample -> {
                        putString("olc_sample_status", "sample")
                        putLong("olc_elapsed_ns", result.elapsedNanos)
                    }
                    is DebugPreviewOutcome.Inconclusive -> {
                        putString("olc_sample_status", "inconclusive")
                        putString("olc_reason", result.reason.wireValue)
                    }
                }
                val message = if (exited) "Preview invocation ended.\n" else "Timed out waiting for activity exit.\n"
                putString("stream", message)
            },
        )
    }
}
