package com.onelastcut.vision.reading

import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.RepeatSource
import com.onelastcut.core.model.VecMm
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Acceptance for #50: within 2 mm on a regular print, and asks on plain cloth. Synthetic rasters only. */
class RepeatAcceptanceTest {
    private val estimator = RepeatEstimator()
    private val origin = PointMm(Mm(120.0), Mm(480.0))

    @Test
    fun `straight block print repeat is measured within 2 mm on both axes`() {
        // 30 mm across (60 px) by 42 mm down (84 px), motif blocks plus low sensor noise.
        val proposal = assertIs<RepeatProposal.Regular>(
            estimator.estimate(
                rgbaRaster { x, y ->
                    val u = x % 60
                    val v = y % 84
                    val motif = if (u in 8..27 && v in 10..39) {
                        190
                    } else if (u in 35..50 && v in 50..70) {
                        60
                    } else {
                        125
                    }
                    motif + (mix(x, y) and 7)
                },
            ),
        )
        assertTrue(proposal.strong, "$proposal")
        val lengths = listOfNotNull(proposal.v1, proposal.v2).map { hypot(it.dx.value, it.dy.value) }.sorted()
        assertEquals(2, lengths.size, "$proposal")
        assertTrue(abs(lengths[0] - 30.0) <= 2.0, "across ${lengths[0]} mm")
        assertTrue(abs(lengths[1] - 42.0) <= 2.0, "down ${lengths[1]} mm")
        assertTrue(proposal.confidence in 0.2..1.0)
    }

    @Test
    fun `smooth stripe repeat with a non-integer pixel pitch stays within 2 mm`() {
        // 37.25 mm stripes (74.5 px): the true lag falls between pixels.
        val proposal = assertIs<RepeatProposal.Regular>(
            estimator.estimate(raster { x, _ -> (128 + 70 * cos(2 * Math.PI * x / 74.5)).roundToInt() }),
        )
        val length = hypot(proposal.v1.dx.value, proposal.v1.dy.value)
        assertTrue(abs(length - 37.25) <= 2.0, "$length mm")
    }

    @Test
    fun `plain cloth with sensor noise asks and never writes a repeat on its own`() {
        val proposal = estimator.estimate(raster { x, y -> 140 + (mix(x, y) and 1) })
        assertEquals(RepeatProposal.Plain, proposal)
        // The proposal is not an edit. Only the tailor's choice produces one, and a measured accept is refused.
        assertNull(estimator.resolve(proposal, RepeatChoice.AcceptMeasured(origin)))
        assertEquals(PrintRepeat.None, estimator.resolve(proposal, RepeatChoice.Plain)?.repeat)
        assertEquals(PrintRepeat.Irregular, estimator.resolve(proposal, RepeatChoice.Irregular)?.repeat)
    }

    @Test
    fun `tailor can override plain with a typed repeat, recorded as tailor with no confidence`() {
        val proposal = estimator.estimate(raster { _, _ -> 140 })
        val v1 = VecMm(Mm(64.0), Mm(0.0))
        val edit = estimator.resolve(proposal, RepeatChoice.Enter(v1, null, origin))
        val regular = assertIs<PrintRepeat.Regular>(assertNotNull(edit).repeat)
        assertEquals(RepeatSource.TAILOR, regular.source)
        assertEquals(0.0, regular.confidence)
        assertEquals(v1, regular.v1)
    }

    private fun mix(x: Int, y: Int): Int {
        val h = (x * 73856093 xor y * 19349663) * 0x45d9f3b
        return (h xor (h ushr 16)) * 0x45d9f3b
    }

    private fun rgbaRaster(gray: (Int, Int) -> Int): MetricRepeatRaster {
        val side = 960
        val rgba = ByteArray(side * side * 4)
        for (y in 0 until side) {
            for (x in 0 until side) {
                val offset = 4 * (y * side + x)
                val value = gray(x, y).toByte()
                rgba[offset] = value
                rgba[offset + 1] = value
                rgba[offset + 2] = value
                rgba[offset + 3] = -1
            }
        }
        return RgbaRepeatRaster(side, side, Mm(0.5), origin, rgba, BooleanArray(side * side) { true })
    }

    private fun raster(luma: (Int, Int) -> Int?): MetricRepeatRaster = object : MetricRepeatRaster {
        override val widthPx = 960
        override val heightPx = 960
        override val pitch = Mm(0.5)
        override val topLeftTable = origin
        override fun isUsable(x: Int, y: Int) = true
        override fun lightness(x: Int, y: Int) = luma(x, y)
    }
}
