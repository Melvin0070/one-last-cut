package com.onelastcut.vision.rectify

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NativeDetectorTest {
    @Test
    fun `only a CPU that claims SVE2 without SVE is kept from loading the detector`() {
        assertTrue(crashesOnLoad(setOf("fp", "asimd", "sve2", "sve2p1")), "The emulator on Apple silicon")
        assertFalse(crashesOnLoad(setOf("fp", "asimd", "sve", "sve2")))
        assertFalse(crashesOnLoad(setOf("fp", "asimd")))
        assertFalse(crashesOnLoad(emptySet()))
    }
}
