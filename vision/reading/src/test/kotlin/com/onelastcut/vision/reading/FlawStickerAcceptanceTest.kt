package com.onelastcut.vision.reading

import com.onelastcut.core.model.Mm
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Acceptance for #51: finds the sticker on printed cloth, and the log says "threshold". */
class FlawStickerAcceptanceTest {
    @Test
    fun `finds a red sticker on a blue and green print and logs threshold with settings`() {
        val width = 200
        val height = 160
        // Busy print of blue and green squares on cream, no red hue anywhere.
        val pixels = IntArray(width * height) { i ->
            val x = i % width
            val y = i / width
            when ((x / 10 + y / 10) % 3) {
                0 -> 0x2a4fb0
                1 -> 0x3c9a4a
                else -> 0xeee4c8
            }
        }
        // A 10 mm square sticker (20 px) at raster (120, 60).
        for (y in 60 until 80) for (x in 120 until 140) pixels[y * width + x] = 0xd8202a
        val settings = FlawStickerHsvSettings(345.0, 15.0, 0.6, 1.0, 0.45, 1.0, 50.0, 200.0)
        val log = mutableListOf<FlawStickerThresholdLog>()
        val result = FlawStickerThreshold(log::add).propose(
            FlawStickerRoi(width, height, pixels, Mm(0.0), Mm(80.0)),
            settings,
        )

        val found = result.proposals.single()
        assertEquals(60.0, found.min.x.value)
        assertEquals(70.0, found.max.x.value)
        assertEquals(40.0, found.min.y.value)
        assertEquals(50.0, found.max.y.value)
        // The 3x3 cross opening trims the four corner pixels: 396 px at 0.25 mm2 each.
        assertEquals(99.0, found.openedAreaMm2)
        assertEquals("threshold", result.method)
        val entry = log.single()
        assertEquals("threshold", entry.method)
        assertEquals(settings, entry.settings)
        assertEquals(1, entry.proposalCount)
        assertTrue(entry.elapsedMs >= 0)
    }
}
