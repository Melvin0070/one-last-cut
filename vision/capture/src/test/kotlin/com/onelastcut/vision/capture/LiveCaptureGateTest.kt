package com.onelastcut.vision.capture

import com.onelastcut.core.model.Gate
import com.onelastcut.core.model.GateReading
import com.onelastcut.core.model.GateState
import java.util.concurrent.Executor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LiveCaptureGateTest {
    private val passing = GateState(
        Gate.entries.map { GateReading(it, 1.0, 1.0, it != Gate.TILT) }, emptySet(), true,
    )

    @Test
    fun `evaluated analysis frames fire exactly once at 500ms with advisory tilt`() {
        val fixture = Fixture()
        fixture.gate.start()
        for (time in listOf(0L, 100L, 200L, 300L, 400L, 499L)) {
            fixture.frame(time)
            assertTrue(fixture.signals.isEmpty())
        }
        fixture.frame(500)
        assertEquals<List<TemporalCaptureGateSignal>>(listOf(TemporalCaptureGateSignal.Automatic), fixture.signals)
        assertEquals<List<GateState?>>(List(7) { passing }, fixture.states)
        fixture.frame(600)
        fixture.gate.tick()
        assertFalse(fixture.gate.manual())
        assertEquals(1, fixture.signals.size)
        assertEquals(7, fixture.evaluations)
    }

    @Test
    fun `each failing blocking frame restarts full half second and missing facts fail closed`() {
        for (failedGate in Gate.entries.filterNot { it == Gate.TILT } + null) {
            val fixture = Fixture()
            fixture.gate.start()
            for (time in 0L..400L step 100) fixture.frame(time)
            val failed = failedGate?.let { gate ->
                passing.copy(readings = passing.readings.map { it.copy(passed = it.gate != gate) })
            }
            fixture.frame(500, failed)
            for (time in 600L..1000L step 100) fixture.frame(time)
            assertTrue(fixture.signals.isEmpty(), "$failedGate")
            fixture.frame(1100)
            assertEquals<List<TemporalCaptureGateSignal>>(
                listOf(TemporalCaptureGateSignal.Automatic), fixture.signals, "$failedGate",
            )
        }
    }

    @Test
    fun `stop and restart discard queued results and callbacks cannot fire after stopping`() {
        val fixture = Fixture()
        fixture.gate.start()
        for (time in 0L..400L step 100) fixture.frame(time)
        fixture.now = ms(500)
        fixture.gate.analyze(passing)
        fixture.gate.stop()
        fixture.gate.start()
        fixture.drain()
        assertEquals(5, fixture.states.size)
        assertTrue(fixture.signals.isEmpty())
        fixture.onState = { fixture.gate.stop() }
        fixture.frame(600)
        assertEquals(6, fixture.states.size)
        assertTrue(fixture.signals.isEmpty())
    }

    @Test
    fun `frame admission time prevents delayed evaluation proving lock`() {
        val fixture = Fixture()
        fixture.gate.start()
        for (time in 0L..400L step 100) fixture.frame(time)
        fixture.now = ms(500)
        fixture.duringEvaluation = { fixture.now = ms(626) }
        fixture.gate.analyze(passing)
        fixture.drain()
        assertTrue(fixture.signals.isEmpty())
        fixture.duringEvaluation = {}
        for (time in 700L..1100L step 100) fixture.frame(time)
        assertTrue(fixture.signals.isEmpty())
        fixture.frame(1200)
        assertEquals<List<TemporalCaptureGateSignal>>(listOf(TemporalCaptureGateSignal.Automatic), fixture.signals)
    }

    @Test
    fun `manual wins over queued automatic frame and timeout works without frames`() {
        val fixture = Fixture()
        fixture.gate.start()
        for (time in 0L..400L step 100) fixture.frame(time)
        fixture.now = ms(500)
        fixture.gate.analyze(passing)
        assertTrue(fixture.gate.manual())
        fixture.drain()
        assertFalse(fixture.gate.manual())
        assertTrue(fixture.signals.isEmpty())
        fixture.gate.start()
        fixture.now = ms(60_499)
        fixture.gate.tick()
        assertTrue(fixture.signals.isEmpty())
        fixture.now = ms(60_500)
        fixture.gate.tick()
        assertIs<TemporalCaptureGateSignal.TimedOut>(fixture.signals.single())
        fixture.gate.tick()
        assertFalse(fixture.gate.manual())
        assertEquals(1, fixture.signals.size)
    }

    private inner class Fixture {
        var now = 0L
        var evaluations = 0
        var duringEvaluation: () -> Unit = {}
        var onState: () -> Unit = {}
        val queued = ArrayDeque<Runnable>()
        val states = mutableListOf<GateState?>()
        val signals = mutableListOf<TemporalCaptureGateSignal>()
        val gate = LiveCaptureGate<GateState?>(
            maxUnobservedNanos = ms(125),
            evaluate = {
                evaluations++
                duringEvaluation()
                it
            },
            clock = { now },
            dispatch = Executor { queued.addLast(it) },
            onState = {
                states += it
                onState()
            },
            onSignal = { signals += it },
        )

        fun frame(time: Long, facts: GateState? = passing) {
            now = ms(time)
            gate.analyze(facts)
            drain()
        }

        fun drain() {
            while (queued.isNotEmpty()) queued.removeFirst().run()
        }
    }

    private fun ms(value: Long) = value * 1_000_000L
}

// Test-local compiling stand-in: RED must fail on missing behavior, not unresolved symbols.
@Suppress("UNUSED_PARAMETER")
internal class LiveCaptureGate<F>(
    maxUnobservedNanos: Long,
    evaluate: (F) -> GateState?,
    clock: () -> Long,
    dispatch: Executor,
    onState: (GateState?) -> Unit,
    onSignal: (TemporalCaptureGateSignal) -> Unit,
) {
    fun start() = Unit
    fun stop() = Unit
    fun analyze(frame: F) = Unit
    fun tick() = Unit
    fun manual() = false
}
