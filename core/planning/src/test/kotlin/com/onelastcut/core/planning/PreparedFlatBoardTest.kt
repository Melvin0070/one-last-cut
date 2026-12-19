package com.onelastcut.core.planning

import com.onelastcut.core.model.BorderChoice
import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.LayoutSolver
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.SolvePiece
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Variant
import com.onelastcut.core.model.VariantId
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.solver.BitLayoutSolver
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.single
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class PreparedFlatBoardTest {
    private val budget = PreparedFlatBoardBudget(10_000, Budget(5_000, 100_000), workers = 2)
    private val baseline = input(36)
    private val first = ApprovedFlatVariant(variant("first", 16), input(16))
    private val second = ApprovedFlatVariant(variant("second", 26), input(26))

    @Test
    fun `actual solver streams baseline then exact variant witnesses`() = runBlocking<Unit> {
        val updates = preparedFlatBoard(baseline, listOf(first, second), budget).toList()
            .map { assertIs<PreparedFlatBoard.Snapshot>(it) }
        assertEquals(3, updates.size)
        assertEquals(baseline, updates.first().asOrdered.problem)
        val miss = assertIs<Verdict.NoFit>(solved(updates.first().asOrdered).verdict)
        assertEquals(Proof.NONE_ANYWHERE, miss.basis.proof)
        assertTrue(updates.first().variants.all { it.row.state == FlatRowState.Pending })
        assertTrue(updates.all { it.variants.map { row -> row.variant } == listOf(first.variant, second.variant) })
        for ((approved, row) in listOf(first, second).zip(updates.last().variants)) {
            assertEquals(approved.problem, row.row.problem)
            val fit = assertIs<Verdict.Fits>(solved(row.row).verdict)
            assertEquals(Proof.SAFE_LAYOUT, fit.basis.proof)
            val direct = assertIs<Verdict.Fits>(BitLayoutSolver().decide(approved.problem, budget.perSolve))
            assertEquals(direct.layout, fit.layout)
        }
    }

    @Test
    fun `invalid authorization or changed safety context is rejected without solving`() = runBlocking<Unit> {
        val forbidden = scriptedSolver { _, _ -> error("Solver must not run") }
        val invalidVariants = listOf(
            listOf(first, first),
            listOf(first.copy(variant = first.variant.copy(border = BorderChoice("unbound")))),
            listOf(first.copy(problem = first.problem.copy(edgeGuard = List(4) { Um(0) }))),
            listOf(first.copy(problem = first.problem.copy(repeat = PrintRepeat.None))),
        )
        for (variants in invalidVariants) {
            assertIs<PreparedFlatBoard.Unsupported>(
                preparedFlatBoard(baseline, variants, budget, forbidden, TestTimeSource()).single(),
            )
        }
    }

    @Test
    fun `board deadline leaves remaining rows explicitly not decided`() = runBlocking<Unit> {
        val clock = TestTimeSource()
        val solver = scriptedSolver { problem, limit ->
            assertEquals(baseline, problem)
            assertEquals(500L, limit.millis)
            BitLayoutSolver().decide(problem, budget.perSolve).also { clock += 500.milliseconds }
        }
        val result = assertIs<PreparedFlatBoard.Snapshot>(
            preparedFlatBoard(baseline, listOf(first), budget.copy(boardMillis = 500), solver, clock).toList().last(),
        )
        assertIs<FlatRowState.NotDecided>(result.asOrdered.state)
        assertIs<FlatRowState.NotDecided>(result.variants.single().row.state)
    }

    @Test
    fun `completion order streams without changing display order and collector cancellation stops active work`() =
        runBlocking<Unit> {
            val started = CompletableDeferred<Unit>()
            val cancelled = CompletableDeferred<Unit>()
            val solver = scriptedSolver { problem, limit ->
                when (problem) {
                    first.problem -> try {
                        started.complete(Unit)
                        awaitCancellation()
                    } finally {
                        cancelled.complete(Unit)
                    }
                    second.problem -> {
                        started.await()
                        BitLayoutSolver().decide(problem, limit)
                    }
                    else -> BitLayoutSolver().decide(problem, limit)
                }
            }
            val updates = withTimeout(5_000) {
                preparedFlatBoard(baseline, listOf(first, second), budget, solver, TestTimeSource())
                    .take(2).toList()
            }
            val secondUpdate = assertIs<PreparedFlatBoard.Snapshot>(updates.last())
            assertEquals(listOf(first.variant, second.variant), secondUpdate.variants.map { it.variant })
            assertEquals(FlatRowState.Pending, secondUpdate.variants.first().row.state)
            assertIs<Verdict.Fits>(solved(secondUpdate.variants.last().row).verdict)
            assertTrue(cancelled.isCompleted)
        }

    @Test
    fun `subsequent caller mutation cannot retarget an approved witness`() = runBlocking<Unit> {
        val turns = mutableSetOf(Turn.DEG_0)
        val piece = first.problem.pieces.single().copy(turns = turns)
        val variants = mutableListOf(first.copy(problem = first.problem.copy(pieces = listOf(piece))))
        val updates = preparedFlatBoard(baseline, variants, budget).onEach {
            variants.clear()
            turns.clear()
        }.toList()
        val row = assertIs<PreparedFlatBoard.Snapshot>(updates.last()).variants.single().row
        assertEquals(first.problem, row.problem)
        assertIs<Verdict.Fits>(solved(row).verdict)
    }

    @Test
    fun `worker cap queues additional rows until a worker returns`() = runBlocking<Unit> {
        val active = AtomicInteger()
        val entered = AtomicInteger()
        val twoStarted = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val third = ApprovedFlatVariant(variant("third", 6), input(6))
        val solver = scriptedSolver { problem, limit ->
            if (problem != baseline) {
                val count = active.incrementAndGet()
                try {
                    assertTrue(count <= 2)
                    if (entered.incrementAndGet() == 2) twoStarted.complete(Unit)
                    release.await()
                } finally {
                    active.decrementAndGet()
                }
            }
            BitLayoutSolver().decide(problem, limit)
        }
        withTimeout(5_000) {
            coroutineScope {
                val consumer = async {
                    preparedFlatBoard(baseline, listOf(first, second, third), budget, solver, TestTimeSource())
                        .toList()
                }
                twoStarted.await()
                assertEquals(2, entered.get())
                release.complete(Unit)
                assertEquals(4, consumer.await().size)
            }
        }
        assertEquals(3, entered.get())
        assertEquals(0, active.get())
    }

    @Test
    fun `actual unresolved variant retains scope without a decided label`() = runBlocking<Unit> {
        val oneNode = budget.copy(perSolve = budget.perSolve.copy(nodes = 1))
        val rows = assertIs<PreparedFlatBoard.Snapshot>(
            preparedFlatBoard(baseline, listOf(first), oneNode).toList().last(),
        )
        val row = rows.variants.single().row
        val undecided = assertIs<FlatRowState.NotDecided>(row.state)
        val evidence = requireNotNull(undecided.evidence)
        assertEquals(first.problem, evidence.problem)
        assertEquals(Proof.INCOMPLETE, assertIs<Verdict.Unresolved>(evidence.verdict).basis.proof)
    }

    private fun scriptedSolver(block: suspend (Problem, Budget) -> Verdict) = object : LayoutSolver {
        override suspend fun decide(problem: Problem, budget: Budget): Verdict = block(problem, budget)
    }

    private fun solved(row: FlatBoardRow): FlatSolve =
        assertIs<FlatRowState.Solved>(row.state).evidence.also { assertEquals(row.problem, it.problem) }

    private fun input(width: Long) = Problem(
        rect(-1, -1, 31, 41), emptyList(), List(4) { Um(1) }, emptyList(), emptyList(),
        PrintRepeat.Irregular,
        listOf(SolvePiece(PieceId("sleeve"), rect(2, 2, width + 2, 8), setOf(Turn.DEG_0), emptyList(), null, null)),
        Um(3), Um(10), emptyList(),
    )

    private fun variant(id: String, length: Long) = Variant(VariantId(id), Um(length), null, null)

    private fun rect(x0: Long, y0: Long, x1: Long, y1: Long) = PolygonUm(
        listOf(PointUm(Um(x0), Um(y0)), PointUm(Um(x1), Um(y0)), PointUm(Um(x1), Um(y1)), PointUm(Um(x0), Um(y1))),
    )
}
