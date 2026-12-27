package com.onelastcut.vision.capture

import com.onelastcut.core.model.Gate
import com.onelastcut.core.model.GateReading
import com.onelastcut.core.model.GateState
import com.onelastcut.core.model.Refused
import com.onelastcut.core.model.TagId

/** Everything one frame could establish. A null was not measured, and never counts as a pass. */
data class FrameFacts(
    /** Mean side in frame pixels of each marker found. */
    val markerSidesPx: Map<TagId, Double>,
    val movedMarker: TagId? = null,
    val incidenceDeg: Double? = null,
    /** Null with all six markers in view means that nothing stood out from the mat. */
    val cloth: ClothFacts? = null,
    val edgeWidthPx: Double? = null,
    val turnDegPerS: Double? = null,
    val tiltDeg: Double? = null,
)

/**
 * Start thresholds of section 5.3, none measured on a phone yet. Two are stricter than the table there, to match what
 * the still path accepts: all six markers rather than five, and 30 mm of bare mat rather than 20.
 */
internal object GateLimits {
    const val MARKERS = 6.0
    const val MARKER_SIDE_PX = 50.0
    const val INCIDENCE_DEG = 40.0
    const val TILT_DEG = 30.0
    const val DARK_LUMA = 60.0
    const val BRIGHT_LUMA = 200.0
    const val CLIPPED_SHARE = 0.01
    const val CLIPPED_BLOB_MM2 = 225.0
    const val TURN_DEG_PER_S = 0.5
    const val EDGE_WIDTH_PX = 2.5
}

/** One reading for each gate that could be judged. The refusal is the catalogue's one cause and one action. */
fun gateState(facts: FrameFacts): GateState {
    val readings = listOfNotNull(
        markers(facts),
        coverage(facts),
        facts.incidenceDeg?.let {
            reading(Gate.INCIDENCE, it, GateLimits.INCIDENCE_DEG, it <= GateLimits.INCIDENCE_DEG)
        },
        facts.tiltDeg?.let { reading(Gate.TILT, it, GateLimits.TILT_DEG, it <= GateLimits.TILT_DEG) },
        facts.cloth?.medianLuma?.let { luma ->
            val bright = luma > GateLimits.BRIGHT_LUMA
            reading(
                Gate.EXPOSURE, luma, if (bright) GateLimits.BRIGHT_LUMA else GateLimits.DARK_LUMA,
                luma in GateLimits.DARK_LUMA..GateLimits.BRIGHT_LUMA,
                if (bright) CaptureMessage.EXPOSURE_BRIGHT else CaptureMessage.GATE_EXPOSURE,
            )
        },
        facts.cloth?.let {
            reading(
                Gate.GLARE, it.clippedShare, GateLimits.CLIPPED_SHARE,
                it.clippedShare < GateLimits.CLIPPED_SHARE && it.largestClippedMm2 <= GateLimits.CLIPPED_BLOB_MM2,
            )
        },
        facts.turnDegPerS?.let {
            reading(Gate.STILLNESS, it, GateLimits.TURN_DEG_PER_S, it < GateLimits.TURN_DEG_PER_S)
        },
        facts.edgeWidthPx?.let {
            reading(Gate.SHARPNESS, it, GateLimits.EDGE_WIDTH_PX, it <= GateLimits.EDGE_WIDTH_PX)
        },
    )
    val passed = readings.filter { it.passed }.map { it.gate }.toSet()
    return GateState(readings, facts.markerSidesPx.keys.toSet(), passed.containsAll(blockingGates))
}

private fun reading(
    gate: Gate,
    value: Double,
    threshold: Double,
    passed: Boolean,
    message: CaptureMessage = gate.captureMessage(),
    tag: TagId? = null,
) = GateReading(gate, value, threshold, passed, if (passed) null else message.refusal(tag))

