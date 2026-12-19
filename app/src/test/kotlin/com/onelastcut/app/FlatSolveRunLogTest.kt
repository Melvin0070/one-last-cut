package com.onelastcut.app

import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.CaptureId
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.LogEntry
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.SolvePiece
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VariantId
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.model.VerdictKind
import com.onelastcut.core.model.fakes.FakeRunLog
import com.onelastcut.orders.RunLogWriteFailure
import com.onelastcut.orders.openRunLog
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class FlatSolveRunLogTest {
    private val order = OrderId("solve-order")
    private val variant = VariantId("as_ordered")
    private val budget = Budget(5_000, 200_000)

    @Test
    fun `completed flat solves remain in viewer order after reopening Room`() = runBlocking<Unit> {
        val context = RuntimeEnvironment.getApplication()
        val failures = ConcurrentLinkedQueue<RunLogWriteFailure>()
        val other = OrderId("another-order")
        // A test-only identifier checks passthrough. No camera or rectifier produced this problem.
        val capture = CaptureId("solve-capture")
        val writer = Job()
        val (ownEntries, otherEntry) = try {
            val log = openRunLog(context, CoroutineScope(writer)) { failures.add(it) }
            var tick = 3L
            val solver = FlatSolveRunLog(
                log,
                clock = object : Clock {
                    override fun now() = Instant.fromEpochSeconds(tick--)
                },
            )
            // A 6 x 6 rectangle has a safe lattice placement on the 42 x 22 cloth.
            val fit = assertIs<Verdict.Fits>(solver.decide(order, variant, problem, budget, capture))
            assertEquals(Proof.SAFE_LAYOUT, fit.basis.proof)
            val unrelated = assertIs<Verdict.Fits>(solver.decide(other, variant, problem, budget))
            val unresolved = assertIs<Verdict.Unresolved>(solver.decide(order, variant, problem, Budget(0, 0)))
            assertEquals(Proof.INCOMPLETE, unresolved.basis.proof)

            // record() is enqueue-only. Wait for the final write to be observable before closing the writer.
            val committed = withTimeout(10_000) { log.forOrder(order).first { it.size >= 2 } }
            val expected = listOf(
                LogEntry.Solve(
                    Instant.fromEpochSeconds(3), order, capture, variant, "BitLayoutSolver (unversioned)",
                    fit.basis, FoldScheme.FLAT, 1, VerdictKind.FITS, fit.minClearance, null, false,
                ),
                LogEntry.Solve(
                    Instant.fromEpochSeconds(1), order, null, variant, "BitLayoutSolver (unversioned)",
                    unresolved.basis, FoldScheme.FLAT, 1, VerdictKind.UNRESOLVED, null, null, false,
                ),
            )
            assertEquals(expected, committed)
            val foreign = assertIs<LogEntry.Solve>(log.forOrder(other).first().single())
            assertEquals(other, foreign.orderId)
            assertEquals(unrelated.basis, foreign.basis)
            assertNull(foreign.captureId)
            expected to foreign
        } finally {
            writer.cancelAndJoin()
        }

        val reader = Job()
        try {
            val reopened = openRunLog(context, CoroutineScope(reader)) { failures.add(it) }
            val viewer = OrderRunLog(reopened)
            withTimeout(10_000) {
                assertEquals(ownEntries, reopened.forOrder(order).first())
                assertEquals(listOf(otherEntry), reopened.forOrder(other).first())
                assertEquals(
                    listOf(
                        RunLogRow(
                            ownEntries[0].time,
                            R.string.log_solve,
                            details = listOf("FITS", "SAFE_LAYOUT", "FLAT"),
                        ),
                        RunLogRow(
                            ownEntries[1].time,
                            R.string.log_solve,
                            details = listOf("UNRESOLVED", "INCOMPLETE", "FLAT"),
                        ),
                    ),
                    viewer.availableRows(order),
                )
                assertEquals(emptyList(), viewer.availableRows(OrderId("absent")))
            }
        } finally {
            reader.cancelAndJoin()
        }
        assertEquals(emptyList(), failures.toList())
    }

    @Test
    fun `capture rectification and solver modules share persisted viewer order`() = runBlocking<Unit> {
        val context = RuntimeEnvironment.getApplication()
        val failures = ConcurrentLinkedQueue<RunLogWriteFailure>()
        val writer = Job()
        val capturedOrder = try {
            val log = openRunLog(context, CoroutineScope(writer)) { failures.add(it) }
            var tick = 4L
            val walk = OrderWalk(
                AppGraph(context.filesDir, runLog = log),
                object : Clock {
                    override fun now() = Instant.fromEpochSeconds(tick--)
                },
            )
            try {
                walk.run { if (it == WalkStep.READ) throw ReachedRead() }
            } catch (_: ReachedRead) {
            }
            val id = checkNotNull(walk.orderId.value)
            val solver = FlatSolveRunLog(
                log,
                object : Clock {
                    override fun now() = Instant.fromEpochSeconds(1)
                },
            )
            assertIs<Verdict.Fits>(solver.decide(id, variant, problem, budget))
            // Wait for enqueue-only writes before closing; the unscoped self-test must stay out of the order.
            withTimeout(10_000) { log.forOrder(id).first { it.size == 3 } }
            id
        } finally {
            writer.cancelAndJoin()
        }

        val reader = Job()
        try {
            val reopened = openRunLog(context, CoroutineScope(reader)) { failures.add(it) }
            assertEquals(
                listOf(
                    RunLogRow(Instant.fromEpochSeconds(2), R.string.log_capture_gate, R.string.log_passed),
                    RunLogRow(Instant.fromEpochSeconds(1), R.string.log_rectify, R.string.log_passed),
                    RunLogRow(
                        Instant.fromEpochSeconds(1), R.string.log_solve,
                        details = listOf("FITS", "SAFE_LAYOUT", "FLAT"),
                    ),
                ),
                withTimeout(10_000) { OrderRunLog(reopened).availableRows(capturedOrder) },
            )
        } finally {
            reader.cancelAndJoin()
        }
        assertEquals(emptyList(), failures.toList())
    }

    private class ReachedRead : RuntimeException()

    @Test
    fun `already cancelled caller cannot publish a solve record`() = runBlocking<Unit> {
        val log = FakeRunLog()
        var returned = false
        val child = launch(start = CoroutineStart.UNDISPATCHED) {
            coroutineContext[Job]!!.cancel()
            FlatSolveRunLog(log).decide(order, variant, problem, budget)
            returned = true
        }
        child.join()
        assertFalse(returned)
        assertEquals(emptyList(), log.forOrder(order).first())
    }

    private val problem = Problem(
        cloth = rectangle(-1, -1, 41, 21),
        holes = emptyList(),
        edgeGuard = List(4) { Um(1) },
        flaws = emptyList(),
        bands = emptyList(),
        repeat = PrintRepeat.None,
        pieces = listOf(
            SolvePiece(PieceId("panel"), rectangle(2, 2, 8, 8), setOf(Turn.DEG_0), emptyList(), null, null),
        ),
        pieceGap = Um(2),
        grid = Um(10),
        links = emptyList(),
    )

    private fun rectangle(left: Long, top: Long, right: Long, bottom: Long) = PolygonUm(
        listOf(left to top, right to top, right to bottom, left to bottom).map { (x, y) -> PointUm(Um(x), Um(y)) },
    )
}
