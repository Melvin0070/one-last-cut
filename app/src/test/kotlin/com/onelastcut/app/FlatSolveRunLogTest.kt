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
    fun `real flat solver results reach the current order Room report in submission order`() = runBlocking<Unit> {
        val owner = Job()
        val failures = ConcurrentLinkedQueue<RunLogWriteFailure>()
        try {
            val log = openRunLog(RuntimeEnvironment.getApplication(), CoroutineScope(owner)) { failures.add(it) }
            val other = OrderId("another-order")
            val capture = CaptureId("solve-capture")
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

            val entries = withTimeout(10_000) { log.forOrder(order).first { it.size >= 2 } }
            assertEquals(
                listOf(
                    LogEntry.Solve(
                        Instant.fromEpochSeconds(3), order, capture, variant, "BitLayoutSolver (unversioned)",
                        fit.basis, FoldScheme.FLAT, 1, VerdictKind.FITS, fit.minClearance, null, false,
                    ),
                    LogEntry.Solve(
                        Instant.fromEpochSeconds(1), order, null, variant, "BitLayoutSolver (unversioned)",
                        unresolved.basis, FoldScheme.FLAT, 1, VerdictKind.UNRESOLVED, null, null, false,
                    ),
                ),
                entries,
            )
            assertEquals(
                listOf(
                    RunLogRow(entries[0].time, R.string.log_solve, details = listOf("FITS", "SAFE_LAYOUT", "FLAT")),
                    RunLogRow(
                        entries[1].time,
                        R.string.log_solve,
                        details = listOf("UNRESOLVED", "INCOMPLETE", "FLAT"),
                    ),
                ),
                OrderRunLog(log).availableRows(order),
            )
            val foreign = assertIs<LogEntry.Solve>(log.forOrder(other).first().single())
            assertEquals(other, foreign.orderId)
            assertEquals(unrelated.basis, foreign.basis)
            assertNull(foreign.captureId)
            assertEquals(emptyList(), log.forOrder(OrderId("absent")).first())
            assertEquals(emptyList(), failures.toList())
        } finally {
            owner.cancelAndJoin()
        }
    }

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
