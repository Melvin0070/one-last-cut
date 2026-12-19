package com.onelastcut.app

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import java.util.concurrent.TimeUnit

/** Same-process entry point for the non-exported debug preview. No test frameworks or permission bypass. */
class DebugPreviewInstrumentation : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        start()
    }

    override fun onStart() {
        val activity = startActivitySync(
            Intent(targetContext, DebugPreviewActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as DebugPreviewActivity
        val exited = activity.finished.await(5, TimeUnit.MINUTES)
        // A runner timeout must never stand in for the user's Exit or Back action.
        if (!exited) runOnMainSync { activity.finish() }
        finish(
            if (exited) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply {
                val message = if (exited) {
                    "Activity exited. See DebugCameraPreview in logcat for sample status.\n"
                } else {
                    "Timed out waiting for activity exit.\n"
                }
                putString("stream", message)
            },
        )
    }
}
