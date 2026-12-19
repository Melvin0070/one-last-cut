package com.onelastcut.vision.capture

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CameraSessionTest {
    private val backend = FakeBackend()
    private val session = CameraSession(backend)
    private val old = FakeBinding()
    private val current = FakeBinding()
    private val shots = mutableListOf<CameraOutcome<String>>()

    @Test
    fun stopUnbindsBeforeReturningWithoutWaitingForStill() {
        start(old)
        session.takePicture {
            assertFalse(old.bound)
            shots += it
        }
        session.stop()
        assertEquals(1, old.unbinds)
        assertEquals(listOf<CameraOutcome<String>>(CameraOutcome.Failed(CameraFailure.CANCELLED)), shots)
        old.still(CameraOutcome.Available("late"))
        session.stop()
        assertEquals(1, shots.size)
        assertEquals(1, old.unbinds)
        assertEquals(CameraSessionState.Idle, session.state.value)
    }

    @Test
    fun lateProviderCannotBindAfterStopOrDisturbRestart() {
        session.start()
        session.stop()
        backend.deliver(0, old)
        session.start()
        backend.deliver(0, old)
        backend.deliver(1, current)
        backend.fail(0, CameraFailure.PROVIDER)
        assertFalse(old.bound)
        assertTrue(current.bound)
        assertEquals(CameraSessionState.Ready, session.state.value)
    }

    @Test
    fun staleStillAndCameraErrorCannotAffectRestart() {
        start(old)
        session.takePicture(shots::add)
        session.stop()
        session.start()
        backend.deliver(1, current)
        session.takePicture(shots::add)
        old.still(CameraOutcome.Available("stale"))
        old.error(CameraFailure.CAMERA)
        assertEquals(CameraSessionState.Capturing, session.state.value)
        current.still(CameraOutcome.Available("new"))
        val cancelled = CameraOutcome.Failed(CameraFailure.CANCELLED)
        assertEquals(listOf(cancelled, CameraOutcome.Available("new")), shots)
        assertFalse(current.bound)
        assertEquals(CameraSessionState.Idle, session.state.value)
    }

    @Test
    fun providerCancellationAndBindRefusalAreTyped() {
        session.start()
        backend.fail(0, CameraFailure.CANCELLED)
        assertEquals(CameraSessionState.Failed(CameraFailure.CANCELLED), session.state.value)
        session.start()
        backend.requests.last()(
            CameraOutcome.Available(
                CameraBinder {
                    CameraOutcome.Failed(CameraFailure.PERMISSION)
                },
            ),
        )
        assertEquals(CameraSessionState.Failed(CameraFailure.PERMISSION), session.state.value)
    }

    @Test
    fun cameraErrorDuringStillUnbindsExactlyOnceBeforeReturningFailure() {
        start(old)
        session.takePicture {
            assertFalse(old.bound)
            shots += it
        }
        old.error(CameraFailure.CAMERA)
        old.still(CameraOutcome.Failed(CameraFailure.STILL))
        assertEquals(listOf<CameraOutcome<String>>(CameraOutcome.Failed(CameraFailure.CAMERA)), shots)
        assertEquals(1, old.unbinds)
        assertEquals(CameraSessionState.Failed(CameraFailure.CAMERA), session.state.value)
    }

    @Test
    fun previewReadinessDoesNotFireShutterAndManualCaptureRequiresAnActiveSession() {
        session.takePicture(shots::add)
        session.start()
        session.takePicture(shots::add)
        backend.deliver(0, old)
        assertEquals(0, old.shutterCalls)
        session.takePicture(shots::add)
        session.takePicture(shots::add)
        assertEquals(1, old.shutterCalls)
        old.still(CameraOutcome.Failed(CameraFailure.STILL))
        assertEquals(
            listOf(CameraFailure.NOT_READY, CameraFailure.NOT_READY, CameraFailure.BUSY, CameraFailure.STILL)
                .map<CameraFailure, CameraOutcome<String>> { CameraOutcome.Failed(it) },
            shots,
        )
        assertFalse(old.bound)
    }

    private fun start(binding: FakeBinding) {
        session.start()
        backend.deliver(0, binding)
        assertTrue(binding.bound)
    }

    private class FakeBackend : CameraBackend<String> {
        val requests = mutableListOf<(CameraOutcome<CameraBinder<String>>) -> Unit>()
        override fun request(callback: (CameraOutcome<CameraBinder<String>>) -> Unit) {
            requests += callback
        }

        fun deliver(index: Int, binding: FakeBinding) = requests[index](
            CameraOutcome.Available(
                CameraBinder { onError ->
                    binding.error = onError
                    binding.bound = true
                    CameraOutcome.Available(binding)
                },
            ),
        )

        fun fail(index: Int, reason: CameraFailure) = requests[index](CameraOutcome.Failed(reason))
    }

    private class FakeBinding : CameraBinding<String> {
        var bound = false
        var unbinds = 0
        var shutterCalls = 0
        lateinit var error: (CameraFailure) -> Unit
        lateinit var still: (CameraOutcome<String>) -> Unit

        override fun unbind() {
            bound = false
            unbinds++
        }

        override fun takePicture(callback: (CameraOutcome<String>) -> Unit) {
            shutterCalls++
            still = callback
        }
    }
}
