package com.onelastcut.vision.capture

import android.Manifest
import android.graphics.ImageFormat
import android.graphics.Rect
import android.os.Looper
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageInfo
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCase
import androidx.camera.core.impl.utils.ExifData
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.MutableLiveData
import com.google.common.util.concurrent.ListenableFuture
import com.onelastcut.core.model.Gate
import com.onelastcut.core.model.GateReading
import com.onelastcut.core.model.GateState
import java.nio.ByteBuffer
import java.util.concurrent.Executor
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
class CameraXSessionTest {
    @Test
    fun `permission is checked again on main after the provider finishes off main`() = withSession { session ->
        session.start()
        assertEquals(CameraSessionState.Starting, session.state.value)
        completeProviderOffMain()
        assertEquals(CameraSessionState.Starting, session.state.value)
        shadowOf(application).denyPermissions(Manifest.permission.CAMERA)
        drainMain()
        assertEquals(CameraSessionState.Failed(CameraFailure.PERMISSION), session.state.value)
        assertTrue(provider.bound.isEmpty())
    }

    @Test
    fun `pause abandons pending provider without cancelling it and resume requires explicit start`() =
        withSession { session ->
            session.start()
            owner.lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            assertEquals(CameraSessionState.Idle, session.state.value)
            assertFalse(future.isCancelled)
            owner.lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
            completeProviderOffMain()
            drainMain()
            assertEquals(CameraSessionState.Idle, session.state.value)
            assertTrue(provider.bound.isEmpty())

            session.start()
            drainMain()
            assertEquals(CameraSessionState.Ready, session.state.value)
        }

    @Test
    fun `off-main start is rejected and destroy prevents restart`() = withSession { session ->
        offMain { assertFailsWith<IllegalStateException> { session.start() } }
        assertEquals(CameraSessionState.Idle, session.state.value)
        ready(session)
        owner.lifecycle.currentState = Lifecycle.State.DESTROYED
        assertEquals(provider.bound, provider.released.single())
        assertFalse(provider.cameraState.hasObservers())
        session.start()
        drainMain()
        assertEquals(CameraSessionState.Idle, session.state.value)
        assertEquals(1, provider.bindCount)
    }

    @Test
    fun `an explicit shutter copies and closes one JPEG before callback and releases only owned cases`() =
        withSession { session ->
            ready(session)
            val expectedUseCases = listOf(Preview::class, ImageAnalysis::class, ImageCapture::class)
            assertEquals(expectedUseCases, provider.bound.map { it::class })
            assertTrue(provider.shots.isEmpty())
            val frame = JpegProxy()
            val outcomes = mutableListOf<CameraOutcome<CameraJpeg>>()
            session.takePicture {
                assertEquals(1, frame.closes)
                assertEquals(provider.bound, provider.released.single())
                assertFalse(provider.cameraState.hasObservers())
                outcomes += it
            }
            session.takePicture { assertEquals(CameraOutcome.Failed(CameraFailure.BUSY), it) }
            val shot = provider.shots.single()
            assertTrue(shot.still in provider.bound)
            offMain { shot.deliver(frame) }
            assertEquals(0, frame.closes)
            drainMain()

            val jpeg = assertIs<CameraOutcome.Available<CameraJpeg>>(outcomes.single()).value
            assertContentEquals(byteArrayOf(1, 2, 3, 4), jpeg.bytes)
            assertEquals(2, frame.buffer.position())
            assertEquals(4, frame.buffer.limit())
            assertEquals(listOf(4000, 3000, 90), listOf(jpeg.widthPx, jpeg.heightPx, jpeg.rotationDegrees))
            assertEquals(1234L, jpeg.proxyTimestampNanos)
            assertEquals(CameraSessionState.Idle, session.state.value)
        }

    @Test
    fun `pause releases the bound cases and closes a late still without publishing it`() = withSession { session ->
        ready(session)
        val outcomes = mutableListOf<CameraOutcome<CameraJpeg>>()
        session.takePicture { outcomes += it }
        val oldShot = provider.shots.single()
        val oldCameraState = provider.cameraState
        oldCameraState.value = CameraState.create(
            CameraState.Type.OPEN,
            CameraState.StateError.create(CameraState.ERROR_CAMERA_FATAL_ERROR),
        )
        assertEquals(CameraSessionState.Capturing, session.state.value)
        owner.lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        assertEquals(provider.bound, provider.released.single())
        assertEquals(CameraOutcome.Failed(CameraFailure.CANCELLED), outcomes.single())
        assertFalse(oldCameraState.hasObservers())

        owner.lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        session.start()
        drainMain()
        val lateFrame = JpegProxy()
        oldShot.deliver(lateFrame)
        drainMain()
        assertEquals(1, lateFrame.closes)
        assertEquals(CameraOutcome.Failed(CameraFailure.CANCELLED), outcomes.single())
        assertEquals(CameraSessionState.Ready, session.state.value)
        assertEquals(1, provider.released.size)
    }

