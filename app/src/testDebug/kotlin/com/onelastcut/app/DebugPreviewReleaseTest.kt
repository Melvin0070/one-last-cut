package com.onelastcut.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DebugPreviewReleaseTest {
    private val release = DebugPreviewRelease()

    @Test
    fun `initial CLOSED and exit while opening yield no sample`() {
        assertNull(release.cameraClosed(10))
        assertFalse(release.beginExit(20))
        release.cameraOpened()
        assertNull(release.cameraClosed(30))
    }

    @Test
    fun `only the first CLOSED after an observed OPEN and exit yields a sample`() {
        release.cameraOpened()
        assertTrue(release.beginExit(30))
        assertFalse(release.beginExit(35))
        assertEquals(20L, release.cameraClosed(50))
        assertNull(release.cameraClosed(60))
    }

    @Test
    fun `camera already closed before exit yields no sample`() {
        release.cameraOpened()
        assertNull(release.cameraClosed(20))
        assertFalse(release.beginExit(30))
        assertNull(release.cameraClosed(40))
    }

    @Test
    fun `deadline accepts exactly five seconds`() {
        release.cameraOpened()
        assertTrue(release.beginExit(100))
        assertEquals(5_000_000_000L, release.cameraClosed(5_000_000_100L))
    }

    @Test
    fun `closed delivered after deadline yields no sample even before timeout runnable`() {
        release.cameraOpened()
        assertTrue(release.beginExit(100))
        assertNull(release.cameraClosed(5_000_000_101L))
    }

    @Test
    fun `nonpositive elapsed values yield no sample`() {
        for (observed in listOf(99L, 100L)) {
            release.cameraOpened()
            assertTrue(release.beginExit(100))
            assertNull(release.cameraClosed(observed))
        }
    }
}
