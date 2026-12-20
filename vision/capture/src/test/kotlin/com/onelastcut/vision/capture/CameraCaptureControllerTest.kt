package com.onelastcut.vision.capture

import android.Manifest
import android.graphics.ImageFormat
import android.graphics.Rect
import android.os.Looper
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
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
import com.onelastcut.core.model.CaptureConfig
import com.onelastcut.core.model.CaptureId
import com.onelastcut.core.model.CaptureResult
import com.onelastcut.core.model.DistortionCorrection
import com.onelastcut.core.model.FileRef
import com.onelastcut.core.model.Gate
import com.onelastcut.core.model.GateReading
import com.onelastcut.core.model.GateState
import com.onelastcut.core.model.IntrinsicsSource
import com.onelastcut.core.model.PartialDeclaration
import com.onelastcut.core.model.Refused
import com.onelastcut.core.model.SpokenText
import com.onelastcut.core.model.Still
import com.onelastcut.core.model.TableSide
import com.onelastcut.core.model.TagId
import java.nio.ByteBuffer
import java.time.Duration
import java.util.concurrent.Executor
import java.util.concurrent.FutureTask
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
class CameraCaptureControllerTest {
    private val application = RuntimeEnvironment.getApplication()
    private val owner = Owner()
    private val provider = Provider()
    private val future = ProviderFuture(provider).apply { run() }
    private var now = 0L
    private var evidence: GateState? = passing
    private val evaluatedConfigs = mutableListOf<CaptureConfig>()
    private val stored = mutableListOf<Pair<CaptureId, CameraJpeg>>()
    private var storage: (CaptureId) -> StoredStill = { StoredStill.Stored(FileRef("orders/o/still-${it.value}.jpg")) }
    private val gateSource = object : CaptureGateSource {
        override val maxUnobservedNanos = 125_000_000L
        override fun evaluate(frame: ImageProxy, config: CaptureConfig): GateState? {
            evaluatedConfigs += config
            return evidence
        }
    }
    private var ids = 0
    private val controller = CameraCaptureController(
        gateSource,
        { id, jpeg ->
            stored += id to jpeg
            storage(id)
        },
        analysisExecutor = Executor { it.run() },
        storageDispatcher = Dispatchers.Unconfined,
        newCaptureId = { CaptureId("c${++ids}") },
        providerRequest = cameraXProviderRequest({ future }) { it },
        clock = { now },
    )
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    init {
        shadowOf(application).grantPermissions(Manifest.permission.CAMERA)
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
    }

    @Test
    fun `gates flow from the live gate and unavailable evidence reads as not ready`() {
        attach()
        controller.start(CaptureConfig.Full)
        drainMain()
        assertEquals(unknown, current())
        frameAt(0)
        assertEquals(passing, current())
        evidence = null
        frameAt(100)
        assertEquals(unknown, current())
        assertEquals(listOf<CaptureConfig>(CaptureConfig.Full, CaptureConfig.Full), evaluatedConfigs)
    }

    @Test
    fun `automatic shutter returns a stored still with the gates at shutter and releases the camera`() {
        attach()
        val partial = CaptureConfig.Partial(PartialDeclaration(setOf(TableSide.LEFT)))
        controller.start(partial)
        drainMain()
        val result = capture()
        for (ms in listOf(0L, 100L, 200L, 300L, 400L)) frameAt(ms)
        assertTrue(provider.shots.isEmpty())
        assertFalse(result.isCompleted)
        frameAt(500)
        assertEquals(1, provider.shots.size)
        provider.shots.single().deliver(JpegProxy())
        drainMain()
        val still = assertIs<Still>(result.done())
        assertEquals(FileRef("orders/o/still-c1.jpg"), still.imageRef)
        assertEquals(90, still.rotationDegrees)
        assertFalse(still.manualShutter)
        assertEquals(partial.declaration, still.partial)
        assertEquals(CaptureId("c1"), still.meta.captureId)
        assertEquals(4000, still.meta.widthPx)
        assertEquals(3000, still.meta.heightPx)
        assertEquals(passing, still.meta.gatesAtShutter)
        // Nothing reads these from the camera yet; they must not be reported as known.
        assertEquals(DistortionCorrection.UNAVAILABLE, still.meta.distortionCorrection)
        assertEquals(IntrinsicsSource.ASSUMED, still.meta.intrinsicsSource)
        assertNull(still.meta.exposureNanos)
        assertNull(still.meta.iso)
        assertNull(still.meta.focalLengthMm)
        assertEquals(CaptureId("c1"), stored.single().first)
        assertEquals(listOf<Byte>(1, 2, 3, 4), stored.single().second.bytes.toList())
        assertEquals(provider.bound, provider.released.single())
    }

