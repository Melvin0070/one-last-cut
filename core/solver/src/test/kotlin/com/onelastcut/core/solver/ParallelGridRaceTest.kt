package com.onelastcut.core.solver

import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.Verdict
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class ParallelGridRaceTest {
    private val input = exactOnlyFixture().copy(cloth = rect(-5_000, -5_000, 25_000, 25_000))
    private val kernel = BitLayoutSolver()

    @Test
    fun `either decisive branch stops and joins an already running sibling`() = runBlocking<Unit> {
        for (winner in listOf(GridKind.CAUTIOUS, GridKind.GENEROUS)) {
            val candidate = if (winner == GridKind.CAUTIOUS) {
                input
            } else {
                problem(rect(0, 0, 60_000, 60_000), List(2) { rect(0, 0, 55_000, 55_000) }, 10_000)
            }
            val started = CompletableDeferred<Unit>()
            val stopped = CompletableDeferred<Unit>()
            val limit = Limit(budget)
            val result = withTimeout(5_000) {
                parallelGridStage(candidate, limit) { kind, local ->
                    if (kind == winner) {
                        started.await()
                        kernel.searchBranch(candidate, local, emptyList(), kind)
                    } else {
                        try {
                            local.step()
                            started.complete(Unit)
                            awaitCancellation()
                        } finally {
                            assertEquals("Search cancelled", assertFailsWith<Refusal> { local.poll() }.message)
                            stopped.complete(Unit)
                        }
                    }
                }
            }
            if (winner == GridKind.CAUTIOUS) assertIs<Verdict.Fits>(result) else assertIs<Verdict.NoFit>(result)
            assertTrue(stopped.isCompleted)
            assertEquals(limit.nodes, result.basis.nodes)
            assertTrue(result.basis.nodes >= 2)
        }
    }

    @Test
    fun `finished last node remains eligible after sibling cannot reserve another`() = runBlocking<Unit> {
        val taken = CompletableDeferred<Unit>()
        val refused = CompletableDeferred<Unit>()
        val limit = Limit(Budget(10_000, 1))
        val result = withTimeout(5_000) {
            parallelGridStage(input, limit) { kind, local ->
                if (kind == GridKind.GENEROUS) {
                    local.step()
                    taken.complete(Unit)
                    refused.await()
                    BranchResult.Exhausted
                } else {
                    taken.await()
                    try {
                        local.step()
                        error("Reserved the same final node twice")
                    } finally {
                        refused.complete(Unit)
                    }
                }
            }
        }
        assertEquals(1L, assertIs<Verdict.NoFit>(result).basis.nodes)
    }

    @Test
    fun `simultaneous reservations share one cap`() = runBlocking<Unit> {
        val ready = List(2) { CompletableDeferred<Unit>() }
        val limit = Limit(Budget(10_000, 100))
        val result = withTimeout(5_000) {
            parallelGridStage(input, limit) { kind, local ->
                val index = if (kind == GridKind.CAUTIOUS) 0 else 1
                ready[index].complete(Unit)
                ready[1 - index].await()
                repeat(101) { local.step() }
                error("Overshot the shared node cap")
            }
        }
        val unresolved = assertIs<Verdict.Unresolved>(result)
        assertEquals("Node budget exhausted", unresolved.reason)
        assertEquals(100L, unresolved.basis.nodes)
    }

    @Test
    fun `neither a cautious miss nor a generous witness settles a failed peer`() = runBlocking<Unit> {
        for (failed in listOf(GridKind.CAUTIOUS, GridKind.GENEROUS)) {
            val result = parallelGridStage(input, Limit(budget)) { kind, _ ->
                when (kind) {
                    failed -> error("Injected branch failure")
                    GridKind.CAUTIOUS -> BranchResult.Exhausted
                    else -> BranchResult.RelaxedWitness
                }
            }
            assertEquals(Proof.INCOMPLETE, assertIs<Verdict.Unresolved>(result).basis.proof)
        }
    }

    @Test
    fun `shared deadline expiring while joining a loser vetoes an otherwise complete proof`() = runBlocking<Unit> {
        val clock = AtomicLong()
        val started = CompletableDeferred<Unit>()
        val limit = Limit(Budget(1, 5), clock::get)
        val result = withTimeout(5_000) {
            parallelGridStage(input, limit) { kind, _ ->
                if (kind == GridKind.GENEROUS) {
                    started.await()
                    BranchResult.Exhausted
                } else {
                    try {
                        started.complete(Unit)
                        awaitCancellation()
                    } finally {
                        clock.set(1_000_000)
                    }
                }
            }
        }
        assertEquals("Time budget exhausted", assertIs<Verdict.Unresolved>(result).reason)
    }

    @Test
    fun `caller cancellation stops both children without returning a verdict`() = runBlocking<Unit> {
        val started = List(2) { CompletableDeferred<Unit>() }
        val stopped = List(2) { CompletableDeferred<Unit>() }
        val task = async {
            parallelGridStage(input, Limit(budget)) { kind, local ->
                val index = if (kind == GridKind.CAUTIOUS) 0 else 1
                try {
                    started[index].complete(Unit)
                    awaitCancellation()
                } finally {
                    assertFailsWith<Refusal> { local.poll() }
                    stopped[index].complete(Unit)
                }
            }
        }
        withTimeout(5_000) {
            started.forEach { it.await() }
            task.cancelAndJoin()
        }
        assertFailsWith<CancellationException> { task.await() }
        assertTrue(stopped.all { it.isCompleted })
    }
}
