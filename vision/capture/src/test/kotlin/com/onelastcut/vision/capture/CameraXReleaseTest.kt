package com.onelastcut.vision.capture

import android.Manifest
import android.os.Looper
import android.os.SystemClock
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageCapture
import androidx.camera.core.Preview
import androidx.camera.core.UseCase
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.MutableLiveData
import java.time.Duration
import java.util.concurrent.Executor
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowSystemClock

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
class CameraXReleaseTest {
    @Test
    fun `pause unbinds within 200 ms without waiting for queued work`() = releasesOn(Lifecycle.Event.ON_PAUSE)

    @Test
    fun `stop alone unbinds within 200 ms without waiting for queued work`() = releasesOn(Lifecycle.Event.ON_STOP)

    private fun releasesOn(event: Lifecycle.Event) {
        val application = RuntimeEnvironment.getApplication()
        shadowOf(application).grantPermissions(Manifest.permission.CAMERA)
        val owner = Owner()
        val provider = Provider()
        val request = CameraXProviderRequest { _, _, callback -> callback(CameraOutcome.Available(provider)) }
        CameraXSession(application, owner, Preview.SurfaceProvider {}, Executor {}, {}, request).use { session ->
            session.start()
            assertEquals(CameraSessionState.Ready, session.state.value)
            val leftScreenAt = SystemClock.elapsedRealtime()
            owner.dispatch(event)

            // No looper drain: release must finish in the lifecycle callback, even with a slow provider.
            assertEquals(listOf(provider.bound), provider.released)
            val elapsedMs = SystemClock.elapsedRealtime() - leftScreenAt
            assertEquals(199L, elapsedMs)
            assertTrue(elapsedMs <= 200L)
            assertEquals(CameraSessionState.Idle, session.state.value)
            assertFalse(provider.cameraState.hasObservers())

            owner.dispatch(Lifecycle.Event.ON_STOP)
            assertEquals(1, provider.released.size)
        }
        assertEquals(1, provider.released.size)
    }

    private class Owner : LifecycleOwner {
        private val observers = mutableListOf<LifecycleObserver>()
        private var state = Lifecycle.State.RESUMED
        override val lifecycle = object : Lifecycle() {
            override val currentState get() = state
            override fun addObserver(observer: LifecycleObserver) {
                observers += observer
            }

            override fun removeObserver(observer: LifecycleObserver) {
                observers -= observer
            }
        }

        fun dispatch(event: Lifecycle.Event) {
            state = event.targetState
            // Isolate each event: LifecycleRegistry would synthesize pause before stop and hide missing stop handling.
            observers.toList().forEach { (it as LifecycleEventObserver).onStateChanged(this, event) }
        }
    }

    private class Provider : CameraXBridge {
        override val isConcurrentCameraModeOn = false
        val cameraState = MutableLiveData<CameraState>()
        var bound = emptyList<UseCase>()
        val released = mutableListOf<List<UseCase>>()

        override fun bind(
            owner: LifecycleOwner,
            selector: CameraSelector,
            vararg useCases: UseCase,
        ): MutableLiveData<CameraState> {
            bound = useCases.toList()
            return cameraState
        }

        override fun unbind(vararg useCases: UseCase) {
            assertEquals(Looper.getMainLooper(), Looper.myLooper())
            ShadowSystemClock.advanceBy(Duration.ofMillis(199))
            released += useCases.toList()
        }

        override fun takePicture(
            still: ImageCapture,
            executor: Executor,
            callback: ImageCapture.OnImageCapturedCallback,
        ) = error("Unexpected shutter")
    }
}
