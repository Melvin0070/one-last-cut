package com.onelastcut.vision.capture

import com.onelastcut.core.model.Gate
import com.onelastcut.core.model.GateState
import com.onelastcut.core.model.Refused
import com.onelastcut.core.model.SpokenText

/** Preserve this identity on callbacks, never substitute the currently active attempt. */
internal class TemporalCaptureGateAttempt internal constructor()

/** A sequence allocated at processed-frame admission, not after results are delivered. */
internal data class TemporalCaptureGateFrame(val sequence: Long, val capturedAtNanos: Long, val facts: GateState?)

internal sealed interface TemporalCaptureGateSignal {
    data object Waiting : TemporalCaptureGateSignal
    data object Automatic : TemporalCaptureGateSignal
    data object ManualStillNeedsAudit : TemporalCaptureGateSignal
    data class TimedOut(val refusal: Refused) : TemporalCaptureGateSignal
}

/**
 * Temporal policy only. The producer must certify that a packet's facts describe that one frame
 * (including any declared partial coverage) and supply nonnegative capture and event times on the
 * same monotonic clock. Publish every processed result or leave a sequence gap. Use actual admission
 * times, not synthetic or callback timestamps, for capture time. The caller schedules [tick] even
 * when no frames arrive and consumes signals on its serialized camera-generation path so a queued
 * signal cannot act after stop or restart. A manual still must carry `manualShutter` and go to audit.
 *
 * [maxUnobservedNanos] is an explicit integration prerequisite, not inferred from the maximum
 * processing rate. It limits frame-to-frame gaps and the age of each frame at evaluation; absence of
 * a justified policy must not enable this latch. All terminal signals are one-shot per attempt.
 */
internal class TemporalCaptureGate(private val maxUnobservedNanos: Long) {
    init {
        require(maxUnobservedNanos in 1 until LOCK_NANOS)
    }

    private class Attempt(val token: TemporalCaptureGateAttempt, val startedAt: Long) {
        var lastEvent = startedAt
        var sequence: Long? = null
        var captureTime: Long? = null
        var passingSince: Long? = null
        var terminal = false
    }

    private var active: Attempt? = null

    @Synchronized
    fun start(nowNanos: Long): TemporalCaptureGateAttempt {
        require(nowNanos >= 0)
        val token = TemporalCaptureGateAttempt()
        active = Attempt(token, nowNanos)
        return token
    }

    @Synchronized
    fun stop(token: TemporalCaptureGateAttempt) {
        if (active?.token === token) active = null
    }

    @Synchronized
    fun frame(
        token: TemporalCaptureGateAttempt,
        frame: TemporalCaptureGateFrame,
        nowNanos: Long,
    ): TemporalCaptureGateSignal {
        val attempt = active ?: return TemporalCaptureGateSignal.Waiting
        if (attempt.token !== token) return reset(attempt)
        if (!observe(attempt, nowNanos)) return TemporalCaptureGateSignal.Waiting
        timeout(attempt, nowNanos)?.let { return it }

        val at = frame.capturedAtNanos
        val previousSequence = attempt.sequence
        val previousCapture = attempt.captureTime
        if (frame.sequence < 0 || (previousSequence != null && frame.sequence <= previousSequence) ||
            at !in attempt.startedAt..nowNanos || (previousCapture != null && at <= previousCapture)
        ) {
            return reset(attempt)
        }
        attempt.sequence = frame.sequence
        attempt.captureTime = at
        if (nowNanos - at > maxUnobservedNanos ||
            (previousSequence != null && frame.sequence - previousSequence != 1L) || !passes(frame.facts)
        ) {
            return reset(attempt)
        }
        if (previousCapture != null && at - previousCapture > maxUnobservedNanos) reset(attempt)
        val since = attempt.passingSince ?: at.also { attempt.passingSince = it }
        if (at - since < LOCK_NANOS) return TemporalCaptureGateSignal.Waiting
        attempt.terminal = true
        return TemporalCaptureGateSignal.Automatic
    }

    @Synchronized
    fun tick(token: TemporalCaptureGateAttempt, nowNanos: Long): TemporalCaptureGateSignal {
        val attempt = active?.takeIf { it.token === token } ?: return TemporalCaptureGateSignal.Waiting
        if (!observe(attempt, nowNanos)) return TemporalCaptureGateSignal.Waiting
        val last = attempt.captureTime
        if (last != null && nowNanos - last > maxUnobservedNanos) reset(attempt)
        return timeout(attempt, nowNanos) ?: TemporalCaptureGateSignal.Waiting
    }

    @Synchronized
    fun manual(token: TemporalCaptureGateAttempt, nowNanos: Long): TemporalCaptureGateSignal {
        val attempt = active?.takeIf { it.token === token } ?: return TemporalCaptureGateSignal.Waiting
        if (!observe(attempt, nowNanos)) return TemporalCaptureGateSignal.Waiting
        timeout(attempt, nowNanos)?.let { return it }
        attempt.terminal = true
        return TemporalCaptureGateSignal.ManualStillNeedsAudit
    }

    private fun observe(attempt: Attempt, now: Long): Boolean {
        if (attempt.terminal) return false
        if (now < attempt.lastEvent) {
            reset(attempt)
            return false
        }
        attempt.lastEvent = now
        return true
    }

    private fun reset(attempt: Attempt): TemporalCaptureGateSignal.Waiting {
        attempt.passingSince = null
        return TemporalCaptureGateSignal.Waiting
    }

    private fun timeout(attempt: Attempt, now: Long): TemporalCaptureGateSignal.TimedOut? {
        if (now - attempt.startedAt < TIMEOUT_NANOS) return null
        attempt.terminal = true
        return TemporalCaptureGateSignal.TimedOut(
            Refused(SpokenText("capture.gate_timeout"), SpokenText("capture.check_lighting_and_six_markers")),
        )
    }

    private fun passes(facts: GateState?): Boolean {
        if (facts == null) return false
        val seen = mutableSetOf<Gate>()
        for (reading in facts.readings) {
            if (reading.gate == Gate.TILT) continue
            if (!seen.add(reading.gate) || !reading.passed || reading.refusal != null ||
                !reading.value.isFinite() || !reading.threshold.isFinite()
            ) {
                return false
            }
        }
        // ready is not timestamped or independent evidence; only the per-gate outcomes count.
        return seen == BLOCKING
    }

    private companion object {
        const val LOCK_NANOS = 500_000_000L
        const val TIMEOUT_NANOS = 60_000_000_000L
        val BLOCKING = setOf(
            Gate.MARKERS, Gate.COVERAGE, Gate.INCIDENCE, Gate.EXPOSURE, Gate.GLARE, Gate.STILLNESS, Gate.SHARPNESS,
        )
    }
}
