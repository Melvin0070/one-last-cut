package com.onelastcut.ml

import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal sealed interface SessionResult<out T> {
    data class Ok<T>(val value: T) : SessionResult<T>
    data object Closed : SessionResult<Nothing>
    data class LoadFailed(val cause: IOException) : SessionResult<Nothing>
    data class RunFailed(val cause: IOException, val cleanupFailure: IOException?) : SessionResult<Nothing>
    data class ReleaseFailed(val cause: IOException) : SessionResult<Nothing>
}

/**
 * Report expected operation failures as [IOException]. Ownership transfers only on normal return
 * from load; the client cleans up partial loads, including on cancellation. A run must not return
 * or throw while the backend still uses the handle. Outputs must remain valid after release.
 * Client methods must not re-enter the session.
 */
internal interface ModelSessionClient<Model : Any, in Input, out Output> {
    suspend fun load(): Model
    suspend fun run(model: Model, input: Input): Output
    fun release(model: Model)
}

/**
 * Owns one model for one foreground flow. Use the inference worker as [dispatcher]. The caller
 * owns idle scheduling ([expireIdle]) and must await [close] before tearing down the dispatcher.
 * There is no background job. Idle age starts on successful invocation completion, not at load
 * or invocation start. [monotonicMillis] must be monotonic and non-throwing.
 */
internal class ModelSession<Model : Any, Input, Output>(
    private val dispatcher: CoroutineDispatcher,
    private val monotonicMillis: () -> Long,
    private val client: ModelSessionClient<Model, Input, Output>,
) {
    private val gate = Mutex()
    private val departing = AtomicBoolean()
    private var loaded: Model? = null
    private var lastUsedMillis = 0L
    private var releaseFailure: IOException? = null
    private var unexpectedReleaseFailure: Throwable? = null

    suspend fun run(input: Input, releaseAfter: Boolean = false): SessionResult<Output> = withContext(dispatcher) {
        gate.withLock {
            val result = runLocked(input)
            if (releaseAfter && result is SessionResult.Ok) {
                releaseLoaded()?.let { SessionResult.ReleaseFailed(it) } ?: result
            } else {
                result
            }
        }
    }

    private suspend fun runLocked(input: Input): SessionResult<Output> {
        releaseFailure?.let { return SessionResult.ReleaseFailed(it) }
        if (departing.get()) return SessionResult.Closed
        if (isIdle()) releaseLoaded()?.let { return SessionResult.ReleaseFailed(it) }
        if (departing.get()) return SessionResult.Closed
        val model = loaded ?: try {
            client.load().also { loaded = it }
        } catch (failure: IOException) {
            currentCoroutineContext().ensureActive()
            return SessionResult.LoadFailed(failure)
        }
        try {
            currentCoroutineContext().ensureActive()
            if (departing.get()) return SessionResult.Closed
            val output = client.run(model, input)
            currentCoroutineContext().ensureActive()
            lastUsedMillis = monotonicMillis()
            return if (departing.get()) SessionResult.Closed else SessionResult.Ok(output)
        } catch (failure: Throwable) {
            // Failed or interrupted invocations must not leave reusable handles.
            val cleanup = try {
                releaseLoaded()
            } catch (unexpected: Throwable) {
                if (failure !== unexpected) unexpected.addSuppressed(failure)
                throw unexpected
            }
            if (failure is IOException) {
                currentCoroutineContext().ensureActive()
                return SessionResult.RunFailed(failure, cleanup)
            }
            if (cleanup != null) failure.addSuppressed(cleanup)
            throw failure
        }
    }

    suspend fun expireIdle(): SessionResult<Boolean> = withContext(dispatcher) {
        gate.withLock {
            releaseFailure?.let { return@withLock SessionResult.ReleaseFailed(it) }
            if (departing.get()) return@withLock SessionResult.Closed
            if (!isIdle()) return@withLock SessionResult.Ok(false)
            releaseLoaded()?.let { SessionResult.ReleaseFailed(it) } ?: SessionResult.Ok(true)
        }
    }

    suspend fun close(): SessionResult<Unit> {
        // Publish departure before queueing so even earlier waiters cannot start another invocation.
        departing.set(true)
        return discard()
    }

    /** Unload without forbidding a later load. The owner serializes delivery and discard. */
    suspend fun discard(): SessionResult<Unit> = withContext(NonCancellable + dispatcher) {
        gate.withLock {
            unexpectedReleaseFailure?.let { throw it }
            (releaseFailure ?: releaseLoaded())?.let { SessionResult.ReleaseFailed(it) } ?: SessionResult.Ok(Unit)
        }
    }

    private fun isIdle(): Boolean = loaded != null && monotonicMillis() - lastUsedMillis >= IDLE_MILLIS

    private fun releaseLoaded(): IOException? {
        val model = loaded ?: return null
        loaded = null
        try {
            client.release(model)
        } catch (failure: IOException) {
            releaseFailure = failure
            return failure
        } catch (failure: Throwable) {
            unexpectedReleaseFailure = failure
            departing.set(true)
            throw failure
        }
        return null
    }

    private companion object {
        const val IDLE_MILLIS = 30_000L
    }
}
