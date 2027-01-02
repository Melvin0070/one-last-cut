package com.onelastcut.vision.capture

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.os.Looper
import android.os.SystemClock
import android.util.Size
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.AspectRatio
import androidx.camera.core.CameraControl
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ExtendableBuilder
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.MeteringPoint
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.UseCase
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import com.google.common.util.concurrent.ListenableFuture
import com.onelastcut.core.model.DistortionCorrection
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

/** The in-memory JPEG and metadata CameraX provides, not a persisted or audited core Still. */
class CameraJpeg internal constructor(
    val bytes: ByteArray,
    val widthPx: Int,
    val heightPx: Int,
    val rotationDegrees: Int,
    /** Raw proxy ImageInfo timestamp, which need not preserve exposure time or support sensor correlation. */
    val proxyTimestampNanos: Long,
) {
    /** What Camera2 reported for the camera and this exposure. Null when the transport could not read it. */
    var optics: StillOptics? = null
        internal set
}

/**
 * Unintegrated camera transport. Create and call on the main thread. The screen owner requests CAMERA permission,
 * starts only when visible and resumed, calls [stop] on navigation away and [close] on disposal. Pause also stops
 * the session. Resume never starts it implicitly. A still request is explicit and ends the session on completion.
 *
 * Supply a serial background executor for analysis. [analyze] borrows the frame for that call only: do not close it,
 * retain it, or retain its planes. Analysis admitted just before stop may enter or finish the callback after stop
 * returns. The screen/controller must discard results from old generations before any UI or measurement publication.
 * The adapter caps the JPEG copy but performs no device memory or storage eligibility checks, measurement,
 * persistence, or GPU work.
 */
class CameraXSession internal constructor(
    context: Context,
    private val owner: LifecycleOwner,
    surfaceProvider: Preview.SurfaceProvider,
    analysisExecutor: Executor,
    analyze: (ImageProxy) -> Unit,
    providerRequest: CameraXProviderRequest,
    clock: () -> Long = SystemClock::elapsedRealtimeNanos,
    /** On main, before each bind's first frame. Null when the device does not describe its camera. */
    onOptics: (CameraOptics?) -> Unit = {},
    /** Read at every frame, so a warm phone can be given less to judge while the camera runs. */
    frameIntervalNanos: () -> Long = { FRAME_INTERVAL_NANOS },
) : AutoCloseable {
    constructor(
        context: Context,
        owner: LifecycleOwner,
        surfaceProvider: Preview.SurfaceProvider,
        analysisExecutor: Executor,
        analyze: (ImageProxy) -> Unit,
    ) : this(context, owner, surfaceProvider, analysisExecutor, analyze, processCameraProviderRequest)

    private val session =
        CameraSession(
            CameraXBackend(
                context.applicationContext,
                owner,
                surfaceProvider,
                analysisExecutor,
                analyze,
                providerRequest,
                clock,
                onOptics,
                frameIntervalNanos,
            ),
        )
    private var closed = false
    private val lifecycleObserver = LifecycleEventObserver { _, event ->
        when (event) {
            Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> stop()
            Lifecycle.Event.ON_DESTROY -> close()
            else -> Unit
        }
    }

    init {
        checkMainThread()
        owner.lifecycle.addObserver(lifecycleObserver)
    }

    val state get() = session.state

    fun start() {
        checkMainThread()
        if (!closed) session.start()
    }

    fun takePicture(callback: (CameraOutcome<CameraJpeg>) -> Unit) {
        checkMainThread()
        session.takePicture(callback)
    }

    /** Focuses and meters at a point given as a share of the analysis frame, before rotation. */
    fun focus(xShare: Float, yShare: Float) {
        checkMainThread()
        session.focus(xShare, yShare)
    }

    fun stop() {
        checkMainThread()
        session.stop()
    }

    override fun close() {
        checkMainThread()
        if (closed) return
        closed = true
        owner.lifecycle.removeObserver(lifecycleObserver)
        session.stop()
    }
}

internal interface CameraXBridge {
    val isConcurrentCameraModeOn: Boolean
    fun bind(owner: LifecycleOwner, selector: CameraSelector, vararg useCases: UseCase): LiveData<CameraState>
    fun unbind(vararg useCases: UseCase)
    fun takePicture(still: ImageCapture, executor: Executor, callback: ImageCapture.OnImageCapturedCallback)
    fun optics(selector: CameraSelector): CameraOptics? = null
    fun focus(point: MeteringPoint) = Unit
}

internal fun interface CameraXProviderRequest {
    fun request(context: Context, executor: Executor, callback: (CameraOutcome<CameraXBridge>) -> Unit)
}

internal fun <P> cameraXProviderRequest(
    getFuture: (Context) -> ListenableFuture<P>,
    bridge: (P) -> CameraXBridge,
): CameraXProviderRequest = CameraXProviderRequest { context, executor, callback ->
    val future = getFuture(context)
    // The provider future is shared; cancelling a session must not cancel process initialization.
    future.addListener({
        val result = try {
            CameraOutcome.Available(bridge(future.get()))
        } catch (_: CancellationException) {
            CameraOutcome.Failed(CameraFailure.CANCELLED)
        } catch (_: ExecutionException) {
            CameraOutcome.Failed(CameraFailure.PROVIDER)
        }
        callback(result)
    }, executor)
}

