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
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerializationException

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
        assertEquals(RunLogReadState.Available(emptyList()), viewer.states(order).first())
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
            viewer.availableRows(order),
        )
        assertEquals(
            listOf(RunLogRow(earlierTime, R.string.log_rectify, R.string.log_passed)),
            viewer.availableRows(other),
        )
    }

    @Test
    fun `an open viewer updates when an entry is recorded`() = runTest {
        val log = FakeRunLog()
        val observed = mutableListOf<RunLogReadState>()
        val collecting = launch { OrderRunLog(log).states(order).take(2).toList(observed) }
        testScheduler.runCurrent()
        log.record(rectify)
        collecting.join()
        assertEquals(
            listOf<RunLogReadState>(
                RunLogReadState.Available(emptyList()),
                RunLogReadState.Available(listOf(RunLogRow(earlierTime, R.string.log_rectify, R.string.log_passed))),
            ),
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
        assertEquals(emptyList(), OrderRunLog(log).availableRows(order))
    }

    @Test
    fun `failure opening the read flow is unavailable rather than empty`() = runTest {
        val viewer = viewer { throw SerializationException("unreadable payload") }
        assertEquals(RunLogReadState.Unavailable, viewer.states(order).first())
    }

    @Test
    fun `a later invalid payload replaces the previous rows with unavailable`() = runTest {
        val viewer = viewer {
            flow {
                emit(listOf(rectify))
                throw IllegalArgumentException("decoded record violates the model")
            }
        }
        assertEquals(
            listOf(
                RunLogReadState.Available(listOf(RunLogRow(earlierTime, R.string.log_rectify, R.string.log_passed))),
                RunLogReadState.Unavailable,
            ),
            viewer.states(order).toList(),
        )
    }

    @Test
    fun `cancellation and unexpected failures are not rendered as unavailable`() = runTest {
        val cancelled = CancellationException("viewer closed")
        val bug = IllegalStateException("unexpected error")
        assertSame(
            cancelled,
            assertFailsWith<CancellationException> {
                viewer { flow { throw cancelled } }.states(order).first()
            },
        )
        assertSame(
            bug,
            assertFailsWith<IllegalStateException> {
                viewer { flow { throw bug } }.states(order).first()
            },
        )
    }

    private fun viewer(source: () -> Flow<List<LogEntry>>) = OrderRunLog(object : RunLog {
        override fun record(entry: LogEntry) = error("Read-only test")
        override fun forOrder(orderId: OrderId) = source()
    })
}

internal suspend fun OrderRunLog.availableRows(orderId: OrderId) =
    assertIs<RunLogReadState.Available>(states(orderId).first()).rows