    @Test
    fun `non JPEG is refused and closed before the failure is delivered`() = withSession { session ->
        ready(session)
        val outcomes = mutableListOf<CameraOutcome<CameraJpeg>>()
        val frame = JpegProxy(ImageFormat.YUV_420_888)
        session.takePicture {
            assertEquals(1, frame.closes)
            outcomes += it
        }
        provider.shots.single().deliver(frame)
        drainMain()
        assertEquals(CameraOutcome.Failed(CameraFailure.STILL), outcomes.single())
        assertEquals(CameraSessionState.Failed(CameraFailure.STILL), session.state.value)
        assertEquals(provider.bound, provider.released.single())
    }

    @Test
    fun `empty JPEG is refused and closed before callback`() = refusesJpegSize(0)

    @Test
    fun `oversized JPEG is refused and closed before callback`() = refusesJpegSize(24 * 1024 * 1024 + 1)

    @Test
    fun `live evaluated analysis triggers one CameraX shutter at 500ms and pause discards pending results`() {
        val fixture = Fixture()
        shadowOf(fixture.application).grantPermissions(Manifest.permission.CAMERA)
        fixture.owner.lifecycle.currentState = Lifecycle.State.RESUMED
        var now = 0L
        var evaluations = 0
        val frames = mutableListOf<Runnable>()
        val facts = GateState(
            Gate.entries.map { GateReading(it, 1.0, 1.0, it != Gate.TILT) }, emptySet(), true,
        )
        CameraXLiveSession(
            fixture.application, fixture.owner, Preview.SurfaceProvider {}, Executor { frames += it },
            evaluate = {
                evaluations++
                facts
            },
            maxUnobservedNanos = 125_000_000L,
            onState = {},
            onCapture = { _, _ -> },
            onTimeout = { error("Unexpected timeout") },
            providerRequest = cameraXProviderRequest({ fixture.future }) { it },
            clock = { now },
        ).use { session ->
            session.start()
            fixture.completeProviderOffMain()
            drainMain()
            val analysis = fixture.provider.bound[1] as ImageAnalysis
            val analyzer = ImageAnalysis::class.java.getDeclaredField("mSubscribedAnalyzer").run {
                isAccessible = true
                get(analysis) as ImageAnalysis.Analyzer
            }
            for (time in listOf(0L, 100L, 200L, 300L, 400L)) {
                now = time * 1_000_000
                analyzer.analyze(JpegProxy())
                drainMain()
                assertTrue(fixture.provider.shots.isEmpty())
            }
            now = 500_000_000
            analyzer.analyze(JpegProxy())
            drainMain()
            assertEquals(1, fixture.provider.shots.size)
            assertEquals(6, evaluations)
            session.takePicture()
            assertEquals(1, fixture.provider.shots.size)
            fixture.owner.lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            analyzer.analyze(JpegProxy())
            drainMain()
            assertEquals(1, fixture.provider.shots.size)
            assertEquals(6, evaluations)
        }
    }

    @Test
    fun `a slow judge is given only the newest frame, and a longer interval gives it fewer`() {
        val fixture = Fixture()
        shadowOf(fixture.application).grantPermissions(Manifest.permission.CAMERA)
        fixture.owner.lifecycle.currentState = Lifecycle.State.RESUMED
        var now = 0L
        var interval = FRAME_INTERVAL_NANOS
        var judged = 0
        val request = cameraXProviderRequest({ fixture.future }) { it }
        CameraXSession(
            fixture.application, fixture.owner, Preview.SurfaceProvider {}, Executor {}, { judged++ }, request,
            clock = { now }, frameIntervalNanos = { interval },
        ).use { session ->
            fixture.ready(session)
            val analysis = fixture.provider.bound[1] as ImageAnalysis
            assertEquals(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST, analysis.backpressureStrategy)
            val analyzer = ImageAnalysis::class.java.getDeclaredField("mSubscribedAnalyzer").run {
                isAccessible = true
                get(analysis) as ImageAnalysis.Analyzer
            }

            // Two seconds of a camera that gives 30 frames a second.
            fun twoSeconds(): Int {
                val before = judged
                repeat(60) {
                    now += 33_400_000
                    val frame = JpegProxy()
                    analyzer.analyze(frame)
                    assertEquals(1, frame.closes)
                }
                return judged - before
            }
            assertEquals(30, twoSeconds())
            interval = 2 * FRAME_INTERVAL_NANOS
            assertEquals(15, twoSeconds())
            interval = 3 * FRAME_INTERVAL_NANOS
            assertEquals(10, twoSeconds())
            interval = FRAME_INTERVAL_NANOS
            assertEquals(30, twoSeconds())
        }
    }

