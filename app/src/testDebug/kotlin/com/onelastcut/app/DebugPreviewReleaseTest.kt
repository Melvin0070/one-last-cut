package com.onelastcut.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DebugPreviewReleaseTest {
    @Test
    fun `user pause can measure preview and later exit cannot replace it`() {
        val release = DebugPreviewRelease(DebugPreviewTrigger.PAUSE)
        release.cameraOpened()
        assertTrue(release.beginStop(DebugPreviewTrigger.PAUSE, previewReadyAndOpen = true, nowNanos = 30))
        assertEquals(DebugPreviewOutcome.Sample(20), release.cameraClosed(50))
        assertFalse(release.beginStop(DebugPreviewTrigger.EXIT, previewReadyAndOpen = true, nowNanos = 55))
        assertNull(release.cameraClosed(60))
        assertEquals(DebugPreviewOutcome.Sample(20), release.outcome)
    }

    @Test
    fun `no earlier CLOSED or OPEN from a no-longer-open preview can start a measurement`() {
        val release = DebugPreviewRelease(DebugPreviewTrigger.EXIT)
        assertNull(release.cameraClosed(10))
        release.cameraOpened()
        release.cameraNotOpen()
        assertFalse(release.beginStop(DebugPreviewTrigger.EXIT, previewReadyAndOpen = true, nowNanos = 30))
        assertEquals(DebugPreviewOutcome.Inconclusive(DebugPreviewReason.NOT_OPEN_PREVIEW), release.outcome)
        assertNull(release.cameraClosed(40))
    }

    @Test
    fun `unready session cannot use an observed OPEN`() {
        val release = DebugPreviewRelease(DebugPreviewTrigger.EXIT)
        release.cameraOpened()
        assertFalse(release.beginStop(DebugPreviewTrigger.EXIT, previewReadyAndOpen = false, nowNanos = 30))
        assertEquals(DebugPreviewOutcome.Inconclusive(DebugPreviewReason.NOT_OPEN_PREVIEW), release.outcome)
    }

    @Test
    fun `wrong stop trigger cannot arm or yield a later exit sample`() {
        val release = DebugPreviewRelease(DebugPreviewTrigger.EXIT)
        release.cameraOpened()
        assertFalse(release.beginStop(DebugPreviewTrigger.PAUSE, previewReadyAndOpen = true, nowNanos = 30))
        assertEquals(DebugPreviewOutcome.Inconclusive(DebugPreviewReason.WRONG_TRIGGER), release.outcome)
        release.cameraOpened()
        assertFalse(release.beginStop(DebugPreviewTrigger.EXIT, previewReadyAndOpen = true, nowNanos = 40))
        assertNull(release.cameraClosed(50))
    }

    @Test
    fun `camera error timeout or abort wins over late CLOSED`() {
        val reasons =
            listOf(DebugPreviewReason.CAMERA_ERROR, DebugPreviewReason.CLOSE_TIMEOUT, DebugPreviewReason.ABORTED)
        for (reason in reasons) {
            val release = DebugPreviewRelease(DebugPreviewTrigger.PAUSE)
            release.cameraOpened()
            assertTrue(release.beginStop(DebugPreviewTrigger.PAUSE, previewReadyAndOpen = true, nowNanos = 100))
            release.reject(reason)
            assertNull(release.cameraClosed(101))
            assertEquals(DebugPreviewOutcome.Inconclusive(reason), release.outcome)
        }
    }

    @Test
    fun `only positive elapsed values within five seconds are samples`() {
        for (offset in listOf(-1L, 0L, 1L, 5_000_000_000L, 5_000_000_001L)) {
            val release = DebugPreviewRelease(DebugPreviewTrigger.EXIT)
            release.cameraOpened()
            assertTrue(release.beginStop(DebugPreviewTrigger.EXIT, previewReadyAndOpen = true, nowNanos = 100))
            val expected = if (offset in 1..5_000_000_000L) {
                DebugPreviewOutcome.Sample(offset)
            } else {
                DebugPreviewOutcome.Inconclusive(DebugPreviewReason.INVALID_CLOSE_TIME)
            }
            assertEquals(expected, release.cameraClosed(100 + offset))
        }
    }
}
