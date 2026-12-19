package com.onelastcut.vision.capture

import com.onelastcut.core.model.Gate
import com.onelastcut.core.model.GateReading
import com.onelastcut.core.model.GateState
import com.onelastcut.core.model.Refused
import com.onelastcut.core.model.SpokenText
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertSame

class TemporalCaptureGateTest {
    private val passing = GateState(Gate.entries.map { GateReading(it, 1.0, 1.0, true) }, emptySet(), true)

    @Test
    fun `all seven facts must pass continuously and tilt is advisory`() {
        val latch = TemporalCaptureGate(ms(125))
        val attempt = latch.start(ms(0))
        val tilted = passing.copy(readings = passing.readings.map { it.copy(passed = it.gate != Gate.TILT) })
        for ((index, time) in listOf(0L, 100L, 200L, 300L, 400L, 499L).withIndex()) {
            val frame = packet(time, tilted).copy(sequence = index.toLong())
            assertSame(TemporalCaptureGateSignal.Waiting, latch.frame(attempt, frame, ms(time)))
        }
        val thresholdFrame = packet(500, tilted).copy(sequence = 6)
        assertSame(TemporalCaptureGateSignal.Automatic, latch.frame(attempt, thresholdFrame, ms(500)))
        assertSame(TemporalCaptureGateSignal.Waiting, latch.frame(attempt, packet(600).copy(sequence = 7), ms(600)))
        assertSame(TemporalCaptureGateSignal.Waiting, latch.tick(attempt, ms(60_000)))
    }

    @Test
    fun `each blocking refusal clears elapsed time even if aggregate ready says true`() {
        for (gate in Gate.entries.filterNot { it == Gate.TILT }) {
            val latch = TemporalCaptureGate(ms(125))
            val attempt = latch.start(ms(0))
            val failed = passing.copy(readings = passing.readings.map { it.copy(passed = it.gate != gate) })
            for (time in 0L..400L step 100) latch.frame(attempt, packet(time), ms(time))
            assertSame(TemporalCaptureGateSignal.Waiting, latch.frame(attempt, packet(500, failed), ms(500)), "$gate")
            for (time in 600L..1000L step 100) {
                assertSame(TemporalCaptureGateSignal.Waiting, latch.frame(attempt, packet(time), ms(time)), "$gate")
            }
            assertSame(TemporalCaptureGateSignal.Automatic, latch.frame(attempt, packet(1100), ms(1100)), "$gate")
        }
    }

    @Test
    fun `missing duplicated contradictory and nonfinite facts fail closed`() {
        val refusal = SpokenText("test")
        val malformed = listOf(
            null,
            passing.copy(readings = passing.readings.drop(1)),
            passing.copy(readings = passing.readings + passing.readings.first()),
            passing.copy(readings = passing.readings.map { it.copy(refusal = Refused(refusal, refusal)) }),
            passing.copy(readings = passing.readings.map { it.copy(value = Double.NaN) }),
        )
        for (state in malformed) {
            val latch = TemporalCaptureGate(ms(125))
            val attempt = latch.start(ms(0))
            for (time in 0L..400L step 100) latch.frame(attempt, packet(time), ms(time))
            assertSame(TemporalCaptureGateSignal.Waiting, latch.frame(attempt, packet(500, state), ms(500)))
            assertSame(TemporalCaptureGateSignal.Waiting, latch.frame(attempt, packet(600), ms(600)))
        }
    }

    @Test
    fun `duplicate stale frame sequence gaps and foreign generation reset the streak`() {
        val inputs = listOf(
            Triple(packet(400), 500L, false),
            Triple(packet(500), 626L, false),
            Triple(packet(500).copy(sequence = 99), 500L, false),
            Triple(packet(500), 500L, true),
            Triple(packet(550), 550L, false),
        )
        for ((input, now, foreign) in inputs) {
            val latch = TemporalCaptureGate(ms(125))
            val old = latch.start(ms(0))
            val attempt = latch.start(ms(0))
            for (time in 0L..400L step 100) latch.frame(attempt, packet(time), ms(time))
            val result = latch.frame(if (foreign) old else attempt, input, ms(now))
            assertSame(TemporalCaptureGateSignal.Waiting, result)
            assertSame(TemporalCaptureGateSignal.Waiting, latch.frame(attempt, packet(700), ms(700)))
        }
    }

