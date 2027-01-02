package com.onelastcut.app

import com.onelastcut.core.model.StageTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest

class StagesTest {
    private var now = 0L
    private val timer = StageTimer { now }

    private fun ran(stage: Stage, millis: Int) = timer.time(stage) { now += millis * 1_000_000L }

    @Test
    fun `figures are taken over the runs since the last drain, in the order of the work`() {
        ran(Stage.SOLVE, 500)
        for (millis in 1..100) ran(Stage.ANALYSE, millis)
        assertEquals(
            listOf(
                StageTime("OLC/capture", 100, 50.0, 95.0, 100.0),
                StageTime("OLC/solve", 1, 500.0, 500.0, 500.0),
            ),
            timer.drain(),
        )
        assertEquals(emptyList(), timer.drain())
        ran(Stage.SOLVE, 7)
        timer.drain()
        assertEquals(listOf(100.0, 7.0), timer.last.value.values.map { it.maxMs })
    }

    @Test
    fun `every section that begins ends, also when the work fails`() = runTest {
        val open = mutableListOf<String>()
        timer.tracer = object : SectionTracer {
            override fun begin(name: String) {
                open += name
            }

            override fun end() {
                open.removeLast()
            }

            override fun beginAsync(name: String, cookie: Int) {
                open += "$name $cookie"
            }

            override fun endAsync(name: String, cookie: Int) {
                check(open.remove("$name $cookie"))
            }
        }
        assertFailsWith<IllegalStateException> {
            timer.time(Stage.CARD) {
                assertEquals(listOf("OLC/card"), open)
                error("test")
            }
        }
        assertFailsWith<IllegalStateException> {
            timer.timeSuspending(Stage.ENCODE) {
                assertEquals(listOf("OLC/encode 1"), open)
                error("test")
            }
        }
        assertEquals(emptyList(), open)
        assertEquals(listOf("OLC/encode", "OLC/card"), timer.drain().map { it.stage })
    }

    @Test
    fun `frame times keep the newest and count the late ones`() {
        val frames = FrameTimes(size = 100)
        assertNull(frames.summary())
        repeat(50) { frames.add(900_000_000, 16_000_000) }
        for (millis in 1..100L) frames.add(millis * 1_000_000, 16_000_000)
        assertEquals(FrameSummary(100, 84, 50.0, 90.0, 99.0), frames.summary())
    }
}
