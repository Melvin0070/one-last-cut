package com.onelastcut.ml

import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

@OptIn(ExperimentalCoroutinesApi::class)
class ModelSessionTest {
    @Test
    fun `reuse resets idle age and exact boundary expires only the current handle`() = runTest {
        val fake = Client().apply { duringRun = { delay(45_000) } }
        val session = session(fake)
        assertEquals(SessionResult.Ok("1:a"), session.run("a"))
        testScheduler.advanceTimeBy(29_999)
        assertEquals(SessionResult.Ok(false), session.expireIdle())
        assertEquals(SessionResult.Ok("1:b"), session.run("b"))
        testScheduler.advanceTimeBy(29_999)
        assertEquals(SessionResult.Ok(false), session.expireIdle())
        testScheduler.advanceTimeBy(1)
        assertEquals(SessionResult.Ok(true), session.expireIdle())
        assertEquals(SessionResult.Ok(false), session.expireIdle())
        assertEquals(SessionResult.Ok("2:c"), session.run("c"))
        assertEquals(SessionResult.Ok(Unit), session.close())
        assertEquals(SessionResult.Ok(Unit), session.close())
        assertEquals(SessionResult.Closed, session.run("d"))
        assertEquals(listOf("load:1", "run:1:a", "run:1:b", "release:1", "load:2", "run:2:c", "release:2"), fake.events)
    }

    @Test
    fun `departure rejects queued runs and waits for cancelled invocation to leave before cleanup`() = runTest {
        val finish = CompletableDeferred<Unit>()
        val fake = Client().apply {
            duringRun = { withContext(NonCancellable) { finish.await() } }
        }
        val session = session(fake)
        val active = async { session.run("active") }
        runCurrent()
        val queued = async { session.run("queued") }
        val closing = async { session.close() }
        runCurrent()
        active.cancel()
        closing.cancel()
        runCurrent()
        assertEquals(listOf("load:1", "run:1:active"), fake.events)
        assertFalse(closing.isCompleted)
        finish.complete(Unit)
        runCurrent()
        assertTrue(active.isCancelled)
        assertTrue(closing.isCancelled)
        assertEquals(SessionResult.Closed, queued.await())
        assertEquals(SessionResult.Ok(Unit), session.close())
        assertEquals(listOf("load:1", "run:1:active", "release:1"), fake.events)
    }

    @Test
    fun `close racing a load failure never invokes or releases an untransferred handle`() = runTest {
        val finish = CompletableDeferred<Unit>()
        val fault = IOException("load failed")
        val fake = Client().apply {
            duringLoad = {
                finish.await()
                throw fault
            }
        }
        val session = session(fake)
        val loading = async { session.run("unused") }
        runCurrent()
        val closing = async { session.close() }
        runCurrent()
        finish.complete(Unit)
        assertSame(fault, assertIs<SessionResult.LoadFailed>(loading.await()).cause)
        assertEquals(SessionResult.Ok(Unit), closing.await())
        assertEquals(listOf("load:1"), fake.events)
    }

    @Test
    fun `close during successful load releases the transferred handle without running it`() = runTest {
        val finish = CompletableDeferred<Unit>()
        val fake = Client().apply { duringLoad = { finish.await() } }
        val session = session(fake)
        val loading = async { session.run("unused") }
        runCurrent()
        val closing = async { session.close() }
        runCurrent()
        assertFalse(closing.isCompleted)
        assertEquals(listOf("load:1"), fake.events)
        finish.complete(Unit)
        assertEquals(SessionResult.Closed, loading.await())
        assertEquals(SessionResult.Ok(Unit), closing.await())
        assertEquals(SessionResult.Closed, session.run("after"))
        assertEquals(listOf("load:1", "release:1"), fake.events)
    }

    @Test
    fun `cancellation alone retires the active handle and next run loads a new one`() = runTest {
        val finish = CompletableDeferred<Unit>()
        val fake = Client().apply { duringRun = { finish.await() } }
        val session = session(fake)
        val active = async { session.run("active") }
        runCurrent()
        active.cancel()
        active.join()
        assertEquals(listOf("load:1", "run:1:active", "release:1"), fake.events)
        finish.complete(Unit)
        assertEquals(SessionResult.Ok("2:next"), session.run("next"))
        assertEquals(SessionResult.Ok(Unit), session.close())
        assertEquals(listOf("load:1", "run:1:active", "release:1", "load:2", "run:2:next", "release:2"), fake.events)
    }

    @Test
    fun `run and cleanup failures are preserved and a failed release poisons the owner`() = runTest {
        val invocation = IOException("run failed")
        val cleanup = IOException("release failed")
        val fake = Client().apply {
            duringRun = { throw invocation }
            releaseFailure = cleanup
        }
        val session = session(fake)
        val result = assertIs<SessionResult.RunFailed>(session.run("a"))
        assertSame(invocation, result.cause)
        assertSame(cleanup, result.cleanupFailure)
        assertEquals(SessionResult.ReleaseFailed(cleanup), session.run("b"))
        assertEquals(SessionResult.ReleaseFailed(cleanup), session.close())
        assertEquals(listOf("load:1", "run:1:a", "release:1"), fake.events)
    }

    @Test
    fun `unexpected release exception is never retried or acknowledged as successful`() = runTest {
        val fault = IllegalStateException("release contract violated")
        val fake = Client().apply { releaseFailure = fault }
        val session = session(fake)
        assertEquals(SessionResult.Ok("1:a"), session.run("a"))
        repeat(2) {
            assertEquals(fault.message, assertFailsWith<IllegalStateException> { session.close() }.message)
        }
        assertEquals(SessionResult.Closed, session.run("after"))
        assertEquals(listOf("load:1", "run:1:a", "release:1"), fake.events)
    }

    private fun TestScope.session(client: Client) =
        ModelSession(StandardTestDispatcher(testScheduler), { testScheduler.currentTime }, client)

    private class Client : ModelSessionClient<Int, String, String> {
        val events = mutableListOf<String>()
        var duringLoad: suspend () -> Unit = {}
        var duringRun: suspend () -> Unit = {}
        var releaseFailure: Exception? = null
        private var loads = 0
        private var running = false

        override suspend fun load(): Int {
            val handle = ++loads
            events += "load:$handle"
            duringLoad()
            return handle
        }

        override suspend fun run(model: Int, input: String): String {
            check(!running)
            running = true
            events += "run:$model:$input"
            try {
                duringRun()
                return "$model:$input"
            } finally {
                running = false
            }
        }

        override fun release(model: Int) {
            check(!running)
            events += "release:$model"
            releaseFailure?.let { throw it }
        }
    }
}
