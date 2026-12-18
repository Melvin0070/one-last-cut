package com.onelastcut.core.geometry

import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VecUm
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CautiousRasterTest {
    @Test
    fun `closed cells count face and corner contact and preserve void interiors`() {
        val grid = RasterGrid(p(-3, -7), Um(10))
        val piece = region(-3, -7, 37, 33, rings = listOf(rect(7, 3, 27, 23)))
        val mask = ready(grid.piece(piece)).material
        assertEquals(p(-13, -17), mask.origin)
        assertEquals(6, mask.width)
        assertEquals(6, mask.height)
        assertTrue(mask[0, 0])
        assertTrue(mask[5, 5])
        assertTrue(mask[2, 2]) // The nominal hole cell touches its boundary.
        val wideHole = region(-3, -7, 57, 53, rings = listOf(rect(6, 2, 48, 44)))
        assertEquals(false, ready(grid.piece(wideHole)).material[3, 3])
        val tiny = ready(grid.piece(region(-5, -9, -4, -8))).material
        assertEquals(p(-13, -17), tiny.origin)
        assertEquals(1, tiny.width)
        assertEquals(1, tiny.height)
    }

    @Test
    fun `guard uses original edge indices and accepts positive equality but not boundary contact`() {
        val grid = RasterGrid(p(0, 0), Um(10))
        val cloth = region(0, 0, 100, 100, rings = listOf(rect(50, 50, 70, 70)))
        val flaw = RasterFlaw(region(32, 31, 34, 33), Um(2))
        val guards = listOf(Um(10), Um(0), Um(0), Um(11))
        val free = ready(grid.cloth(cloth, guards, listOf(List(4) { Um(1) }), listOf(flaw)))
        val piece = ready(grid.piece(region(1, 1, 2, 2), Um(51)))
        fun at(x: Long, y: Long) = free.accepts(piece, v(x, y))
        assertEquals(RasterCheck.Rejected, at(10, 10)) // Left requires 11.
        assertEquals(RasterCheck.Accepted, at(20, 10)) // Bottom admits equality at 10, independent of pair gap.
        assertEquals(RasterCheck.Rejected, at(20, 0))
        assertEquals(RasterCheck.Rejected, at(30, 30)) // Flaw enclosed in cell.
        assertEquals(RasterCheck.Rejected, at(50, 50)) // Hole interior.
        assertEquals(RasterCheck.Rejected, at(90, 20)) // Zero guard still blocks cloth boundary contact.
        val exactFlaw = ready(grid.cloth(cloth, flaws = listOf(RasterFlaw(region(32, 31, 34, 33), Um(2)))))
        assertEquals(RasterCheck.Accepted, exactFlaw.accepts(piece, v(20, 30)))
    }

    @Test
    fun `pair half gap is rational and spans word boundaries without wrapping rows`() {
        val grid = RasterGrid(p(0, 0), Um(10))
        val long = ready(grid.piece(region(1, 1, 638, 2), Um(5)))
        val tiny = ready(grid.piece(region(1, 1, 2, 2), Um(5)))
        assertEquals(RasterCheck.Rejected, long.separatedFrom(v(0, 0), tiny, v(640, 0)))
        assertEquals(RasterCheck.Accepted, long.separatedFrom(v(0, 0), tiny, v(660, 0)))
        val zeroLong = ready(grid.piece(region(1, 1, 639, 2)))
        val zeroTiny = ready(grid.piece(region(1, 1, 2, 2)))
        assertEquals(RasterCheck.Accepted, zeroLong.separatedFrom(v(0, 0), zeroTiny, v(0, 10)))
        assertEquals(RasterCheck.Rejected, zeroLong.separatedFrom(v(0, 0), zeroTiny, v(630, 0)))
        val half = ready(grid.piece(region(3, 3, 7, 7), Um(5)))
        assertEquals(1, half.pairMask.width) // Rounding 2.5 up to 3 would touch both faces.
    }

    @Test
    fun `invalid oversized empty and incompatible requests do not accept`() {
        val grid = RasterGrid(p(0, 0), Um(10))
        val cloth = region(0, 0, 80, 80)
        val free = ready(grid.cloth(cloth))
        val piece = ready(grid.piece(region(1, 1, 2, 2)))
        assertEquals(RasterCheck.Indeterminate, free.accepts(piece, v(1, 0)))
        assertEquals(RasterCheck.Rejected, free.accepts(piece, v(-9_223_372_036_854_775_800L, 0)))
        val shifted = ready(RasterGrid(p(1, 0), Um(10)).piece(region(1, 1, 2, 2)))
        assertEquals(RasterCheck.Indeterminate, free.accepts(shifted, v(0, 0)))
        assertEquals(RasterCheck.Accepted, free.accepts(shifted, v(19, 10)))
        assertEquals(RasterCheck.Indeterminate, free.accepts(piece, v(9_223_372_036_854_775_800L, 0)))
        val equivalent = ready(RasterGrid(p(-20, 20), Um(10)).piece(region(1, 1, 2, 2)))
        assertEquals(RasterCheck.Accepted, free.accepts(equivalent, v(10, 10)))
        assertEquals(RasterCheck.Indeterminate, piece.separatedFrom(v(0, 0), ready(grid.piece(cloth, Um(1))), v(0, 0)))
        assertEquals(RasterBuild.Empty, grid.cloth(region(0, 0, 10, 10)))
        assertEquals(RasterBuild.Empty, grid.piece(PolygonRegionUm(PolygonUm(emptyList()))))
        assertIs<RasterBuild.Indeterminate>(grid.cloth(cloth, listOf(Um(0))))
        assertIs<RasterBuild.Indeterminate>(grid.piece(cloth, Um(-1)))
        assertIs<RasterBuild.Indeterminate>(grid.piece(region(Long.MIN_VALUE, 1, Long.MIN_VALUE + 1, 2)))
        assertIs<RasterBuild.Indeterminate>(grid.piece(region(0, 0, 100_000, 100_000)))
        assertIs<RasterBuild.Indeterminate>(RasterGrid(p(0, 0), Um(0)).cloth(cloth))
        assertIs<RasterBuild.Indeterminate>(grid.piece(PolygonRegionUm(PolygonUm(listOf(p(1, 1), p(2, 2), p(3, 3))))))
        val extreme = RasterGrid(p(Long.MIN_VALUE, 0), Um(10))
        val local = ready(extreme.piece(region(Long.MAX_VALUE - 23, 1, Long.MAX_VALUE - 22, 2)))
        assertEquals(1, local.material.width)
    }

    @Test
    fun `seeded accepted translations pass independent exact piece cloth and pair predicates`() {
        val random = Random(104)
        var tested = 0
        var accepted = 0
        var checkedPairs = 0
        var acceptedPairs = 0
        repeat(32) { sample ->
            val h = random.nextLong(7, 13)
            val ox = random.nextLong(-120, 30)
            val oy = random.nextLong(-120, 30)
            val grid = RasterGrid(p(ox, oy), Um(h))
            val outer = PolygonUm(listOf(p(-1, -1), p(221, -1), p(221, 101), p(171, 101), p(171, 185), p(-1, 185)))
            val cloth = PolygonRegionUm(outer, listOf(rect(61, 61, 87, 87))).moved(ox, oy).wound(sample % 2 == 0)
            val flaw = region(113, 30, 116, 33).moved(ox, oy)
            val guard = Um(random.nextLong(0, 12))
            val gap = Um(random.nextLong(0, 18))
            val flaws = listOf(RasterFlaw(flaw, guard))
            val free = ready(grid.cloth(cloth, List(6) { guard }, listOf(List(4) { guard }), flaws))
            val first = when (sample % 4) {
                0 -> region(1, 1, 2, 32)
                1 -> region(1, 1, 3, 2)
                2 -> region(0, 0, 23, 23, rings = listOf(rect(3, 3, 20, 20)))
                else -> PolygonRegionUm(PolygonUm(listOf(p(1, 0), p(27, 2), p(4, 5), p(3, 27), p(0, 27))))
            }.moved(ox, oy).wound(sample % 3 == 0)
            val second = region(1, 1, 5, 6).moved(ox, oy).wound(sample % 2 != 0)
            val a = ready(grid.piece(first, gap))
            val b = ready(grid.piece(second, gap))
            var sampleAccepted = 0
            var sampleAcceptedPairs = 0
            for (y in -1L..22L) {
                for (x in -1L..27L) {
                    val dx = x * h
                    val dy = y * h
                    val shift = v(dx, dy)
                    val fit = free.accepts(a, shift)
                    ++tested
                    if (fit == RasterCheck.Accepted) {
                        val placed = first.moved(dx, dy)
                        assertTrue(cloth.coversWithClearance(placed, guard), "cloth sample=$sample x=$x y=$y")
                        assertTrue(flaw.isSeparatedFrom(placed, guard), "flaw sample=$sample x=$x y=$y")
                        ++accepted
                        ++sampleAccepted
                        for (offset in listOf(-4L, -2L, -1L, 0L, 1L, 2L, 4L)) {
                            val bx = dx + offset * h
                            val by = dy + (offset % 2) * h
                            val bShift = v(bx, by)
                            ++checkedPairs
                            if (free.accepts(b, bShift) == RasterCheck.Accepted &&
                                a.separatedFrom(shift, b, bShift) == RasterCheck.Accepted
                            ) {
                                val placedB = second.moved(bx, by)
                                assertTrue(cloth.coversWithClearance(placedB, guard))
                                assertTrue(flaw.isSeparatedFrom(placedB, guard))
                                assertTrue(
                                    placed.isSeparatedFrom(placedB, gap),
                                    "pair sample=$sample x=$x y=$y offset=$offset",
                                )
                                ++acceptedPairs
                                ++sampleAcceptedPairs
                            }
                        }
                    }
                }
            }
            assertTrue(sampleAccepted > 20, "vacuous cloth sample $sample: $sampleAccepted")
            assertTrue(sampleAcceptedPairs > 20, "vacuous pair sample $sample: $sampleAcceptedPairs")
        }
        assertEquals(22_272, tested)
        assertTrue(accepted in 1_000 until tested)
        assertTrue(acceptedPairs in 1_000 until checkedPairs)
        println("Seed 104: $accepted / $tested accepted placements, $acceptedPairs / $checkedPairs accepted pairs")
    }

    private fun p(x: Long, y: Long) = PointUm(Um(x), Um(y))
    private fun v(x: Long, y: Long) = VecUm(Um(x), Um(y))
    private fun rect(x: Long, y: Long, r: Long, t: Long) = PolygonUm(listOf(p(x, y), p(r, y), p(r, t), p(x, t)))
    private fun region(x: Long, y: Long, r: Long, t: Long, rings: List<PolygonUm> = emptyList()) =
        PolygonRegionUm(rect(x, y, r, t), rings)
    private fun PolygonRegionUm.moved(x: Long, y: Long) =
        assertIs<TransformResult.Success<PolygonRegionUm>>(TransformUm(translation = v(x, y)).apply(this)).value
    private fun PolygonRegionUm.wound(reverse: Boolean) = if (reverse) {
        PolygonRegionUm(PolygonUm(outer.vertices.reversed()), holes.map { PolygonUm(it.vertices.reversed()) })
    } else {
        this
    }
    private fun <T> ready(result: RasterBuild<T>) = assertIs<RasterBuild.Ready<T>>(result).value
}
