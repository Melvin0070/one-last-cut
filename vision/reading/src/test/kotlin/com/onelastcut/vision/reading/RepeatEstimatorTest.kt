package com.onelastcut.vision.reading

import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.RepeatSource
import com.onelastcut.core.model.VecMm
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RepeatEstimatorTest {
    private val estimator = RepeatEstimator()
    private val origin = PointMm(Mm(-37.25), Mm(701.75))

    @Test
    fun `plain cloth proposes plain but requires a choice`() {
        val proposal = estimator.estimate(raster { x, y -> (120 + x * .015 + y * .01).roundToInt() })
        assertEquals(RepeatProposal.Plain, proposal)
        assertEquals(PrintRepeat.None, estimator.resolve(proposal, RepeatChoice.Plain)?.repeat)
        assertNull(estimator.resolve(proposal, RepeatChoice.AcceptMeasured(origin)))
    }

    @Test
    fun `asymmetric half drop is measured in the table frame with a separately picked phase`() {
        // Repeat a hand-built tile. Every 74 source rows, shift the row origin 29 source columns.
        val proposal = assertIs<RepeatProposal.Regular>(estimator.estimate(raster(luma = ::halfDrop)))
        assertTrue(proposal.strong, "$proposal")
        near(14.5, proposal.v1.dx.value)
        near(-37.0, proposal.v1.dy.value)
        val other = assertNotNull(proposal.v2)
        near(48.0, other.dx.value)
        near(0.0, other.dy.value)
        val phase = PointMm(Mm(-1.25), Mm(670.75))
        assertNull(estimator.resolve(proposal, RepeatChoice.AcceptMeasured(PointMm(Mm(5.0), Mm(-900.0)))))
        val edit = estimator.resolve(proposal, RepeatChoice.AcceptMeasured(phase))
        val regular = assertIs<PrintRepeat.Regular>(edit?.repeat)
        assertEquals(VecMm(phase.x, phase.y), regular.phase)
        assertEquals(RepeatSource.MEASURED, regular.source)
        assertEquals(proposal.confidence, regular.confidence)
    }

    @Test
    fun `strong random or aperiodic texture is not a regular or plain proposal`() {
        val noise = estimator.estimate(raster { x, y -> 60 + (mix(x, y) and 127) })
        assertEquals(RepeatProposal.Irregular, noise)
        val irregular = estimator.estimate(raster { x, y -> 80 + (mix(x / 22, y / 31) and 95) })
        assertEquals(RepeatProposal.Irregular, irregular)
        assertEquals(PrintRepeat.Irregular, estimator.resolve(noise, RepeatChoice.Irregular)?.repeat)
    }

    @Test
    fun `area sampling refuses when it erases a high contrast checkerboard`() {
        val result = estimator.estimate(raster { x, y -> if ((x + y) % 2 == 0) 200 else 40 })
        assertEquals(RepeatProposal.NoEstimate(RepeatRefusal.UNDERSAMPLED_TEXTURE), result)
    }

    @Test
    fun `no raster missing luma and divided usable region refuse explicitly`() {
        assertEquals(RepeatProposal.NoEstimate(RepeatRefusal.MISSING_RASTER), estimator.estimate(null))
        assertEquals(
            RepeatProposal.NoEstimate(RepeatRefusal.MISSING_LUMA),
            estimator.estimate(raster { x, y -> if (x == 400 && y == 300) null else 100 }),
        )
        val split = raster(usable = { x, _ -> x != 480 }) { _, _ -> error("must not read luma") }
        assertEquals(RepeatProposal.NoEstimate(RepeatRefusal.NO_USABLE_WINDOW), estimator.estimate(split))
    }

    @Test
    fun `manual typed repeat can exceed measurement range and invalid entries are refused`() {
        val proposal = estimator.estimate(null)
        val phase = PointMm(Mm(20.0), Mm(-30.0))
        val v = VecMm(Mm(431.3), Mm(0.0))
        val edit = estimator.resolve(proposal, RepeatChoice.Enter(v, null, phase))
        val regular = assertIs<PrintRepeat.Regular>(edit?.repeat)
        assertEquals(v, regular.v1)
        assertEquals(VecMm(phase.x, phase.y), regular.phase)
        assertEquals(RepeatSource.TAILOR, regular.source)
        assertEquals(0.0, regular.confidence)
        assertNull(estimator.resolve(proposal, RepeatChoice.Enter(v, v, phase)))
        assertNull(estimator.resolve(proposal, RepeatChoice.Enter(VecMm(Mm(Double.NaN), Mm(0.0)), null, phase)))
    }

    @Test
    fun `odd usable crop retains signed table origin and exact metric stripe scale`() {
        val stripe = raster(usable = { x, y -> x in 17..819 && y in 31..773 }) { x, _ ->
            if ((x - 4) % 113 in 0..39) 185 else 71
        }
        val proposal = assertIs<RepeatProposal.Regular>(estimator.estimate(stripe))
        near(56.5, proposal.v1.dx.value)
        near(0.0, proposal.v1.dy.value)
        assertNull(proposal.v2)
        assertEquals(Mm(371.0), proposal.sampledArea.side)
        assertEquals(Mm(origin.x.value + 8.5), proposal.sampledArea.left)
        assertEquals(Mm(origin.y.value - 15.5), proposal.sampledArea.top)
    }

    @Test
    fun `oversize and invalid raster stop before reading any pixels`() {
        val unreadable = raster { _, _ -> error("luma read") }
        val huge = object : MetricRepeatRaster by unreadable {
            override val widthPx = Int.MAX_VALUE
            override fun isUsable(x: Int, y: Int) = error("mask read")
        }
        assertEquals(RepeatProposal.NoEstimate(RepeatRefusal.RASTER_LIMIT), estimator.estimate(huge))
        val invalid = object : MetricRepeatRaster by huge {
            override val widthPx = 0
        }
        assertEquals(RepeatProposal.NoEstimate(RepeatRefusal.INVALID_RASTER), estimator.estimate(invalid))
        val wrongPitch = object : MetricRepeatRaster by unreadable {
            override val pitch = Mm(0.51)
            override fun isUsable(x: Int, y: Int) = error("mask read")
        }
        assertEquals(RepeatProposal.NoEstimate(RepeatRefusal.UNSUPPORTED_PITCH), estimator.estimate(wrongPitch))
    }

    @Test
    fun `half-mm raster rejects unresolvable outer corners before reading pixels`() {
        val limit = 2_251_799_813_685_248.0 // The spacing between doubles reaches half a millimetre here.
        val unreadable = raster(usable = { _, _ -> error("mask read") }) { _, _ -> error("luma read") }
        for (corner in listOf(
            PointMm(Mm(limit), Mm(0.0)),
            PointMm(Mm(0.0), Mm(-limit)),
            PointMm(Mm(limit - 1.0), Mm(0.0)),
            PointMm(Mm(0.0), Mm(-limit + 1.0)),
        )) {
            val input = object : MetricRepeatRaster by unreadable {
                override val topLeftTable = corner
            }
            assertEquals(RepeatProposal.NoEstimate(RepeatRefusal.INVALID_RASTER), estimator.estimate(input))
        }
    }

    @Test
    fun `half-mm raster admits a fully resolvable footprint near the coordinate limit`() {
        val corner = PointMm(Mm(2_251_799_813_684_767.75), Mm(-2_251_799_813_684_767.75))
        val plain = raster { _, _ -> 120 }
        val input = object : MetricRepeatRaster by plain {
            override val topLeftTable = corner
        }
        assertEquals(RepeatProposal.Plain, estimator.estimate(input))
    }

    private fun near(expected: Double, actual: Double) =
        assertTrue(abs(expected - actual) <= 2, "$actual vs $expected mm")

    private fun halfDrop(x: Int, y: Int): Int {
        val u = Math.floorMod(x - y / 74 * 29, 96)
        val v = y % 74
        return when {
            u in 9..34 && v in 5..24 -> 211
            u in 40..76 && v in 28..51 -> 51
            u in 72..84 && v in 54..67 -> 171
            else -> 120
        } + (mix(x, y) and 7)
    }

    private fun mix(x: Int, y: Int): Int {
        val h = (x * 73856093 xor y * 19349663) * 0x45d9f3b
        return (h xor (h ushr 16)) * 0x45d9f3b
    }

    private fun raster(
        usable: (Int, Int) -> Boolean = { _, _ -> true },
        luma: (Int, Int) -> Int?,
    ): MetricRepeatRaster = object : MetricRepeatRaster {
        override val widthPx = 960
        override val heightPx = 960
        override val pitch = Mm(0.5)
        override val topLeftTable = origin
        override fun isUsable(x: Int, y: Int) = usable(x, y)
        override fun lightness(x: Int, y: Int) = luma(x, y)
    }
}
