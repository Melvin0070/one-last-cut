package com.onelastcut.app

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.onelastcut.app.design.OlcColors
import com.onelastcut.app.design.OlcShapes
import com.onelastcut.vision.capture.CameraJpeg
import com.onelastcut.vision.capture.CameraOutcome
import com.onelastcut.vision.capture.CameraSessionState
import com.onelastcut.vision.capture.CameraXSession
import java.util.concurrent.Executors
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun androidx.compose.foundation.layout.ColumnScope.OrderCamera(
    markers: Boolean,
    guide: Int = if (markers) R.string.live_markers else R.string.live_frame,
    onPhoto: (CameraJpeg) -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    fun allowed() = context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var permitted by remember { mutableStateOf(allowed()) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permitted = it }
    val deliver by rememberUpdatedState(onPhoto)
    var session by remember { mutableStateOf<CameraXSession?>(null) }
    var surface by remember { mutableStateOf<SurfaceRequest?>(null) }
    var state by remember { mutableStateOf<CameraSessionState>(CameraSessionState.Idle) }
    var failed by remember { mutableStateOf(false) }
    DisposableEffect(owner, permitted) {
        val executor = Executors.newSingleThreadExecutor()
        val scope = MainScope()
        var active = true
        val camera = if (permitted) {
            CameraXSession(
                context, owner,
                Preview.SurfaceProvider {
                    if (active) surface = it else it.willNotProvideSurface()
                },
                executor, analyze = {},
            )
        } else {
            null
        }
        session = camera
        if (camera != null) scope.launch { camera.state.collect { state = it } }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permitted = allowed()
                if (permitted) camera?.start()
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            active = false
            owner.lifecycle.removeObserver(observer)
            scope.cancel()
            session = null
            camera?.close()
            surface = null
            executor.shutdown()
        }
    }
    // The guided camera gives up after the same time. Without a limit this one runs until someone looks at the phone.
    LaunchedEffect(state) {
        if (state == CameraSessionState.Ready) {
            delay(CAMERA_IDLE)
            session?.stop()
        }
    }
    Text(stringResource(guide))
    if (!permitted) {
        PrimaryAction({ request.launch(Manifest.permission.CAMERA) }) { Text(stringResource(R.string.live_permission)) }
        Text(stringResource(R.string.live_denied))
        return
    }
    Box(
        Modifier.fillMaxWidth().aspectRatio(1.05f).clip(OlcShapes.card).background(OlcColors.Ink),
        contentAlignment = Alignment.Center,
    ) {
        surface?.let { CameraXViewfinder(it, Modifier.matchParentSize()) }
        if (state != CameraSessionState.Ready) {
            Text(
                when (state) {
                    CameraSessionState.Capturing -> stringResource(R.string.live_taking)
                    is CameraSessionState.Failed -> stringResource(R.string.live_unavailable)
                    CameraSessionState.Idle -> stringResource(R.string.live_stopped)
                    else -> stringResource(R.string.live_opening)
                },
                color = Color.White,
            )
        }
    }
    if (failed || state is CameraSessionState.Failed || state == CameraSessionState.Idle) {
        SecondaryAction({
            failed = false
            session?.start()
        }) { Text(stringResource(R.string.live_restart)) }
    } else {
        PrimaryAction({
            val current = session
            current?.takePicture { outcome ->
                if (current === session && owner.lifecycle.currentState == Lifecycle.State.RESUMED) {
                    when (outcome) {
                        is CameraOutcome.Available -> deliver(outcome.value)
                        is CameraOutcome.Failed -> failed = true
                    }
                }
            }
        }, enabled = state == CameraSessionState.Ready) { Text(stringResource(R.string.live_take)) }
    }
}

private val CAMERA_IDLE = 60.seconds
