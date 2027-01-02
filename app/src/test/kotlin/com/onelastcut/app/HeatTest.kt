package com.onelastcut.app

import com.onelastcut.core.model.HeatStep
import com.onelastcut.core.model.HeatStep.HOT
import com.onelastcut.core.model.HeatStep.NORMAL
import com.onelastcut.core.model.HeatStep.WARM
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest

/** A phone whose heat the test sets. */
internal class FakeHeat(var status: Int? = 0, var headroom: Float? = null) : HeatSource {
    var watchers = 0
        private set
    private var changed: (() -> Unit)? = null

    override fun read() = HeatReading(status, headroom)

    override fun watch(changed: () -> Unit): AutoCloseable {
        watchers++
        this.changed = changed
        return AutoCloseable {
            watchers--
            this.changed = null
        }
    }

    /** As the system reports it: the status changes, then the listener hears. */
    fun report(status: Int) {
        this.status = status
        changed?.invoke()
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class HeatTest {
    private var now = 0L
    private val ladder = HeatLadder { now }

    private fun step(status: Int?, headroom: Float? = null): HeatStep {
        ladder.read(HeatReading(status, headroom))
        return ladder.step
    }

    private fun seconds(count: Int) {
        now += count * 1_000_000_000L
    }

    @Test
    fun `each threshold steps down at once and one below it does not`() {
        val expected = mapOf(0 to NORMAL, 1 to NORMAL, 2 to WARM, 3 to HOT, 4 to HOT, 5 to HOT, 6 to HOT)
        for ((status, step) in expected) {
            assertEquals(step, HeatLadder { now }.apply { read(HeatReading(status, null)) }.step, "status $status")
        }
        assertEquals(NORMAL, step(0, 0.89f))
        assertEquals(WARM, step(0, 0.90f))
    }

    @Test
    fun `a forecast alone never makes the phone hot`() {
        assertEquals(WARM, step(0, 5f))
        assertEquals(WARM, step(1, 1.2f))
    }

    @Test
    fun `an unknown reading is no heat`() {
        assertNull(ladder.read(HeatReading(null, null)))
        assertEquals(NORMAL, ladder.step)
    }

    @Test
    fun `it recovers one step at a time, each after thirty cooler seconds`() {
        step(3)
        assertEquals(HOT, step(0))
        seconds(29)
        assertEquals(HOT, step(0))
        seconds(1)
        assertEquals(WARM, step(0))
        seconds(29)
        assertEquals(WARM, step(0))
        seconds(1)
        assertEquals(NORMAL, step(0))
    }

    @Test
    fun `one warm reading starts the wait again`() {
        step(2)
        step(0)
        seconds(29)
        step(2)
        seconds(2)
        assertEquals(WARM, step(0))
        seconds(29)
        assertEquals(WARM, step(0))
        seconds(1)
        assertEquals(NORMAL, step(0))
    }

    @Test
    fun `a forecast between the two marks neither warms nor cools`() {
        assertEquals(NORMAL, step(0, 0.85f))
        step(0, 0.95f)
        step(0, 0.85f)
        seconds(300)
        assertEquals(WARM, step(0, 0.85f))
        step(0, 0.79f)
        seconds(30)
        assertEquals(NORMAL, step(0, 0.79f))
    }

    @Test
    fun `every change is reported once, shown, and followed by the camera`() = runTest {
        val source = FakeHeat()
        val changes = mutableListOf<HeatChange>()
        val guard = HeatGuard(source, backgroundScope, { now }, changes::add)
        guard.start()
        testScheduler.runCurrent()
        assertEquals(HeatState(), guard.state.value)
        assertEquals(66_666_667L, guard.frameIntervalNanos)
        source.report(2)
        source.report(2)
        assertEquals(133_333_334L, guard.frameIntervalNanos)
        assertFalse(guard.hot)
        source.report(3)
        assertTrue(guard.hot)
        // The shutter refuses a verdict older than 400 ms, so even the slowest rate must stay well inside that.
        assertEquals(200_000_001L, guard.frameIntervalNanos)
        source.status = 0
        // No event says that the phone stays cool. The poll has to notice.
        repeat(8) {
            seconds(10)
            testScheduler.advanceTimeBy(10_001)
        }
        assertEquals(listOf(NORMAL to WARM, WARM to HOT, HOT to WARM, WARM to NORMAL), changes.map { it.from to it.to })
        assertEquals(listOf(2, 3, 0, 0), changes.map { it.reading.status })
        assertEquals(HeatState(NORMAL, recovered = true), guard.state.value)
        testScheduler.advanceTimeBy(20_001)
        assertEquals(HeatState(), guard.state.value)
    }

    @Test
    fun `nothing is watched or polled in the background, and that time is not time spent cool`() = runTest {
        val source = FakeHeat(2)
        val guard = HeatGuard(source, backgroundScope, { now })
        guard.start()
        guard.start()
        testScheduler.runCurrent()
        assertEquals(1, source.watchers)
        assertEquals(WARM, guard.state.value.step)
        source.report(0)
        guard.stop()
        assertEquals(0, source.watchers)
        seconds(300)
        testScheduler.advanceTimeBy(300_000)
        assertEquals(WARM, guard.state.value.step)
        guard.start()
        testScheduler.runCurrent()
        assertEquals(WARM, guard.state.value.step)
        seconds(30)
        guard.check()
        assertEquals(NORMAL, guard.state.value.step)
        guard.stop()
    }
}
