package com.onelastcut.vision.capture

import com.onelastcut.core.model.GateState
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicLong

/** Lifecycle, ticks and publication run on dispatch's thread; evaluation uses a serial analysis executor. */
internal class LiveCaptureGate<F>(
    maxUnobservedNanos: Long,
    private val evaluate: (F) -> GateState?,
    private val clock: () -> Long,
    private val dispatch: Executor,
    private val onState: (GateState?) -> Unit,
    private val onSignal: (TemporalCaptureGateSignal) -> Unit,
) {
    private class Attempt(val token: TemporalCaptureGateAttempt) {
        val sequence = AtomicLong()
    }

    private val temporal = TemporalCaptureGate(maxUnobservedNanos)

    @Volatile
    private var active: Attempt? = null

    /** Retain this callback on the stream, so late callbacks cannot borrow a newer attempt. */
    fun start(): (F) -> Unit {
        stop()
        val attempt = Attempt(temporal.start(clock()))
        active = attempt
        return { frame -> analyze(attempt, frame) }
    }

    fun stop() {
        val attempt = active ?: return
        active = null
        temporal.stop(attempt.token)
    }

    fun analyze(frame: F) {
        val attempt = active ?: return
        analyze(attempt, frame)
    }

    private fun analyze(attempt: Attempt, frame: F) {
        if (active !== attempt) return
        val sequence = attempt.sequence.getAndIncrement()
        val admittedAt = clock()
        val facts = evaluate(frame)?.let { it.copy(readings = it.readings.toList(), tagsFound = it.tagsFound.toSet()) }
        dispatch.execute {
            if (active !== attempt) return@execute
            val signal = temporal.frame(
                attempt.token, TemporalCaptureGateFrame(sequence, admittedAt, facts), clock(),
            )
            onState(facts)
            publish(attempt, signal)
        }
    }

    fun tick() {
        val attempt = active ?: return
        publish(attempt, temporal.tick(attempt.token, clock()))
    }

    fun manual(): Boolean {
        val attempt = active ?: return false
        val signal = temporal.manual(attempt.token, clock())
        if (signal == TemporalCaptureGateSignal.ManualStillNeedsAudit) {
            stop()
            return true
        }
        publish(attempt, signal)
        return false
    }

    private fun publish(attempt: Attempt, signal: TemporalCaptureGateSignal) {
        if (active !== attempt || signal == TemporalCaptureGateSignal.Waiting) return
        stop()
        onSignal(signal)
    }
}