    @Test
    fun `sparse passing frames and ticks alone cannot prove continuity`() {
        val latch = TemporalCaptureGate(ms(125))
        val attempt = latch.start(ms(0))
        assertSame(TemporalCaptureGateSignal.Waiting, latch.frame(attempt, packet(0), ms(0)))
        assertSame(TemporalCaptureGateSignal.Waiting, latch.tick(attempt, ms(500)))
        val next = packet(500).copy(sequence = 1)
        assertSame(TemporalCaptureGateSignal.Waiting, latch.frame(attempt, next, ms(500)))
        for (time in 600L..900L step 100) {
            val frame = packet(time).copy(sequence = time / 100 - 4)
            assertSame(TemporalCaptureGateSignal.Waiting, latch.frame(attempt, frame, ms(time)))
        }
        val fresh = packet(1000).copy(sequence = 6)
        assertSame(TemporalCaptureGateSignal.Automatic, latch.frame(attempt, fresh, ms(1125)))
    }

    @Test
    fun `timeout without frames occurs exactly at 60 seconds and latches`() {
        val latch = TemporalCaptureGate(ms(125))
        val attempt = latch.start(ms(250))
        assertSame(TemporalCaptureGateSignal.Waiting, latch.tick(attempt, ms(60_249)))
        val timedOut = assertIs<TemporalCaptureGateSignal.TimedOut>(latch.tick(attempt, ms(60_250)))
        assertEquals("capture.gate_timeout", timedOut.refusal.cause.textKey)
        assertSame(TemporalCaptureGateSignal.Waiting, latch.tick(attempt, ms(60_251)))
        assertSame(TemporalCaptureGateSignal.Waiting, latch.manual(attempt, ms(60_252)))
    }

    @Test
    fun `manual is a distinct audited signal and stop invalidates old callbacks`() {
        val latch = TemporalCaptureGate(ms(125))
        val old = latch.start(ms(0))
        latch.stop(old)
        val attempt = latch.start(ms(1))
        latch.stop(old)
        assertSame(TemporalCaptureGateSignal.Waiting, latch.manual(old, ms(2)))
        assertSame(TemporalCaptureGateSignal.ManualStillNeedsAudit, latch.manual(attempt, ms(3)))
        for (time in 100L..700L step 100) {
            assertSame(TemporalCaptureGateSignal.Waiting, latch.frame(attempt, packet(time), ms(time)))
        }
    }

    @Test
    fun `future or reversed observations do not grant lock and time arithmetic stays bounded`() {
        assertFailsWith<IllegalArgumentException> { TemporalCaptureGate(0) }
        assertFailsWith<IllegalArgumentException> { TemporalCaptureGate(ms(500)) }
        val latch = TemporalCaptureGate(ms(125))
        val start = Long.MAX_VALUE - ms(600)
        val attempt = latch.start(start)
        fun frame(time: Long) = TemporalCaptureGateFrame(time / 100, start + ms(time), passing)
        for (time in 0L..400L step 100) latch.frame(attempt, frame(time), start + ms(time))
        assertSame(TemporalCaptureGateSignal.Waiting, latch.frame(attempt, frame(500), start + ms(499)))
        assertSame(TemporalCaptureGateSignal.Waiting, latch.tick(attempt, start + ms(498)))
        assertSame(TemporalCaptureGateSignal.Waiting, latch.frame(attempt, frame(500), start + ms(500)))
        assertSame(TemporalCaptureGateSignal.Waiting, latch.tick(attempt, Long.MAX_VALUE))
    }

    @Test
    fun `manual and automatic contenders cannot both win the same attempt`() {
        val latch = TemporalCaptureGate(ms(125))
        val attempt = latch.start(ms(0))
        for (time in 0L..400L step 100) latch.frame(attempt, packet(time), ms(time))
        val release = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val frame = pool.submit<TemporalCaptureGateSignal> {
                release.await()
                latch.frame(attempt, packet(500), ms(500))
            }
            val manual = pool.submit<TemporalCaptureGateSignal> {
                release.await()
                latch.manual(attempt, ms(500))
            }
            release.countDown()
            val actualFrame = frame.get(3, TimeUnit.SECONDS)
            val actualManual = manual.get(3, TimeUnit.SECONDS)
            assertEquals(1, listOf(actualFrame, actualManual).count { it != TemporalCaptureGateSignal.Waiting })
            if (actualManual == TemporalCaptureGateSignal.Waiting) {
                assertSame(TemporalCaptureGateSignal.Automatic, actualFrame)
            } else {
                assertSame(TemporalCaptureGateSignal.ManualStillNeedsAudit, actualManual)
            }
        } finally {
            pool.shutdownNow()
        }
    }

    private fun packet(time: Long, state: GateState? = passing) =
        TemporalCaptureGateFrame(time / 100, ms(time), state)

    private fun ms(value: Long) = value * 1_000_000L
}