internal val processCameraProviderRequest =
    cameraXProviderRequest(ProcessCameraProvider::getInstance, ::ProcessCameraBridge)

private class ProcessCameraBridge(private val provider: ProcessCameraProvider) : CameraXBridge {
    private var control: CameraControl? = null

    override val isConcurrentCameraModeOn get() = provider.isConcurrentCameraModeOn

    override fun optics(selector: CameraSelector): CameraOptics? = try {
        readOptics(provider.getCameraInfo(selector))
    } catch (_: IllegalArgumentException) {
        // No such camera. Binding reports that; the optics are only unknown.
        null
    }

    override fun focus(point: MeteringPoint) {
        control?.startFocusAndMetering(FocusMeteringAction.Builder(point).build())
    }

    @Suppress("MissingPermission") // The backend checks permission immediately before calling this.
    override fun bind(
        owner: LifecycleOwner,
        selector: CameraSelector,
        vararg useCases: UseCase,
    ): LiveData<CameraState> {
        val camera = provider.bindToLifecycle(owner, selector, *useCases)
        control = camera.cameraControl
        return camera.cameraInfo.cameraState
    }

    override fun unbind(vararg useCases: UseCase) = provider.unbind(*useCases)

    override fun takePicture(still: ImageCapture, executor: Executor, callback: ImageCapture.OnImageCapturedCallback) =
        still.takePicture(executor, callback)
}

