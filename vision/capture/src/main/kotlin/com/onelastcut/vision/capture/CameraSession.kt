package com.onelastcut.vision.capture

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Transport state only. Ready means the use cases are bound, not that any measurement gate passed. */
sealed interface CameraSessionState {
    data object Idle : CameraSessionState
    data object Starting : CameraSessionState
    data object Ready : CameraSessionState
    data object Capturing : CameraSessionState
    data class Failed(val reason: CameraFailure) : CameraSessionState
}

enum class CameraFailure { NOT_READY, BUSY, CANCELLED, PERMISSION, PROVIDER, BIND, CAMERA, STILL }

sealed interface CameraOutcome<out T> {
    data class Available<T>(val value: T) : CameraOutcome<T>
    data class Failed(val reason: CameraFailure) : CameraOutcome<Nothing>
}

/** Backend calls and callbacks are confined to the same thread as the session. */
internal interface CameraBackend<T> {
    fun request(callback: (CameraOutcome<CameraBinder<T>>) -> Unit)
}

internal fun interface CameraBinder<T> {
    fun bind(onError: (CameraFailure) -> Unit): CameraOutcome<CameraBinding<T>>
}

internal interface CameraBinding<T> {
    fun takePicture(callback: (CameraOutcome<T>) -> Unit)
    fun focus(xShare: Float, yShare: Float) = Unit
    fun unbind()
}

internal class CameraSession<T>(private val backend: CameraBackend<T>) {
    private val mutableState = MutableStateFlow<CameraSessionState>(CameraSessionState.Idle)
    val state: StateFlow<CameraSessionState> = mutableState.asStateFlow()
    private var generation = 0L
    private var binding: CameraBinding<T>? = null
    private var shot: ((CameraOutcome<T>) -> Unit)? = null

    fun start() {
        if (state.value != CameraSessionState.Idle && state.value !is CameraSessionState.Failed) return
        val attempt = ++generation
        mutableState.value = CameraSessionState.Starting
        if (generation != attempt) return
        backend.request { result ->
            if (generation != attempt || state.value != CameraSessionState.Starting) return@request
            when (result) {
                is CameraOutcome.Failed -> finish(result)
                is CameraOutcome.Available -> bind(attempt, result.value)
            }
        }
    }

    fun takePicture(callback: (CameraOutcome<T>) -> Unit) {
        val active = binding
        when {
            shot != null -> callback(CameraOutcome.Failed(CameraFailure.BUSY))
            active == null -> callback(CameraOutcome.Failed(CameraFailure.NOT_READY))
            else -> {
                val attempt = generation
                shot = callback
                mutableState.value = CameraSessionState.Capturing
                if (generation != attempt) return
                active.takePicture { result ->
                    if (generation == attempt) finish(result)
                }
            }
        }
    }

    fun focus(xShare: Float, yShare: Float) {
        if (state.value == CameraSessionState.Ready) binding?.focus(xShare, yShare)
    }

    fun stop() = finish(CameraOutcome.Failed(CameraFailure.CANCELLED), CameraSessionState.Idle)

    private fun bind(attempt: Long, binder: CameraBinder<T>) {
        when (
            val result = binder.bind { reason ->
                if (generation == attempt) finish(CameraOutcome.Failed(reason))
            }
        ) {
            is CameraOutcome.Available -> {
                // A backend may report an error during bind itself.
                if (generation != attempt) {
                    result.value.unbind()
                } else {
                    binding = result.value
                    mutableState.value = CameraSessionState.Ready
                }
            }
            is CameraOutcome.Failed -> if (generation == attempt) finish(result)
        }
    }

    private fun finish(
        result: CameraOutcome<T>,
        terminalState: CameraSessionState = when (result) {
            is CameraOutcome.Available -> CameraSessionState.Idle
            is CameraOutcome.Failed -> CameraSessionState.Failed(result.reason)
        },
    ) {
        // Cancel the attempt before unbind: CameraX can call back while closing use cases.
        ++generation
        val active = binding
        val callback = shot
        binding = null
        shot = null
        active?.unbind()
        mutableState.value = terminalState
        callback?.invoke(result)
    }
}
