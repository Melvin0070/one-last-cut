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
import com.onelastcut.core.model.CaptureConfig
import com.onelastcut.core.model.CaptureController
import com.onelastcut.core.model.CaptureId
import com.onelastcut.core.model.CaptureMeta
import com.onelastcut.core.model.CaptureResult
import com.onelastcut.core.model.DistortionCorrection
import com.onelastcut.core.model.FileRef
import com.onelastcut.core.model.GateState
import com.onelastcut.core.model.IntrinsicsSource
import com.onelastcut.core.model.Refused
import com.onelastcut.core.model.Still
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Per-frame gate facts for the live gate (architecture §5.2–5.3). Runs synchronously on the serial analysis
 * executor and borrows the frame for the call only. Return null when evidence is unavailable, never optimistic
 * placeholders: only complete passing facts can arm the automatic shutter. The config is passed so partial
 * coverage relaxes only the declared edges and close range applies its own policy.
 */
interface CaptureGateSource {
    /** Justified longest gap between processed frames, below 500 ms, on the elapsedRealtimeNanos clock. */
    val maxUnobservedNanos: Long

    fun evaluate(frame: ImageProxy, config: CaptureConfig): GateState?
}

/**
 * The honest source until a pixel evaluator exists: every frame reads as unavailable, so the automatic shutter never
 * fires and only the manual shutter (audited later by rectify) or the 60 s timeout ends an attempt.
 */
object UnavailableGateEvidence : CaptureGateSource {
    // Irrelevant while nothing passes; three frames at the transport's 15 fps cap keeps it a valid policy.
    override val maxUnobservedNanos = 200_000_000L

    override fun evaluate(frame: ImageProxy, config: CaptureConfig): GateState? = null
}

sealed interface StoredStill {
    data class Stored(val original: FileRef) : StoredStill
    data class Failed(val refusal: Refused) : StoredStill
}

/** Persists the original JPEG privately, e.g. the app's PrivateStillSaver bound to the current order. */
fun interface CaptureStillSink {
    suspend fun store(captureId: CaptureId, jpeg: CameraJpeg): StoredStill
}

/** What a visible capture screen lends the controller: its lifecycle and the preview's surface. */
class CaptureScreen(
    val context: Context,
    val lifecycleOwner: LifecycleOwner,
    val surfaceProvider: Preview.SurfaceProvider,
)

/**
 * The CameraX [CaptureController]. Constructed without an Activity; the camera runs only while a [CaptureScreen] is
 * attached, the controller is started, and the screen is resumed.
 *
 * A Compose screen requests CAMERA permission, hosts a `PreviewView`, and on entering composition calls
 * `attach(CaptureScreen(context, lifecycleOwner, previewView.surfaceProvider))`, closing the handle on dispose.
 * The screen may call [manualShutter] from its shutter button. Pause or detach releases the camera and cancels a
 * waiting [capture]; resume rebinds while started.
 *
 * [start] begins an attempt. Its outcome (an automatic or manual still, a camera failure, or the 60 s timeout) is
 * returned by the next [capture], which starts a new attempt if the previous one was already consumed. [stop]
 * releases the camera before it returns (T-403) and cancels a waiting capture; later captures refuse until the next
 * start. [start], [stop], [attach] and [manualShutter] belong on the main thread; [start] and [stop] from another
 * thread are posted there.
 *
 * Metadata the transport does not read is reported as unknown, not guessed: camera id [UNREPORTED_CAMERA_ID],
 * distortion correction UNAVAILABLE, intrinsics ASSUMED and null exposure, ISO, focus, focal length and OIS.
 */
