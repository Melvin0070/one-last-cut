package com.onelastcut.app

import android.Manifest
import android.app.Activity
import android.app.Application.ActivityLifecycleCallbacks
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import androidx.lifecycle.lifecycleScope
import com.onelastcut.vision.capture.CameraFailure
import com.onelastcut.vision.capture.CameraSessionState
import com.onelastcut.vision.capture.CameraXSession
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal class DebugPreviewActivity : ComponentActivity() {
    private val analysis = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val trigger by lazy { DebugPreviewTrigger.parse(intent.getStringExtra(DebugPreviewTrigger.KEY))!! }
    private val release by lazy { DebugPreviewRelease(trigger) }
    private var status by mutableStateOf("Preview stopped")
    private var resultStatus by mutableStateOf<String?>(null)
    private var surfaceRequest by mutableStateOf<SurfaceRequest?>(null)
    private var active: PreviewRun? = null
    private var closing: PreviewRun? = null
    private var userLeaving = false
    private var userExited = false
    internal val finished = CountDownLatch(1)
    internal val result: DebugPreviewOutcome
        get() = if (userExited) {
            checkNotNull(release.outcome)
        } else {
            DebugPreviewOutcome.Inconclusive(DebugPreviewReason.ABORTED)
        }
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) reject(DebugPreviewReason.PERMISSION_DENIED)
        status = if (granted) "Permission granted. Press Start preview." else "Camera permission not granted"
    }
    private val controls = DebugPreviewControls(
        requestPermission = { permission.launch(Manifest.permission.CAMERA) },
        start = ::startPreview,
        stop = ::stopPreview,
        close = analysis::shutdown,
        markStop = ::markStop,
    )

    private val pauseCallback = object : ActivityLifecycleCallbacks {
        override fun onActivityPrePaused(activity: Activity) {
            // ComponentActivity can dispatch ON_PAUSE before Activity.onPause, stopping the adapter first.
            if (active != null && !userLeaving) reject(DebugPreviewReason.NOT_USER_LEAVING)
            controls.pause(userLeaving)
            userLeaving = false
        }

        override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
        override fun onActivityStarted(activity: Activity) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        registerActivityLifecycleCallbacks(pauseCallback)
        onBackPressedDispatcher.addCallback(this) { exitFromScreen() }
        setContent {
            MaterialTheme {
                Scaffold { padding ->
                    Column(Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
                        Text("Debug camera preview")
                        Text(if (trigger == DebugPreviewTrigger.PAUSE) "Mode: Home pause" else "Mode: Exit or Back")
                        Text(status)
                        resultStatus?.let { Text(it) }
                        Button(onClick = { controls.pressStart(hasCameraPermission()) }) { Text("Start preview") }
                        Button(onClick = ::exitFromScreen) { Text("Exit preview") }
                        surfaceRequest?.let { request ->
                            CameraXViewfinder(request, Modifier.weight(1f).fillMaxWidth())
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        userLeaving = false
        controls.resume()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        userLeaving = true
    }

    override fun finish() {
        closing?.abort()
        controls.exit()
        super.finish()
    }

    private fun exitFromScreen() {
        userExited = true
        controls.userExit()
        super.finish()
    }

    private fun markStop(actualTrigger: DebugPreviewTrigger) {
        if (closing != null || release.outcome != null) return
        val run = active
        when {
            run == null -> reject(DebugPreviewReason.NO_PREVIEW)
            !hasCameraPermission() -> reject(DebugPreviewReason.PERMISSION_DENIED)
            else -> run.markStop(actualTrigger)
        }
    }

    override fun onDestroy() {
        unregisterActivityLifecycleCallbacks(pauseCallback)
        controls.exit()
        if (!userExited) closing?.abort()
        super.onDestroy()
        if (closing == null) finished.countDown()
    }

    private fun hasCameraPermission() = checkSelfPermission(Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED

    private fun startPreview() {
        if (active != null || closing != null) return
        status = "Starting preview…"
        val run = PreviewRun()
        active = run
        val future = ProcessCameraProvider.getInstance(applicationContext)
        future.addListener({
            if (active !== run) return@addListener
            val states = try {
                future.get().getCameraInfo(CameraSelector.DEFAULT_BACK_CAMERA).cameraState
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: CancellationException) {
                null
            } catch (_: ExecutionException) {
                null
            }
            when {
                states == null -> failPreview(DebugPreviewReason.CAMERA_UNAVAILABLE, "Rear camera unavailable")
                !hasCameraPermission() ->
                    failPreview(DebugPreviewReason.PERMISSION_DENIED, "Camera permission not granted")
                states.value?.let { it.type == CameraState.Type.CLOSED && it.error == null } != true ->
                    failPreview(DebugPreviewReason.CAMERA_UNAVAILABLE, "Camera not initially CLOSED")
                else -> run.start(states)
            }
        }, mainExecutor)
    }

    private fun failPreview(reason: DebugPreviewReason, message: String) {
        reject(reason)
        stopPreview()
        status = message
    }

    private fun stopPreview() {
        val run = active
        active = null
        run?.stop(keepObservation = closing === run)
        release.cameraNotOpen()
        surfaceRequest = null
        status = "Preview stopped"
    }

    private fun reject(reason: DebugPreviewReason) {
        release.reject(reason)?.let(::publish)
    }

    private fun publish(outcome: DebugPreviewOutcome) {
        val stop = trigger.wireValue
        val message = when (outcome) {
            is DebugPreviewOutcome.Sample ->
                "camera_closed: ${stop}_to_closed_ns=${outcome.elapsedNanos} stop=$stop workload=preview"
            is DebugPreviewOutcome.Inconclusive ->
                "${stop}_without_sample: reason=${outcome.reason.wireValue} stop=$stop workload=preview"
        }
        resultStatus = message
        Log.i(TAG, message)
    }

    private inner class PreviewRun {
        private val sawFrame = AtomicBoolean(false)
        private var states: LiveData<CameraState>? = null
        private var session: CameraXSession? = null
        private var sessionJob: Job? = null
        private val timeout = Runnable {
            reject(DebugPreviewReason.CLOSE_TIMEOUT)
            finishObservation()
        }
        private val observer = Observer<CameraState> { state ->
            if (active !== this && closing !== this) return@Observer
            if (state.error != null) {
                if (closing === this) {
                    reject(DebugPreviewReason.CAMERA_ERROR)
                    finishObservation()
                } else if (active === this) {
                    failPreview(DebugPreviewReason.CAMERA_ERROR, "Camera error")
                }
                return@Observer
            }
            when (state.type) {
                CameraState.Type.OPEN -> if (active === this) {
                    release.cameraOpened()
                    showOpenWhenReady()
                } else {
                    reject(DebugPreviewReason.UNEXPECTED_REOPEN)
                    finishObservation()
                }
                CameraState.Type.CLOSED -> {
                    release.cameraClosed(SystemClock.elapsedRealtimeNanos())?.let(::publish)
                    if (closing === this) finishObservation()
                    if (active === this && status == "Camera OPEN") status = "Camera not OPEN"
                }
                else -> if (active === this) {
                    release.cameraNotOpen()
                    if (status == "Camera OPEN") status = "Camera not OPEN"
                }
            }
        }

        fun start(states: LiveData<CameraState>) {
            this.states = states
            states.observeForever(observer)
            val session = CameraXSession(
                applicationContext,
                this@DebugPreviewActivity,
                Preview.SurfaceProvider { request ->
                    if (active === this) surfaceRequest = request else request.willNotProvideSurface()
                },
                analysis,
                analyze = {
                    if (sawFrame.compareAndSet(false, true)) mainExecutor.execute { showOpenWhenReady() }
                },
            )
            this.session = session
            sessionJob = lifecycleScope.launch {
                session.state.collect { state ->
                    if (active === this@PreviewRun && state is CameraSessionState.Failed) {
                        val reason = if (state.reason == CameraFailure.PERMISSION) {
                            DebugPreviewReason.PERMISSION_DENIED
                        } else {
                            DebugPreviewReason.CAMERA_ERROR
                        }
                        failPreview(reason, "Preview unavailable (${state.reason})")
                    } else if (state == CameraSessionState.Ready) {
                        showOpenWhenReady()
                    }
                }
            }
            session.start()
        }

        private fun readyAndOpen(): Boolean = sawFrame.get() && session?.state?.value == CameraSessionState.Ready &&
            states?.value?.let { it.type == CameraState.Type.OPEN && it.error == null } == true

        private fun showOpenWhenReady() {
            if (active === this && readyAndOpen() && status != "Camera OPEN") {
                status = "Camera OPEN"
                Log.i(TAG, "camera_open")
            }
        }

        fun markStop(actualTrigger: DebugPreviewTrigger) {
            if (release.beginStop(actualTrigger, readyAndOpen(), SystemClock.elapsedRealtimeNanos())) {
                closing = this
                handler.postDelayed(timeout, DebugPreviewRelease.CLOSE_TIMEOUT_MS)
            } else {
                release.outcome?.let(::publish)
            }
        }

        fun stop(keepObservation: Boolean) {
            sessionJob?.cancel()
            session?.close()
            session = null
            if (!keepObservation) finishObservation()
        }

        fun abort() {
            reject(DebugPreviewReason.ABORTED)
            finishObservation()
        }

        private fun finishObservation() {
            handler.removeCallbacks(timeout)
            states?.removeObserver(observer)
            states = null
            if (closing === this) {
                closing = null
                if (isDestroyed) finished.countDown()
            }
        }
    }

    private companion object {
        const val TAG = "DebugCameraPreview"
    }
}