private fun markers(facts: FrameFacts): GateReading {
    val found = facts.markerSidesPx
    val small = found.values.any { it < GateLimits.MARKER_SIDE_PX }
    val hidden = (0..5).map(::TagId).firstOrNull { it !in found }
    val (message, tag) = when {
        // Naming one marker is no help while the phone is not pointed at the table yet.
        found.isEmpty() -> CaptureMessage.MARKERS_NONE to null
        hidden != null -> CaptureMessage.GATE_MARKERS to hidden
        facts.movedMarker != null -> CaptureMessage.MARKER_MOVED to facts.movedMarker
        else -> CaptureMessage.MARKERS_SMALL to null
    }
    val passed = hidden == null && !small && facts.movedMarker == null
    return reading(Gate.MARKERS, found.size.toDouble(), GateLimits.MARKERS, passed, message, tag)
}

private fun coverage(facts: FrameFacts): GateReading? {
    val margin = facts.cloth?.marginMm
    return when {
        margin != null ->
            reading(Gate.COVERAGE, margin, ClothRegion.BARE_MAT_MM, margin >= ClothRegion.BARE_MAT_MM)
        facts.markerSidesPx.size < GateLimits.MARKERS -> null
        else -> reading(Gate.COVERAGE, 0.0, ClothRegion.BARE_MAT_MM, false, CaptureMessage.CLOTH_NOT_SEEN)
    }
}

/** The first blocking gate that fails, in the order the tailor should fix them. */
fun GateState.firstRefusal(): Refused? =
    readings.filter { !it.passed && it.gate in blockingGates }.minByOrNull { it.gate.ordinal }?.refusal

sealed interface ManualShutter {
    data object Allowed : ManualShutter
    data class Blocked(val refusal: Refused) : ManualShutter
}

/**
 * The button skips the half second of steadiness, not the gates. [state] is the latest frame's, or null with none. A
 * phone without a gyroscope can never pass the stillness gate, so there, and only there, it may be missing; sharpness
 * and the still's own audit still judge the photo.
 */
fun manualShutter(state: GateState?, hasGyroscope: Boolean): ManualShutter {
    if (state == null) return ManualShutter.Blocked(CameraFailure.NOT_READY.refusal())
    val open = state.firstOpen(hasGyroscope) ?: return ManualShutter.Allowed
    return ManualShutter.Blocked(open)
}

/** The first blocking gate that failed, else the first that could not be judged, as the one thing to do now. */
fun GateState.firstOpen(hasGyroscope: Boolean): Refused? {
    firstRefusal()?.let { return it }
    val judged = readings.map { it.gate }.toSet()
    return blockingGates.firstOrNull { it !in judged && (hasGyroscope || it != Gate.STILLNESS) }
        ?.captureMessage()?.refusal()
}

enum class FramingHint { CLOSER, HIGHER }

private const val CLOSE_MARKER_PX = 95.0

/** Height from the size of the markers. Null when the height is fine or cannot be judged. */
fun framingHint(facts: FrameFacts): FramingHint? {
    val sides = facts.markerSidesPx.values.sorted()
    if (sides.isEmpty()) return null
    return when {
        sides.first() < GateLimits.MARKER_SIDE_PX -> FramingHint.CLOSER
        // At the planned height a marker is about 85 px. Larger ones, with some missing, mean the table does not fit.
        sides.size < GateLimits.MARKERS && sides[sides.size / 2] >= CLOSE_MARKER_PX -> FramingHint.HIGHER
        else -> null
    }
}

enum class CaptureCue { READY, REFUSED, CAPTURED }

/** Says when to buzz "ready": once as the gates turn green, not on every flicker around a threshold. */
class ReadyCue {
    private var ready = false
    private var lastNanos: Long? = null

    fun update(nowReady: Boolean, nowNanos: Long): CaptureCue? {
        val turned = nowReady && !ready
        ready = nowReady
        val last = lastNanos
        if (!turned || (last != null && nowNanos - last < QUIET_NANOS)) return null
        lastNanos = nowNanos
        return CaptureCue.READY
    }

    private companion object {
        const val QUIET_NANOS = 1_500_000_000L
    }
}
