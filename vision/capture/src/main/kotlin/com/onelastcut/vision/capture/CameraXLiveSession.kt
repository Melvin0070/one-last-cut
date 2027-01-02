package com.onelastcut.vision.capture

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.onelastcut.core.model.GateState
import com.onelastcut.core.model.Refused
import java.util.concurrent.Executor

/**
 * Opt-in live wiring, not a pixel evaluator or CaptureController. Call on main, start only while resumed,
 * and stop on navigation away. The evaluator borrows each analysis frame synchronously on the serial
 * analysis executor; return null for unavailable evidence, never optimistic placeholder facts.
 *
 * Supply a justified maximum observation gap on the elapsedRealtimeNanos clock. Timing starts at
 * processed-frame admission, not ImageInfo's sensor timestamp. Results still need storage and audit;
 * onCapture's Boolean must be carried as manualShutter. This class neither saves nor certifies a still.
 */
class CameraXLiveSession internal constructor(
    private val context: Context,
    private val owner: LifecycleOwner,
    private val surfaceProvider: Preview.SurfaceProvider,
    private val analysisExecutor: Executor,
    evaluate: (ImageProxy) -> GateState?,
    maxUnobservedNanos: Long,
    onState: (GateState?) -> Unit,
    private val onCapture: (manualShutter: Boolean, result: CameraOutcome<CameraJpeg>) -> Unit,
    private val onTimeout: (Refused) -> Unit,
    private val providerRequest: CameraXProviderRequest?,
    private val clock: () -> Long,
    private val onFailed: (CameraFailure) -> Unit = {},
    private val onOptics: (CameraOptics?) -> Unit = {},
    private val frameIntervalNanos: () -> Long = { FRAME_INTERVAL_NANOS },
) : AutoCloseable {
    constructor(
        context: Context,
        owner: LifecycleOwner,
        surfaceProvider: Preview.SurfaceProvider,
        analysisExecutor: Executor,
        evaluate: (ImageProxy) -> GateState?,
        maxUnobservedNanos: Long,
        onState: (GateState?) -> Unit,
        onCapture: (manualShutter: Boolean, result: CameraOutcome<CameraJpeg>) -> Unit,
        onTimeout: (Refused) -> Unit,
        onFailed: (CameraFailure) -> Unit = {},
        onOptics: (CameraOptics?) -> Unit = {},
        frameIntervalNanos: () -> Long = { FRAME_INTERVAL_NANOS },
    ) : this(
        context, owner, surfaceProvider, analysisExecutor, evaluate, maxUnobservedNanos,
        onState, onCapture, onTimeout, null, SystemClock::elapsedRealtimeNanos, onFailed, onOptics,
        frameIntervalNanos,
    )

    private val handler = Handler(Looper.getMainLooper())
    private var session: CameraXSession? = null
    private var closed = false
    private var running = false
    private val gate = LiveCaptureGate(
        maxUnobservedNanos, evaluate, clock, context.mainExecutor, onState,
    ) { signal ->
        when (signal) {
            TemporalCaptureGateSignal.Automatic -> capture(manual = false)
            is TemporalCaptureGateSignal.TimedOut -> {
                stop()
                onTimeout(signal.refusal)
            }
            else -> Unit
        }
    }
    private val timer = object : Runnable {
        override fun run() {
            if (!running) return
            val failed = session?.state?.value as? CameraSessionState.Failed
            if (failed != null) {
                stop()
                // Without this a waiting owner never learns that permission, binding or the camera failed.
                onFailed(failed.reason)
                return
            }
            gate.tick()
            if (running) handler.postDelayed(this, 50)
        }
    }
    private val observer = LifecycleEventObserver { _, event ->
        when (event) {
            Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> stop()
            Lifecycle.Event.ON_DESTROY -> close()
            else -> Unit
        }
    }

    init {
        checkMain()
        owner.lifecycle.addObserver(observer)
    }

    fun start() {
        checkMain()
        if (closed || running || !owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        session?.close()
        val analyze = gate.start()
        session = CameraXSession(
            context, owner, surfaceProvider, analysisExecutor, analyze,
            providerRequest ?: processCameraProviderRequest, clock, onOptics, frameIntervalNanos,
        )
        running = true
        session?.start()
        handler.postDelayed(timer, 50)
    }

    /** False when the camera is not ready for a photo; onCapture is then not called. */
    fun takePicture(): Boolean {
        checkMain()
        if (session?.state?.value != CameraSessionState.Ready || !gate.manual()) return false
        capture(manual = true)
        return true
    }

    fun focus(xShare: Float, yShare: Float) {
        checkMain()
        session?.focus(xShare, yShare)
    }

    private fun capture(manual: Boolean) {
        if (!running || session?.state?.value != CameraSessionState.Ready) return
        running = false
        handler.removeCallbacks(timer)
        session?.takePicture { onCapture(manual, it) }
    }

    fun stop() {
        checkMain()
        running = false
        gate.stop()
        handler.removeCallbacks(timer)
        session?.stop()
    }

    override fun close() {
        checkMain()
        if (closed) return
        closed = true
        stop()
        owner.lifecycle.removeObserver(observer)
        session?.close()
    }

    private fun checkMain() = check(Looper.myLooper() == Looper.getMainLooper()) {
        "CameraXLiveSession requires the main thread"
    }
}