    private fun refusesJpegSize(size: Int) = withSession { session ->
        ready(session)
        val frame = JpegProxy(buffer = ByteBuffer.allocate(size))
        val outcomes = mutableListOf<CameraOutcome<CameraJpeg>>()
        session.takePicture {
            assertEquals(1, frame.closes)
            outcomes += it
        }
        provider.shots.single().deliver(frame)
        drainMain()
        assertEquals(CameraOutcome.Failed(CameraFailure.STILL), outcomes.single())
        assertEquals(CameraSessionState.Failed(CameraFailure.STILL), session.state.value)
        assertEquals(provider.bound, provider.released.single())
    }

    private class Owner : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }

    private class Provider(private val lifecycleOwner: LifecycleOwner) : CameraXBridge {
        override val isConcurrentCameraModeOn = false
        lateinit var cameraState: MutableLiveData<CameraState>
            private set
        var bound = emptyList<UseCase>()
        var bindCount = 0
            private set
        val released = mutableListOf<List<UseCase>>()
        val shots = mutableListOf<Shot>()

        override fun bind(
            owner: LifecycleOwner,
            selector: CameraSelector,
            vararg useCases: UseCase,
        ): MutableLiveData<CameraState> {
            assertEquals(Looper.getMainLooper(), Looper.myLooper())
            assertTrue(owner === lifecycleOwner)
            assertTrue(selector === CameraSelector.DEFAULT_BACK_CAMERA)
            bindCount++
            bound = useCases.toList()
            cameraState = MutableLiveData()
            return cameraState
        }

        override fun unbind(vararg useCases: UseCase) {
            assertEquals(Looper.getMainLooper(), Looper.myLooper())
            released += useCases.toList()
        }

        override fun takePicture(
            still: ImageCapture,
            executor: Executor,
            callback: ImageCapture.OnImageCapturedCallback,
        ) {
            shots += Shot(still, executor, callback)
        }
    }

    private class Shot(
        val still: ImageCapture,
        private val executor: Executor,
        private val callback: ImageCapture.OnImageCapturedCallback,
    ) {
        fun deliver(frame: ImageProxy) = executor.execute { callback.onCaptureSuccess(frame) }
    }

    private class JpegProxy(
        override val format: Int = ImageFormat.JPEG,
        val buffer: ByteBuffer = ByteBuffer.allocateDirect(8).put(byteArrayOf(1, 2, 3, 4)).apply {
            limit(4)
            position(2)
        },
    ) : ImageProxy {
        var closes = 0
        private val plane = object : ImageProxy.PlaneProxy {
            override val buffer get() = this@JpegProxy.buffer
            override val pixelStride = 1
            override val rowStride = 0
        }

        override fun close() {
            closes++
            assertEquals(Looper.getMainLooper(), Looper.myLooper())
            if (buffer.limit() > 0) buffer.put(0, 0)
        }

        override val cropRect get() = Rect(0, 0, width, height)
        override fun setCropRect(rect: Rect?) = error("Unexpected crop change")
        override fun getImage() = null
        override val width = 4000
        override val height = 3000
        override fun getPlanes(): Array<ImageProxy.PlaneProxy> = arrayOf(plane)
        override fun getImageInfo(): ImageInfo = object : ImageInfo {
            override fun getTimestamp() = 1234L
            override fun getRotationDegrees() = 90
            override fun getTagBundle() = error("Unexpected tags read")
            override fun populateExifData(builder: ExifData.Builder) = error("Unexpected EXIF read")
        }
    }

    private class Fixture {
        val application = RuntimeEnvironment.getApplication()
        val owner = Owner()
        val provider = Provider(owner)
        val future = ProviderFuture(provider)

        fun completeProviderOffMain() = offMain { future.run() }

        fun ready(session: CameraXSession) {
            session.start()
            completeProviderOffMain()
            drainMain()
            assertEquals(CameraSessionState.Ready, session.state.value)
        }
    }

    private class ProviderFuture(provider: CameraXBridge) :
        FutureTask<CameraXBridge>({ provider }), ListenableFuture<CameraXBridge> {
        private val listeners = mutableListOf<() -> Unit>()

        @Synchronized
        override fun addListener(listener: Runnable, executor: Executor) {
            if (isDone) executor.execute(listener) else listeners += { executor.execute(listener) }
        }

        @Synchronized
        override fun done() {
            listeners.forEach { it() }
            listeners.clear()
        }
    }

    private fun withSession(test: Fixture.(CameraXSession) -> Unit) {
        val fixture = Fixture()
        shadowOf(fixture.application).grantPermissions(Manifest.permission.CAMERA)
        fixture.owner.lifecycle.currentState = Lifecycle.State.RESUMED
        val request = cameraXProviderRequest({ fixture.future }) { it }
        CameraXSession(fixture.application, fixture.owner, Preview.SurfaceProvider {}, Executor {}, {}, request)
            .use { fixture.test(it) }
    }

    private companion object {
        fun drainMain() = shadowOf(Looper.getMainLooper()).idle()

        fun offMain(action: () -> Unit) {
            val task = FutureTask(action)
            Thread(task).start()
            task.get(5, TimeUnit.SECONDS)
        }
    }
}
