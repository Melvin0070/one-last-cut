package com.onelastcut.app

import com.onelastcut.core.model.Backend
import com.onelastcut.core.model.CaptureMode
import com.onelastcut.core.model.DeviceFacts
import com.onelastcut.core.model.FallbackReason
import com.onelastcut.core.model.InferenceFacts
import com.onelastcut.core.model.InferenceStage
import com.onelastcut.core.model.LogEntry
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.ModelId
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.RunLog
import com.onelastcut.core.model.SessionEvent
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.fakes.Canned
import com.onelastcut.core.model.fakes.FakeModelRuntime
import com.onelastcut.core.model.fakes.FakeRunLog
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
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
    fun `completed calls show their actual backend and delegate time in milliseconds including fallback`() = runTest {
        val log = FakeRunLog()
        val encode = completedInference()
        val decode = encode.copy(
            stage = InferenceStage.DECODE,
            model = ModelId.MOBILESAM_DEC,
            facts = encode.facts.copy(
                actual = Backend.CPU,
                delegateVersion = null,
                nodesDelegated = 0,
                runMs = 37.0,
                initMs = 41.5,
                fallback = FallbackReason.DELEGATE_LOAD_FAILED,
            ),
        )
        log.record(encode)
        log.record(decode)

        val rows = OrderRunLog(log).availableRows(order)
        assertEquals(
            listOf(InferenceBadge(Backend.GPU, 12.75, 300.0), InferenceBadge(Backend.CPU, 37.0, 41.5)),
            rows.map { it.inferenceBadge },
        )
        assertEquals(R.string.log_inference_fallback_details, rows[1].status)
        assertEquals(FallbackReason.DELEGATE_LOAD_FAILED.name, rows[1].details.last())
    }

    @Test
    fun `fake failed and invalid timing rows do not claim a completed inference`() = runTest {
        val log = FakeRunLog()
        val entry = completedInference()
        log.record(entry.copy(facts = FakeModelRuntime().run(entry.model, emptyMap()).facts))
        log.record(entry.copy(facts = entry.facts.copy(delegateStatus = "failed:delegate_load_failed")))
        for (invalidMs in listOf(-1.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            log.record(entry.copy(facts = entry.facts.copy(runMs = invalidMs)))
        }
        val failedFallback = entry.facts.copy(
            delegateStatus = "failed:selftest_mismatch",
            fallback = FallbackReason.SELFTEST_MISMATCH,
        )
        log.record(entry.copy(facts = failedFallback))

        val rows = OrderRunLog(log).availableRows(order)
        assertEquals(6, rows.size)
        rows.dropLast(1).forEach {
            assertNull(it.inferenceBadge)
            assertEquals(R.string.log_inference_unverified, it.status)
        }
        assertNull(rows.last().inferenceBadge)
        assertEquals(R.string.log_inference_unverified_fallback, rows.last().status)
        assertEquals(listOf("ENCODE", "failed:selftest_mismatch", "SELFTEST_MISMATCH"), rows.last().details)
    }

    private fun completedInference(): LogEntry.Inference {
        val model = ModelId.MOBILESAM_ENC
        val facts = InferenceFacts(
            modelSha256 = Sha256("1".repeat(64)),
            runtimeVersion = "test-runtime/1",
            delegateVersion = "test-gpu/1",
            requested = listOf(Backend.GPU, Backend.CPU),
            actual = Backend.GPU,
            delegateStatus = "ok",
            fallback = null,
            nodesDelegated = 10,
            nodesTotal = 10,
            cacheHit = false,
            initMs = 300.0,
            runMs = 12.75,
            device = DeviceFacts(null, null, null, null, "test-soc", "test-device", 16_384),
        )
        return LogEntry.Inference(
            firstTime, order, null, CaptureMode.AI, InferenceStage.ENCODE, model, 20.0, 10.0, 0, facts, null,
        )
    }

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
