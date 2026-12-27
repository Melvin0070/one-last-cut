package com.onelastcut.vision.capture

import android.os.SystemClock
import androidx.camera.core.ImageProxy
import com.onelastcut.core.model.CaptureConfig
import com.onelastcut.core.model.GateState
import com.onelastcut.core.model.Homography
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.TagId
import kotlin.math.hypot

/** Marker detection lives in `rectify`, which this module may not depend on; the app joins the two. */
fun interface TagLocator {
    fun locate(widthPx: Int, heightPx: Int, luma: ByteArray, lens: LensIntrinsics?): TagSight
}

sealed interface TagSight {
    data class Seen(
        val corners: Map<TagId, List<FramePoint>>,
        val imageToTable: Homography?,
        val incidenceDeg: Double?,
        val moved: TagId?,
    ) : TagSight

    data object Unavailable : TagSight
}

/** Why this phone cannot run the guided capture at all. The screen says so and offers the unaudited photo. */
enum class GuidedProblem { NO_LENS_DATA, NO_DETECTOR }

/** The last frame, for drawing over the preview. Corners are in frame pixels, before [rotationDegrees] clockwise. */
data class FrameView(
    val facts: FrameFacts,
    val corners: Map<TagId, List<FramePoint>>,
    val widthPx: Int,
    val heightPx: Int,
    val rotationDegrees: Int,
)

/** Judges each live frame against [centres] of the surveyed table (sections 5.2 and 5.3). Full coverage only. */
class GuidedGateSource(
    private val centres: Map<TagId, PointMm>,
    private val locator: TagLocator,
    private val turnDegPerS: (nowNanos: Long) -> Double?,
    private val tiltDeg: () -> Double?,
    private val clock: () -> Long = SystemClock::elapsedRealtimeNanos,
) : CaptureGateSource {
    private val copier = FrameCopier()
    private val region = ClothRegion.of(centres)

    /** Set before the first frame. Until then the lens counts as unknown. */
    @Volatile
    var optics: CameraOptics? = null

    @Volatile
    var view: FrameView? = null
        private set

    @Volatile
    var problem: GuidedProblem? = null
        private set

    /**
     * Judging a frame usually takes more than half of what the shutter may go without news. A verdict is as old as the
     * time it took, and the next one arrives as much later again, so the automatic shutter cannot fire however good the
     * picture is. The screen must say so.
     */
    val tooSlow get() = typicalNanos > maxUnobservedNanos / 2

    @Volatile
    private var typicalNanos = 0L

    // Six frame intervals at the transport's 15 per second: a slow phone may miss a few, a stalled stream may not pass.
    override val maxUnobservedNanos = 400_000_000L

    override fun evaluate(frame: ImageProxy, config: CaptureConfig): GateState? {
        if (config != CaptureConfig.Full) return null
        return timed { copier.copy(frame)?.let { judge(it, frame.imageInfo.rotationDegrees) } }?.let(::gateState)
    }

    internal fun <T> timed(work: () -> T): T {
        val began = clock()
        return work().also { typicalNanos += (clock() - began - typicalNanos) / 4 }
    }

    internal fun judge(pixels: YuvFrame, rotationDegrees: Int): FrameFacts? {
        val lens = optics?.intrinsics(pixels.widthPx, pixels.heightPx)
        val sight = when (val found = locator.locate(pixels.widthPx, pixels.heightPx, pixels.y, lens)) {
            TagSight.Unavailable -> {
                problem = GuidedProblem.NO_DETECTOR
                return null
            }
            is TagSight.Seen -> found
        }
        problem = if (lens == null) GuidedProblem.NO_LENS_DATA else null
        val cloth = if (region == null || sight.imageToTable == null) {
            null
        } else {
            clothFacts(pixels, sight.imageToTable, region)
        }
        val facts = FrameFacts(
            markerSidesPx = sight.corners.mapValues { (_, quad) -> meanSide(quad) },
            movedMarker = sight.moved,
            incidenceDeg = sight.incidenceDeg,
            cloth = cloth,
            edgeWidthPx = markerEdgeWidth(pixels, sight.corners.values),
            turnDegPerS = turnDegPerS(clock()),
            tiltDeg = tiltDeg(),
        )
        view = FrameView(facts, sight.corners, pixels.widthPx, pixels.heightPx, rotationDegrees)
        return facts
    }
}

private fun meanSide(quad: List<FramePoint>) = quad.indices.map { i ->
    val next = quad[(i + 1) % quad.size]
    hypot(next.x - quad[i].x, next.y - quad[i].y)
}.average()