class CameraCaptureController internal constructor(
    private val gateSource: CaptureGateSource,
    private val stillSink: CaptureStillSink,
    private val analysisExecutor: Executor,
    private val storageDispatcher: CoroutineDispatcher,
    private val newCaptureId: () -> CaptureId,
    private val providerRequest: CameraXProviderRequest?,
    private val clock: () -> Long,
) : CaptureController {
    constructor(
        gateSource: CaptureGateSource,
        stillSink: CaptureStillSink,
        analysisExecutor: Executor = Executors.newSingleThreadExecutor { Thread(it, "capture-analysis") },
        storageDispatcher: CoroutineDispatcher = Dispatchers.IO,
        newCaptureId: () -> CaptureId = { CaptureId(UUID.randomUUID().toString()) },
    ) : this(
        gateSource, stillSink, analysisExecutor, storageDispatcher, newCaptureId, null,
        SystemClock::elapsedRealtimeNanos,
    )

    private sealed interface Shot {
        data class Taken(val jpeg: CameraJpeg, val manual: Boolean, val gates: GateState, val config: CaptureConfig) :
            Shot

        data class Refusal(val refused: Refused) : Shot
    }

    private class Attempt(val config: CaptureConfig) {
        lateinit var session: CameraXLiveSession
        var gates = UNKNOWN
    }

    private val mutableGates = MutableStateFlow(UNKNOWN)
    override val gates: Flow<GateState> = mutableGates.asStateFlow()

    private var config: CaptureConfig? = null
    private var screen: CaptureScreen? = null
    private var attempt: Attempt? = null
    private var buffered: Shot? = null
    private var waiter: CancellableContinuation<Shot>? = null

    private val screenObserver = LifecycleEventObserver { _, event ->
        when (event) {
            Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                endAttempt()
                cancelWaiter()
            }
            Lifecycle.Event.ON_RESUME -> ensureAttempt()
            Lifecycle.Event.ON_DESTROY -> screen?.let(::detach)
            else -> Unit
        }
    }

    /** Close the handle when the screen leaves composition. Attaching another screen detaches this one. */
    fun attach(screen: CaptureScreen): AutoCloseable {
        checkMain()
        this.screen?.let(::detach)
        this.screen = screen
        screen.lifecycleOwner.lifecycle.addObserver(screenObserver)
        ensureAttempt()
        return AutoCloseable { onMain { detach(screen) } }
    }

    fun manualShutter() {
        checkMain()
        attempt?.session?.takePicture()
    }

    override fun start(config: CaptureConfig) = onMain {
        endAttempt()
        cancelWaiter()
        buffered = null
        this.config = config
        ensureAttempt()
    }

    override fun stop() = onMain {
        config = null
        endAttempt()
        buffered = null
        cancelWaiter()
    }

    override suspend fun capture(): CaptureResult =
        when (val shot = withContext(MainThread) { nextShot() }) {
            is Shot.Refusal -> shot.refused
            is Shot.Taken -> store(shot)
        }

    private suspend fun nextShot(): Shot {
        if (config == null || !resumed()) return Shot.Refusal(CameraFailure.NOT_READY.refusal())
        if (waiter != null) return Shot.Refusal(CameraFailure.BUSY.refusal())
        buffered?.let {
            buffered = null
            return it
        }
        return suspendCancellableCoroutine { continuation ->
            waiter = continuation
            continuation.invokeOnCancellation {
                onMain {
                    if (waiter === continuation) {
                        waiter = null
                        endAttempt()
                    }
                }
            }
            ensureAttempt()
        }
    }

    private suspend fun store(shot: Shot.Taken): CaptureResult {
        val id = newCaptureId()
        return when (val stored = withContext(storageDispatcher) { stillSink.store(id, shot.jpeg) }) {
            is StoredStill.Failed -> stored.refusal
            is StoredStill.Stored -> Still(
                imageRef = stored.original,
                rotationDegrees = shot.jpeg.rotationDegrees,
                meta = CaptureMeta(
                    captureId = id,
                    cameraId = UNREPORTED_CAMERA_ID,
                    widthPx = shot.jpeg.widthPx,
                    heightPx = shot.jpeg.heightPx,
                    distortionCorrection = DistortionCorrection.UNAVAILABLE,
                    intrinsicsSource = IntrinsicsSource.ASSUMED,
                    exposureNanos = null,
                    iso = null,
                    focusDistanceDioptres = null,
                    focalLengthMm = null,
                    opticalStabilisation = null,
                    gatesAtShutter = shot.gates,
                ),
                partial = (shot.config as? CaptureConfig.Partial)?.declaration,
                manualShutter = shot.manual,
            )
        }
    }

    private fun ensureAttempt() {
        val config = config ?: return
        val screen = screen ?: return
        if (attempt != null || buffered != null || !resumed()) return
        val current = Attempt(config)
        attempt = current
        current.session = CameraXLiveSession(
            screen.context,
            screen.lifecycleOwner,
            screen.surfaceProvider,
            analysisExecutor,
            evaluate = { frame -> gateSource.evaluate(frame, config) },
            maxUnobservedNanos = gateSource.maxUnobservedNanos,
            onState = { state ->
                if (attempt === current) {
                    current.gates = state ?: UNKNOWN
                    mutableGates.value = current.gates
                }
            },
            onCapture = { manual, outcome ->
                finish(
                    current,
                    when (outcome) {
                        is CameraOutcome.Available -> Shot.Taken(outcome.value, manual, current.gates, config)
                        is CameraOutcome.Failed -> Shot.Refusal(outcome.reason.refusal())
                    },
                )
            },
            onTimeout = { finish(current, Shot.Refusal(it)) },
            providerRequest = providerRequest,
            clock = clock,
            onFailed = { finish(current, Shot.Refusal(it.refusal())) },
        )
        current.session.start()
    }

    private fun finish(from: Attempt, shot: Shot) {
        if (attempt !== from) return
        endAttempt()
        val pending = waiter
        if (pending == null) {
            buffered = shot
        } else {
            waiter = null
            pending.resume(shot)
        }
    }

    private fun endAttempt() {
        val ending = attempt ?: return
        attempt = null
        ending.session.close()
        mutableGates.value = UNKNOWN
    }

    private fun cancelWaiter() {
        val pending = waiter ?: return
        waiter = null
        pending.resume(Shot.Refusal(CameraFailure.CANCELLED.refusal()))
    }

    private fun detach(leaving: CaptureScreen) {
        if (screen !== leaving) return
        leaving.lifecycleOwner.lifecycle.removeObserver(screenObserver)
        screen = null
        endAttempt()
        buffered = null
        cancelWaiter()
    }

    private fun resumed() = screen?.lifecycleOwner?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) == true

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else MainThread.handler.post(block)
    }

    private fun checkMain() = check(Looper.myLooper() == Looper.getMainLooper()) {
        "CameraCaptureController requires the main thread"
    }

    // Runs inline when already on main, so a caller on the main thread sees state changes without a looper hop.
    private object MainThread : CoroutineDispatcher() {
        val handler = Handler(Looper.getMainLooper())

        override fun isDispatchNeeded(context: CoroutineContext) = Looper.myLooper() != Looper.getMainLooper()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            handler.post(block)
        }
    }

    companion object {
        /** The transport does not yet read the bound camera's id; rectify must not match a device profile on it. */
        const val UNREPORTED_CAMERA_ID = "unreported"

        private val UNKNOWN = GateState(emptyList(), emptySet(), ready = false)
    }
}
