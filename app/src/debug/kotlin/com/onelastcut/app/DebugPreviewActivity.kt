package com.onelastcut.app

import android.Manifest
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
import com.onelastcut.vision.capture.CameraSessionState
import com.onelastcut.vision.capture.CameraXSession
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal class DebugPreviewActivity : ComponentActivity() {
    private val analysis = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var status by mutableStateOf("Preview stopped")
    private var surfaceRequest by mutableStateOf<SurfaceRequest?>(null)
    private var active: PreviewRun? = null
    private var closing: PreviewRun? = null
    internal val finished = CountDownLatch(1)
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        status = if (granted) "Permission granted. Press Start preview." else "Camera permission not granted"
    }
    private val controls = DebugPreviewControls(
        requestPermission = { permission.launch(Manifest.permission.CAMERA) },
        start = ::startPreview,
        stop = ::stopPreview,
        close = analysis::shutdown,
        markUserExit = ::markUserExit,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this) { exitFromScreen() }
        setContent {
            MaterialTheme {
                Scaffold { padding ->
                    Column(Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
                        Text("Debug camera preview")
                        Text(status)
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
        controls.resume()
    }

    override fun onPause() {
        controls.pause()
        super.onPause()
    }

    override fun finish() {
        closing?.cancelObservation()
        controls.exit()
        super.finish()
    }

    private fun exitFromScreen() {
        controls.userExit()
        super.finish()
    }

    private fun markUserExit() {
        val run = active
        if (run?.markExit() == true) {
            closing = run
        } else {
            Log.i(TAG, "exit_without_sample: camera not observed OPEN at exit")
        }
    }

    override fun onDestroy() {
        controls.exit()
        super.onDestroy()
        if (closing == null) finished.countDown()
    }

    private fun hasCameraPermission() = checkSelfPermission(Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED

    private fun startPreview() {
        if (active != null) return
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
                states == null -> failPreview("Rear camera unavailable")
                !hasCameraPermission() -> failPreview("Camera permission not granted")
                states.value?.type != CameraState.Type.CLOSED -> failPreview("Camera not closed. Try again.")
                else -> run.start(states)
            }
        }, mainExecutor)
    }

    private fun failPreview(message: String) {
        stopPreview()
        status = message
        Log.i(TAG, "preview_unavailable: $message")
    }

    private fun stopPreview() {
        val run = active
        active = null
        run?.stop(keepObservation = closing === run)
        surfaceRequest = null
        status = "Preview stopped"
    }

    private inner class PreviewRun {
        private val release = DebugPreviewRelease()
        private var states: LiveData<CameraState>? = null
        private var session: CameraXSession? = null
        private var sessionJob: Job? = null
        private val timeout = Runnable {
            Log.i(TAG, "exit_without_sample: timed out waiting for CameraState.CLOSED")
            finishObservation()
        }
        private val observer = Observer<CameraState> { state ->
            if (closing === this && state.error != null) {
                Log.i(TAG, "exit_without_sample: CameraState error ${state.error?.code}")
                finishObservation()
                return@Observer
            }
            when (state.type) {
                CameraState.Type.OPEN -> {
                    if (state.error != null) return@Observer
                    release.cameraOpened()
                    if (active === this) {
                        status = "Camera OPEN"
                        Log.i(TAG, "camera_open")
                    }
                }
                CameraState.Type.CLOSED -> {
                    val elapsed = release.cameraClosed(SystemClock.elapsedRealtimeNanos())
                    if (closing === this) {
                        if (elapsed == null) {
                            Log.i(TAG, "exit_without_sample: CameraState.CLOSED outside observation window")
                        } else {
                            Log.i(TAG, "camera_closed: exit_to_closed_ns=$elapsed")
                        }
                        finishObservation()
                    }
                }
                else -> Unit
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
                analyze = {},
            )
            this.session = session
            sessionJob = lifecycleScope.launch {
                session.state.collect { state ->
                    if (active === this@PreviewRun && state is CameraSessionState.Failed) {
                        failPreview("Preview unavailable (${state.reason})")
                    }
                }
            }
            session.start()
        }

        fun markExit(): Boolean {
            if (states?.value?.let { it.type == CameraState.Type.OPEN && it.error == null } != true) return false
            if (!release.beginExit(SystemClock.elapsedRealtimeNanos())) return false
            handler.postDelayed(timeout, DebugPreviewRelease.CLOSE_TIMEOUT_MS)
            return true
        }

        fun stop(keepObservation: Boolean) {
            sessionJob?.cancel()
            session?.stop()
            session?.close()
            session = null
            if (!keepObservation) finishObservation()
        }

        fun cancelObservation() {
            Log.i(TAG, "exit_without_sample: observation aborted")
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
