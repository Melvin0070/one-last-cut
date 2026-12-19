package com.onelastcut.app

import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.CutVerifier
import com.onelastcut.core.model.EventType
import com.onelastcut.core.model.Layout
import com.onelastcut.core.model.LogEntry
import com.onelastcut.core.model.Refused
import com.onelastcut.core.model.SpokenText
import com.onelastcut.core.model.fakes.Canned
import com.onelastcut.core.model.fakes.FakeCaptureController
import com.onelastcut.core.model.fakes.FakeCutVerifier
import com.onelastcut.core.model.fakes.FakeRectifier
import com.onelastcut.core.model.fakes.FakeSpeaker
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

class WalkRunLogTest {
    private val filesDir = createTempDirectory().toFile()
    private val refusal = Refused(SpokenText("fixture_cause"), SpokenText("fixture_retry"))

    @AfterTest
    fun deleteFiles() {
        filesDir.deleteRecursively()
    }

    @Test
    fun `each order report keeps capture then rectification even with a backwards clock`() = runTest {
        val graph = AppGraph(filesDir)
        val report = OrderRunLog(graph.runLog)
        var tick = 4L
        val first = OrderWalk(
            graph,
            object : Clock {
                override fun now() = Instant.fromEpochSeconds(tick--)
            },
        )
        val second = OrderWalk(graph)
        throughIntake(first)
        throughIntake(second) { step ->
            if (step == WalkStep.CAPTURE) {
                assertEquals(emptyList(), report.availableRows(checkNotNull(second.orderId.value)))
            }
        }
        assertNotEquals(first.orderId.value, second.orderId.value)

        for (walk in listOf(first, second)) {
            val id = checkNotNull(walk.orderId.value)
            val entries = graph.runLog.forOrder(id).first()
            assertEquals(2, entries.size)
            val gate = assertIs<LogEntry.CaptureGate>(entries[0])
            val rectify = assertIs<LogEntry.Rectify>(entries[1])
            assertEquals(listOf(id, id), entries.map { it.orderId })
            assertEquals(Canned.still.meta.captureId, gate.captureId)
            assertEquals(gate.captureId, rectify.captureId)
            assertEquals(Canned.still.meta.gatesAtShutter, gate.gates)
            assertEquals(Canned.plan.audit, rectify.audit)
            val rows = report.availableRows(id)
            assertEquals(listOf(R.string.log_capture_gate, R.string.log_rectify), rows.map { it.kind })
            assertEquals(listOf(R.string.log_passed, R.string.log_passed), rows.map { it.status })
            if (walk == first) assertEquals(listOf(2L, 1L), rows.map { it.time.epochSeconds })
        }
    }

    @Test
    fun `capture refusal records no rectification or intake and retries the same order`() = runTest {
        val capture = FakeCaptureController(refusal)
        val graph = AppGraph(filesDir, capture = capture)
        val walk = OrderWalk(graph)
        var attempts = 0
        throughIntake(walk) { step ->
            if (step != WalkStep.CAPTURE || ++attempts == 1) return@throughIntake
            val id = checkNotNull(walk.orderId.value)
            assertEquals(listOf(EventType.CONSENT_TICKED), graph.orders.timeline(id).first().map { it.type })
            val row = assertIs<LogEntry.CaptureGate>(graph.runLog.forOrder(id).first().single())
            assertEquals(refusal, row.refusal)
            assertEquals(null, row.captureId)
            assertEquals(R.string.log_refused, OrderRunLog(graph.runLog).availableRows(id).single().status)
            capture.result = Canned.still
        }
        val id = checkNotNull(walk.orderId.value)
        assertEquals(2, attempts)
        val gates = graph.runLog.forOrder(id).first().filterIsInstance<LogEntry.CaptureGate>()
        assertEquals(listOf(1, 2), gates.map { it.attempt })
    }

    @Test
    fun `rectification refusal keeps the capture result without claiming a measured plan`() = runTest {
        val rectifier = FakeRectifier(refusal)
        val graph = AppGraph(filesDir, rectifier = rectifier)
        val walk = OrderWalk(graph)
        var attempts = 0
        throughIntake(walk) { step ->
            if (step != WalkStep.CAPTURE || ++attempts == 1) return@throughIntake
            val id = checkNotNull(walk.orderId.value)
            assertEquals(listOf(EventType.CONSENT_TICKED), graph.orders.timeline(id).first().map { it.type })
            val entries = graph.runLog.forOrder(id).first()
            assertEquals(2, entries.size)
            val gate = assertIs<LogEntry.CaptureGate>(entries[0])
            val rectify = assertIs<LogEntry.Rectify>(entries[1])
            assertEquals(gate.captureId, rectify.captureId)
            assertEquals(refusal, rectify.refusal)
            assertEquals(null, rectify.audit)
            val rows = OrderRunLog(graph.runLog).availableRows(id)
            assertEquals(listOf(R.string.log_passed, R.string.log_refused), rows.map { it.status })
            rectifier.result = Canned.plan
        }
        assertEquals(2, attempts)
    }

    private suspend fun throughIntake(walk: OrderWalk, onStep: suspend (WalkStep) -> Unit = {}) {
        try {
            walk.run { step ->
                if (step == WalkStep.READ) throw ReachedRead()
                onStep(step)
            }
        } catch (_: ReachedRead) {
        }
    }

    @Test
    fun `refused cut retry records its pair without marking or checking a cut`() = runTest {
        val rectifier = FakeRectifier()
        val speaker = FakeSpeaker()
        val cutVerifier = FakeCutVerifier()
        var cutChecks = 0
        val graph = AppGraph(
            filesDir,
            rectifier = rectifier,
            speaker = speaker,
            cutVerifier = object : CutVerifier {
                override fun check(planned: Layout, before: ClothRecord, after: ClothRecord) =
                    cutVerifier.check(planned, before, after).also { cutChecks++ }
            },
        )
        val walk = OrderWalk(graph)
        var cutAttempts = 0
        walk.run { step ->
            if (step == WalkStep.CUT) {
                when (++cutAttempts) {
                    1 -> rectifier.result = refusal
                    2 -> {
                        val id = checkNotNull(walk.orderId.value)
                        assertEquals(emptyList(), speaker.said)
                        assertEquals(0, cutChecks)
                        assertEquals(false, graph.orders.timeline(id).first().any { it.type == EventType.CUT_RECORDED })
                        rectifier.result = Canned.plan
                    }
                    else -> error("Unexpected third cut attempt")
                }
            }
        }
        val id = checkNotNull(walk.orderId.value)
        val rows = OrderRunLog(graph.runLog).availableRows(id)
        assertEquals(
            List(3) {
                listOf(R.string.log_capture_gate, R.string.log_rectify)
            }.flatten(),
            rows.map { it.kind },
        )
        assertEquals(List(6) { if (it == 3) R.string.log_refused else R.string.log_passed }, rows.map { it.status })
        assertEquals(2, cutAttempts)
        assertEquals(1, cutChecks)
        assertEquals(1, graph.orders.timeline(id).first().count { it.type == EventType.CUT_RECORDED })
    }

    private class ReachedRead : RuntimeException()
}