    @Test
    fun `failing gates never shoot and a minute without lock refuses with the timeout advice`() {
        attach()
        evidence = passing.copy(
            readings = passing.readings.map {
                if (it.gate == Gate.GLARE) it.copy(passed = false, refusal = glare) else it
            },
        )
        controller.start(CaptureConfig.Full)
        drainMain()
        val result = capture()
        for (ms in 0L..1_000L step 100) frameAt(ms)
        assertTrue(provider.shots.isEmpty())
        now = 60_000_000_000L
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(60))
        val refused = assertIs<Refused>(result.done())
        assertEquals(SpokenText("capture.gate_timeout"), refused.cause)
        assertEquals(SpokenText("capture.check_lighting_and_six_markers"), refused.action)
        assertTrue(provider.shots.isEmpty())
        assertEquals(provider.bound, provider.released.single())
    }

    @Test
    fun `camera, still and storage failures each return their own refusal`() {
        shadowOf(application).denyPermissions(Manifest.permission.CAMERA)
        attach()
        controller.start(CaptureConfig.Full)
        val denied = capture()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(60))
        assertEquals(CameraFailure.PERMISSION.refusal(), denied.done())
        assertEquals(0, provider.bindCount)

        shadowOf(application).grantPermissions(Manifest.permission.CAMERA)
        val stillFailure = capture()
        drainMain()
        controller.manualShutter()
        provider.shots.single().fail()
        drainMain()
        assertEquals(CameraFailure.STILL.refusal(), stillFailure.done())

        val full = Refused(SpokenText("storage.full"), SpokenText("storage.free_space"))
        storage = { StoredStill.Failed(full) }
        val storageFailure = capture()
        drainMain()
        controller.manualShutter()
        provider.shots.last().deliver(JpegProxy())
        drainMain()
        assertEquals(full, storageFailure.done())
        assertEquals(provider.bindCount, provider.released.size)
    }

    @Test
    fun `stop releases the camera at once and a later capture refuses instead of hanging`() {
        attach()
        controller.start(CaptureConfig.Full)
        drainMain()
        val pending = capture()
        assertEquals(1, provider.bindCount)
        controller.stop()
        // T-403: release happens inside stop(), before any queued main-thread work runs.
        assertEquals(provider.bound, provider.released.single())
        assertEquals(CameraFailure.CANCELLED.refusal(), pending.done())
        assertEquals(unknown, current())
        val later = capture()
        assertEquals(CameraFailure.NOT_READY.refusal(), later.done())
        frameAt(0)
        drainMain()
        assertEquals(1, provider.bindCount)
    }

    @Test
    fun `start after stop binds again and a manual shutter is marked as manual`() {
        attach()
        controller.start(CaptureConfig.Full)
        drainMain()
        controller.stop()
        controller.start(CaptureConfig.CloseRange)
        drainMain()
        assertEquals(2, provider.bindCount)
        evidence = null
        frameAt(0)
        val result = capture()
        controller.manualShutter()
        provider.shots.single().deliver(JpegProxy())
        drainMain()
        val still = assertIs<Still>(result.done())
        assertTrue(still.manualShutter)
        assertNull(still.partial)
        assertEquals(unknown, still.meta.gatesAtShutter)
        assertEquals(listOf<CaptureConfig>(CaptureConfig.CloseRange), evaluatedConfigs)
    }

    @Test
    fun `cancelling a capture releases the binding and the next capture binds again`() {
        attach()
        controller.start(CaptureConfig.Full)
        drainMain()
        val cancelled = capture()
        cancelled.cancel()
        drainMain()
        assertEquals(provider.bound, provider.released.single())
        val next = capture()
        drainMain()
        assertEquals(2, provider.bindCount)
        controller.manualShutter()
        provider.shots.single().deliver(JpegProxy())
        drainMain()
        assertIs<Still>(next.done())
    }

    @Test
    fun `leaving the screen cancels the capture and releases the camera, and no screen means not ready`() {
        controller.start(CaptureConfig.Full)
        assertEquals(CameraFailure.NOT_READY.refusal(), capture().done())
        val attachment = attach()
        drainMain()
        val paused = capture()
        owner.lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        assertEquals(provider.bound, provider.released.single())
        assertEquals(CameraFailure.CANCELLED.refusal(), paused.done())
        assertEquals(CameraFailure.NOT_READY.refusal(), capture().done())
        owner.lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        drainMain()
        assertEquals(2, provider.bindCount)
        val detached = capture()
        attachment.close()
        assertEquals(2, provider.released.size)
        assertEquals(CameraFailure.CANCELLED.refusal(), detached.done())
        assertEquals(CameraFailure.NOT_READY.refusal(), capture().done())
    }

    @Test
    fun `camera failure refusals resolve to their messages`() {
        for (failure in CameraFailure.entries) {
            val refusal = failure.refusal()
            assertEquals(failure.captureMessage().causeRes, captureTextResource(refusal.cause.textKey))
            assertEquals(failure.captureMessage().actionRes, captureTextResource(refusal.action.textKey))
        }
    }

    private fun attach() = controller.attach(CaptureScreen(application, owner, Preview.SurfaceProvider {}))

    private fun capture(): Deferred<CaptureResult> = scope.async { controller.capture() }

    private fun current() = runBlocking { controller.gates.first() }

    private fun frameAt(ms: Long) {
        now = ms * 1_000_000
        val analysis = provider.bound.filterIsInstance<ImageAnalysis>().single()
        val analyzer = ImageAnalysis::class.java.getDeclaredField("mSubscribedAnalyzer").run {
            isAccessible = true
            get(analysis) as ImageAnalysis.Analyzer?
        } ?: return
        analyzer.analyze(JpegProxy())
        drainMain()
    }

    private fun Deferred<CaptureResult>.done(): CaptureResult {
        assertTrue(isCompleted, "capture() is still suspended")
        return runBlocking { await() }
    }

    private class Owner : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }

    private class Provider : CameraXBridge {
        override val isConcurrentCameraModeOn = false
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
            bindCount++
            bound = useCases.toList()
            return MutableLiveData()
        }

        override fun unbind(vararg useCases: UseCase) {
            released += useCases.toList()
        }

        override fun takePicture(
            still: ImageCapture,
            executor: Executor,
            callback: ImageCapture.OnImageCapturedCallback,
        ) {
            shots += Shot(executor, callback)
        }
    }

    private class Shot(private val executor: Executor, private val callback: ImageCapture.OnImageCapturedCallback) {
        fun deliver(frame: ImageProxy) = executor.execute { callback.onCaptureSuccess(frame) }
        fun fail() = executor.execute {
            callback.onError(ImageCaptureException(ImageCapture.ERROR_CAPTURE_FAILED, "synthetic", null))
        }
    }

    private class JpegProxy : ImageProxy {
        private val data = ByteBuffer.allocateDirect(8).put(byteArrayOf(1, 2, 3, 4)).apply {
            limit(4)
            position(2)
        }
        private val plane = object : ImageProxy.PlaneProxy {
            override val buffer get() = data
            override val pixelStride = 1
            override val rowStride = 0
        }

        override fun close() = Unit
        override val format = ImageFormat.JPEG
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

    private class ProviderFuture(provider: CameraXBridge) :
        FutureTask<CameraXBridge>({ provider }), ListenableFuture<CameraXBridge> {
        override fun addListener(listener: Runnable, executor: Executor) {
            check(isDone)
            executor.execute(listener)
        }
    }

    private companion object {
        val passing = GateState(
            Gate.entries.map { GateReading(it, 1.0, 1.0, passed = it != Gate.TILT) },
            setOf(TagId(0), TagId(1), TagId(2), TagId(3), TagId(4), TagId(5)),
            ready = true,
        )
        val unknown = GateState(emptyList(), emptySet(), ready = false)
        val glare = Refused(SpokenText("capture.glare_cause"), SpokenText("capture.glare_action"))

        fun drainMain() = shadowOf(Looper.getMainLooper()).idle()
    }
}
