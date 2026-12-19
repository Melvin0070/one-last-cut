package com.onelastcut.vision.reading

import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class FlawStickerThresholdTest {
    @Test
    fun `red wraps at zero and repeated motifs remain separate unaccepted proposals`() {
        val pixels = scene()
        // Known RGB patches on opposite sides of zero, at roughly 355 and 5 degrees.
        paint(pixels, 2, 3, 3, 3, 0xff0015)
        paint(pixels, 10, 3, 3, 3, 0xff1500)
        paint(pixels, 18, 3, 3, 3, 0xff0015)
        paint(pixels, 2, 9, 3, 3, 0x4040ff)
        paint(pixels, 10, 9, 3, 3, 0xffdddd)
        paint(pixels, 18, 9, 3, 3, 0x220000)
        val log = mutableListOf<FlawStickerThresholdLog>()

        val result = FlawStickerThreshold(log::add).propose(roi(pixels), red)

        assertEquals("threshold", result.method)
        assertEquals(
            listOf(
                point(101.0, 27.0) to point(102.5, 28.5),
                point(105.0, 27.0) to point(106.5, 28.5),
                point(109.0, 27.0) to point(110.5, 28.5),
            ),
            result.proposals.map { it.min to it.max },
        )
        assertEquals(listOf(1.25, 1.25, 1.25), result.proposals.map { it.openedAreaMm2 })
        assertEquals("threshold", log.single().method)
        assertEquals(3, log.single().proposalCount)
        assertEquals(red, log.single().settings)
        assertTrue(log.single().elapsedMs >= 0)
    }

    @Test
    fun `opening breaks narrow bridges and area gate rejects undersized and oversized regions`() {
        val pixels = scene()
        paint(pixels, 2, 2, 3, 3, RED)
        paint(pixels, 8, 2, 3, 3, RED)
        paint(pixels, 5, 2, 3, 1, RED)
        paint(pixels, 15, 2, 7, 6, RED)
        paint(pixels, 8, 9, 2, 2, RED)
        paint(pixels, 2, 7, 3, 3, RED)
        paint(pixels, 3, 7, 1, 1, 0)
        val narrow = red.copy(minAreaMm2 = 1.25, maxAreaMm2 = 3.0)

        val result = FlawStickerThreshold { }.propose(roi(pixels), narrow)

        assertEquals(listOf(point(101.0, 27.5), point(104.0, 27.5)), result.proposals.map { it.min })
    }

    @Test
    fun `non-wrap hue includes endpoints and ignores pixels outside the cloth mask`() {
        val pixels = scene()
        paint(pixels, 2, 2, 3, 3, 0x00ff00)
        paint(pixels, 8, 2, 3, 3, 0x00ffff)
        paint(pixels, 14, 2, 3, 3, 0x0000ff)
        paint(pixels, 2, 7, 3, 3, 0xffffff)
        paint(pixels, 8, 7, 3, 3, 0x00ff00)
        val mask = BooleanArray(pixels.size) { it / WIDTH < 7 }
        val detector = FlawStickerThreshold { }

        assertEquals(
            listOf(point(101.0, 27.5), point(104.0, 27.5)),
            detector.propose(roi(pixels, mask), red.copy(hueStart = 120.0, hueEnd = 180.0)).proposals.map { it.min },
        )
        assertTrue(
            detector.propose(roi(scene().apply { fill(0xffffff) }), red.copy(minSaturation = 0.0))
                .proposals.isEmpty(),
        )
    }

    @Test
    fun `out of domain settings and malformed raster metadata are caller errors`() {
        for (invalid in listOf<() -> Any>(
            { red.copy(hueStart = Double.NaN) },
            { red.copy(hueEnd = 360.0) },
            { red.copy(minSaturation = 1.1) },
            { red.copy(minValue = -0.1) },
            { red.copy(maxValue = 0.1) },
            { red.copy(minAreaMm2 = 0.0) },
            { red.copy(maxAreaMm2 = Double.POSITIVE_INFINITY) },
            { roi(IntArray(2)) },
            { roi(scene(), BooleanArray(2)) },
            { FlawStickerRoi(Int.MAX_VALUE, 12, IntArray(0), Mm(100.0), Mm(30.0)) },
        )) {
            assertTrue(runCatching(invalid).exceptionOrNull() is IllegalArgumentException)
        }
    }

    @Test
    fun `kit-sized synthetic red disc gives its authored table bounds`() {
        // A 12.5 mm disc at raster (36, 19), on a nonzero table-frame crop.
        val pixels = IntArray(72 * 44) { 0xa6ad94 }
        for (dy in -12..12) {
            for (dx in -12..12) {
                if (dx * dx + dy * dy <= 144) pixels[(19 + dy) * 72 + 36 + dx] = 0xc41720
            }
        }
        val raster = FlawStickerRoi(72, 44, pixels, Mm(-12.0), Mm(100.0))
        val settings = red.copy(minAreaMm2 = 75.0, maxAreaMm2 = 180.0)
        val log = mutableListOf<FlawStickerThresholdLog>()
        val detector = FlawStickerThreshold(log::add)

        val found = detector.propose(raster, settings).proposals.single()
        assertEquals(point(0.0, 84.0), found.min)
        assertEquals(point(12.5, 96.5), found.max)
        assertTrue(detector.propose(raster, settings.copy(hueStart = 120.0, hueEnd = 180.0)).proposals.isEmpty())
        assertEquals(listOf(1, 0), log.map { it.proposalCount })
        assertTrue(log.all { it.method == "threshold" })
    }

    private fun point(x: Double, y: Double) = PointMm(Mm(x), Mm(y))

    @Test
    fun `refuses origins or endpoints that cannot safely represent half-mm pixels`() {
        val pixels = IntArray(9) { RED }
        assertFailsWith<IllegalArgumentException> { FlawStickerRoi(3, 3, pixels, Mm(1e20), Mm(1e20)) }
        val quarterMmLimit = 2_251_799_813_685_248.0
        assertFailsWith<IllegalArgumentException> {
            FlawStickerRoi(3, 3, pixels, Mm(quarterMmLimit - 1.0), Mm(0.0))
        }
        assertFailsWith<IllegalArgumentException> {
            FlawStickerRoi(3, 3, pixels, Mm(0.0), Mm(-quarterMmLimit + 1.0))
        }
        val roi = FlawStickerRoi(3, 3, pixels, Mm(quarterMmLimit - 2.0), Mm(-quarterMmLimit + 2.0))
        val proposal = FlawStickerThreshold { }.propose(roi, red).proposals.single()
        assertEquals(1.5, proposal.max.x.value - proposal.min.x.value)
        assertEquals(1.5, proposal.max.y.value - proposal.min.y.value)
    }

    @Test
    fun `ROI budgets accept exact caps and reject either axis or total pixels above them`() {
        val pixels = IntArray(4096 * 2048)
        assertEquals(4096, FlawStickerRoi(4096, 2048, pixels, Mm(0.0), Mm(0.0)).width)
        assertEquals(4096, FlawStickerRoi(2048, 4096, pixels, Mm(0.0), Mm(0.0)).height)
        for ((width, height, reason) in listOf(
            Triple(4097, 1, "axis"),
            Triple(1, 4097, "axis"),
            Triple(4096, 2049, "pixel"),
        )) {
            val failure = assertFailsWith<IllegalArgumentException> {
                FlawStickerRoi(width, height, pixels, Mm(0.0), Mm(0.0))
            }
            assertTrue(failure.message.orEmpty().contains(reason))
        }
    }

    private fun roi(pixels: IntArray, mask: BooleanArray? = null) =
        FlawStickerRoi(WIDTH, HEIGHT, pixels, Mm(100.0), Mm(30.0), mask)

    private fun scene() = IntArray(WIDTH * HEIGHT) { 0x303030 }

    private fun paint(pixels: IntArray, left: Int, top: Int, width: Int, height: Int, rgb: Int) {
        for (y in top until top + height) {
            for (x in left until left + width) {
                pixels[y * WIDTH + x] = rgb
            }
        }
    }

    private companion object {
        const val WIDTH = 24
        const val HEIGHT = 14
        const val RED = 0xff0000
        val red = FlawStickerHsvSettings(
            hueStart = 350.0,
            hueEnd = 10.0,
            minSaturation = 0.65,
            maxSaturation = 1.0,
            minValue = 0.55,
            maxValue = 1.0,
            minAreaMm2 = 1.25,
            maxAreaMm2 = 5.0,
        )
    }
}