private class CameraXBackend(
    private val context: Context,
    private val owner: LifecycleOwner,
    private val surfaceProvider: Preview.SurfaceProvider,
    private val analysisExecutor: Executor,
    private val analyze: (ImageProxy) -> Unit,
    private val providerRequest: CameraXProviderRequest,
    private val clock: () -> Long,
    private val onOptics: (CameraOptics?) -> Unit,
    private val frameIntervalNanos: () -> Long,
) : CameraBackend<CameraJpeg> {
    private val main = context.mainExecutor

    override fun request(callback: (CameraOutcome<CameraBinder<CameraJpeg>>) -> Unit) {
        inactiveReason()?.let {
            callback(CameraOutcome.Failed(it))
            return
        }
        providerRequest.request(context, main) { result ->
            callback(
                when (result) {
                    is CameraOutcome.Available -> CameraOutcome.Available(CameraBinder { bind(result.value, it) })
                    is CameraOutcome.Failed -> result
                },
            )
        }
    }

    private fun inactiveReason(): CameraFailure? {
        if (!owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return CameraFailure.NOT_READY
        val granted = context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        return if (granted) null else CameraFailure.PERMISSION
    }

    private fun bind(
        provider: CameraXBridge,
        onError: (CameraFailure) -> Unit,
    ): CameraOutcome<CameraBinding<CameraJpeg>> {
        inactiveReason()?.let { return CameraOutcome.Failed(it) }
        if (provider.isConcurrentCameraModeOn) return CameraOutcome.Failed(CameraFailure.BIND)
        val optics = provider.optics(CameraSelector.DEFAULT_BACK_CAMERA)
        onOptics(optics)
        val facts = optics?.let(::ShotFactsCollector)
        val preview = Preview.Builder().setResolutionSelector(fourByThree().build())
            .correctingDistortion(optics).build()
        val analysis = ImageAnalysis.Builder()
            .setResolutionSelector(
                fourByThree().setResolutionFilter { sizes, _ ->
                    sizes.filter { it == ANALYSIS_SIZE }
                }.build(),
            )
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
            .correctingDistortion(optics)
            .build()
        val still = ImageCapture.Builder()
            .setResolutionSelector(
                fourByThree()
                    .setAllowedResolutionMode(ResolutionSelector.PREFER_HIGHER_RESOLUTION_OVER_CAPTURE_RATE)
                    .setResolutionFilter { sizes, _ -> measurableSizes(sizes) }
                    .build(),
            )
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setOutputFormat(ImageCapture.OUTPUT_FORMAT_JPEG)
            .setJpegQuality(95)
            .setFlashMode(ImageCapture.FLASH_MODE_OFF)
            .correctingDistortion(optics)
            .reportingTo(facts)
            .build()
        val active = AtomicBoolean(true)
        var lastFrameNanos: Long? = null
        preview.setSurfaceProvider(surfaceProvider)
        analysis.setAnalyzer(analysisExecutor) { frame ->
            try {
                val now = clock()
                val last = lastFrameNanos
                if (active.get() && (last == null || now - last >= frameIntervalNanos())) {
                    lastFrameNanos = now
                    analyze(frame)
                }
            } catch (_: Exception) {
                main.execute { if (active.get()) onError(CameraFailure.CAMERA) }
            } finally {
                frame.close()
            }
        }

        fun releaseUseCases() {
            active.set(false)
            analysis.clearAnalyzer()
            preview.setSurfaceProvider(null)
            provider.unbind(preview, analysis, still)
        }

        val cameraState = try {
            provider.bind(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis, still)
        } catch (_: SecurityException) {
            releaseUseCases()
            return CameraOutcome.Failed(CameraFailure.PERMISSION)
        } catch (_: IllegalArgumentException) {
            releaseUseCases()
            return CameraOutcome.Failed(CameraFailure.BIND)
        } catch (_: IllegalStateException) {
            releaseUseCases()
            return CameraOutcome.Failed(CameraFailure.BIND)
        }
        // Always dispatch errors after bind returns, including any state replayed by observeForever.
        val observer = Observer<CameraState> { state ->
            if (state.error != null) main.execute { if (active.get()) onError(CameraFailure.CAMERA) }
        }
        cameraState.observeForever(observer)
        return CameraOutcome.Available(object : CameraBinding<CameraJpeg> {
            override fun takePicture(callback: (CameraOutcome<CameraJpeg>) -> Unit) {
                provider.takePicture(
                    still,
                    main,
                    object : ImageCapture.OnImageCapturedCallback() {
                        override fun onCaptureSuccess(image: ImageProxy) {
                            val result = image.use {
                                if (!active.get()) return
                                val plane = image.planes.singleOrNull()
                                if (image.format != ImageFormat.JPEG || plane == null) {
                                    CameraOutcome.Failed(CameraFailure.STILL)
                                } else {
                                    val buffer = plane.buffer.duplicate().apply { rewind() }
                                    val size = buffer.remaining()
                                    if (size !in 1..MAX_JPEG_TRANSPORT_BYTES) {
                                        return@use CameraOutcome.Failed(CameraFailure.STILL)
                                    }
                                    val bytes = ByteArray(size).also { buffer.get(it) }
                                    CameraOutcome.Available(
                                        CameraJpeg(
                                            bytes = bytes,
                                            widthPx = image.width,
                                            heightPx = image.height,
                                            rotationDegrees = image.imageInfo.rotationDegrees,
                                            proxyTimestampNanos = image.imageInfo.timestamp,
                                        ),
                                    )
                                }
                            }
                            if (result !is CameraOutcome.Available || optics == null || facts == null) {
                                callback(result)
                                return
                            }
                            facts.await { shot ->
                                result.value.optics = StillOptics(optics, shot)
                                callback(result)
                            }
                        }

                        override fun onError(exception: ImageCaptureException) {
                            callback(CameraOutcome.Failed(CameraFailure.STILL))
                        }
                    },
                )
            }

            override fun focus(xShare: Float, yShare: Float) =
                provider.focus(SurfaceOrientedMeteringPointFactory(1f, 1f, analysis).createPoint(xShare, yShare))

            override fun unbind() {
                cameraState.removeObserver(observer)
                releaseUseCases()
            }
        })
    }

    private fun fourByThree() = ResolutionSelector.Builder().setAspectRatioStrategy(
        AspectRatioStrategy(AspectRatio.RATIO_4_3, AspectRatioStrategy.FALLBACK_RULE_NONE),
    )

    private companion object {
        val ANALYSIS_SIZE = Size(1280, 960)

        // Bound the main-thread copy independently of later structural or provenance admission.
        const val MAX_JPEG_TRANSPORT_BYTES = 24 * 1024 * 1024
    }
}

/** At most 15 frames a second are judged (section 5.2). */
internal const val FRAME_INTERVAL_NANOS = 66_666_667L

private const val MAX_STILL_SIDE = 6144
private const val MAX_STILL_PIXELS = 16_000_000L

/** The still audit refuses a larger photo, so do not ask for one while the camera offers a size it accepts. */
internal fun measurableSizes(sizes: List<Size>): List<Size> = sizes.filter {
    maxOf(it.width, it.height) <= MAX_STILL_SIDE && it.width.toLong() * it.height <= MAX_STILL_PIXELS
}.ifEmpty { sizes }

/** FAST may be the same as OFF on some phones (section 4), so only HIGH_QUALITY is worth asking for. */
@OptIn(ExperimentalCamera2Interop::class)
private fun <T : ExtendableBuilder<*>> T.correctingDistortion(optics: CameraOptics?): T {
    if (optics != null && DistortionCorrection.HIGH_QUALITY in optics.correctionModes) {
        Camera2Interop.Extender(this).setCaptureRequestOption(
            CaptureRequest.DISTORTION_CORRECTION_MODE, CameraMetadata.DISTORTION_CORRECTION_MODE_HIGH_QUALITY,
        )
    }
    return this
}

@OptIn(ExperimentalCamera2Interop::class)
private fun ImageCapture.Builder.reportingTo(facts: ShotFactsCollector?): ImageCapture.Builder {
    if (facts != null) Camera2Interop.Extender(this).setSessionCaptureCallback(facts)
    return this
}

private fun checkMainThread() = check(Looper.myLooper() == Looper.getMainLooper()) {
    "CameraXSession requires the main thread"
}
