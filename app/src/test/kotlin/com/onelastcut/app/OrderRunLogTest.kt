package com.onelastcut.app

import com.onelastcut.core.model.LogEntry
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.RunLog
import com.onelastcut.core.model.SessionEvent
import com.onelastcut.core.model.fakes.Canned
import com.onelastcut.core.model.fakes.FakeRunLog
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest

class OrderRunLogTest {
    private val order = OrderId("current")
    private val other = OrderId("other")
    private val firstTime = Instant.fromEpochMilliseconds(1000)
    private val earlierTime = Instant.fromEpochMilliseconds(500)
    private val capture = LogEntry.CaptureGate(firstTime, order, null, Canned.still.meta.gatesAtShutter, null, 1, null)
    private val rectify = LogEntry.Rectify(earlierTime, order, null, Canned.plan.audit, Mm(5.0), false, null)

    @Test
    fun `capture and rectify rows keep record order even if timestamps tie or go backwards`() = runTest {
        val log = FakeRunLog()
        val viewer = OrderRunLog(log)
        assertEquals(emptyList(), viewer.rows(order).first())
        log.record(capture)
        log.record(rectify.copy(orderId = other))
        log.record(LogEntry.Session(earlierTime, null, null, SessionEvent.START, "test", null))
        log.record(rectify)
        log.record(capture.copy(attempt = 2))
        assertEquals(
            listOf(
                RunLogRow(firstTime, R.string.log_capture_gate, R.string.log_passed),
                RunLogRow(earlierTime, R.string.log_rectify, R.string.log_passed),
                RunLogRow(firstTime, R.string.log_capture_gate, R.string.log_passed),
            ),
            viewer.rows(order).first(),
        )
        assertEquals(
            listOf(RunLogRow(earlierTime, R.string.log_rectify, R.string.log_passed)),
            viewer.rows(other).first(),
        )
    }

    @Test
    fun `an open viewer updates when an entry is recorded`() = runTest {
        val log = FakeRunLog()
        val observed = mutableListOf<List<RunLogRow>>()
        val collecting = launch { OrderRunLog(log).rows(order).take(2).toList(observed) }
        testScheduler.runCurrent()
        log.record(rectify)
        collecting.join()
        assertEquals(
            listOf(emptyList(), listOf(RunLogRow(earlierTime, R.string.log_rectify, R.string.log_passed))),
            observed,
        )
    }

    @Test
    fun `viewer does not expose foreign or unscoped rows even from a mis-scoped backend`() = runTest {
        val log = object : RunLog {
            override fun record(entry: LogEntry) = error("Read-only test")
            override fun forOrder(
                orderId: OrderId,
            ) = flowOf(listOf(capture.copy(orderId = null), rectify.copy(orderId = other)))
        }
        assertEquals(emptyList(), OrderRunLog(log).rows(order).first())
    }
}
