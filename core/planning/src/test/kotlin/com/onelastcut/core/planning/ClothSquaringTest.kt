package com.onelastcut.core.planning

import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.coversWithClearance
import com.onelastcut.core.model.Axis
import com.onelastcut.core.model.BorderBand
import com.onelastcut.core.model.CaptureMode
import com.onelastcut.core.model.ClothEdgeId
import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.Polygon
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.RectUm
import com.onelastcut.core.model.Rigid2D
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.UncertainPolygon
import com.onelastcut.core.model.VecMm
import com.onelastcut.core.model.VecUm
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ClothSquaringTest {
    @Test
    fun `an exact rectangle keeps all of itself wherever it lies on the table`() {
        val cloth = squared(measured(boxRing(7 * MM, -3 * MM, 1_207 * MM, 797 * MM)))
        assertEquals(RectUm(Um(0), Um(0), Um(1_200 * MM), Um(800 * MM)), cloth.inner)
        assertEquals(cloth.inner, cloth.outer)
        assertEquals(Um(0), cloth.givenUp.largest)
        assertEquals(um(7 * MM, -3 * MM), cloth.frame.toMeasured(um(0, 0)))

        // A quarter-turned grain is exact too: cloth +x runs up the table and the origin is the corner it starts from.
        val turned = squared(measured(boxRing(0, 0, 1_200 * MM, 800 * MM), grain = VecUm(Um(0), Um(-5))))
        assertEquals(RectUm(Um(0), Um(0), Um(800 * MM), Um(1_200 * MM)), turned.inner)
        assertEquals(um(0, 800 * MM), turned.frame.toMeasured(um(0, 0)))
        assertEquals(um(0, 700 * MM), turned.frame.toMeasured(um(100 * MM, 0)))
    }

    @Test
    fun `every ragged tilted cloth holds its inner rectangle and lies in its outer one`() {
        val random = Random(298)
        repeat(300) { index ->
            val uncertainty = random.nextLong(0, 4 * MM)
            val degrees = random.nextDouble(-180.0, 180.0)
            val real = raggedCloth(
                random.nextLong(500, 2_500) * MM + random.nextLong(MM),
                random.nextLong(500, 1_200) * MM + random.nextLong(MM),
                rag = 5 * MM,
                skew = 15 * MM,
                random = random,
            ).lying(degrees, random.nextLong(-900, 900) * MM, random.nextLong(-900, 900) * MM)
            val reading = real.readWithin(uncertainty, random)
            // The grain is confirmed on an edge, so it is itself a little off.
            val grain = grainAt(degrees + random.nextDouble(-0.3, 0.3))
            val cloth = squared(measured(reading, uncertainty, grain))
            val frame = cloth.frame
            val scaledReal =
                PolygonRegionUm(PolygonUm(real.vertices.map { um(it.x.value * frame.d, it.y.value * frame.d) }))
            val inner = PolygonRegionUm(frame.scaled(cloth.inner.ring()))
            val outer = PolygonRegionUm(frame.scaled(cloth.outer.ring()))
            assertTrue(scaledReal.coversWithClearance(inner), "case $index: inner leaves the real cloth")
            assertTrue(outer.coversWithClearance(scaledReal), "case $index: outer misses real cloth")
            assertTrue(cloth.clearsMeasuredCloth(cloth.inner.ring(), Um(0)), "case $index: exact check disagrees")
            assertTrue(cloth.givenUp.largest.value in 0..MAX_SQUARING_LOSS.value)
            assertEquals(0, cloth.inner.height.value % 4)
        }
    }

    @Test
    fun `the frame is a rigid turn with no rounding`() {
        val cloth = squared(measured(boxRing(0, 0, 900 * MM, 600 * MM).lying(17.3, 4_321, -987), 500, grainAt(17.3)))
        val frame = cloth.frame
        val origin = frame.scaled(um(0, 0))
        val far = frame.scaled(um(300, 400))
        val dx = (far.x.value - origin.x.value).toBigInteger()
        val dy = (far.y.value - origin.y.value).toBigInteger()
        assertEquals((500 * frame.d).toBigInteger().pow(2), dx * dx + dy * dy)
        for (vertex in cloth.measured.outline.ring.vertices) {
            val (x, y) = frame.squaredTimesD(vertex)
            // Scaled by d twice, the round trip must return the vertex exactly.
            val back = frame.scaled(PolygonUm(listOf(um(x / frame.d, y / frame.d)))).vertices.single()
            assertTrue(abs(back.x.value - vertex.x.value * frame.d) <= 2 * frame.d)
            assertTrue(abs(back.y.value - vertex.y.value * frame.d) <= 2 * frame.d)
        }
    }

    @Test
    fun `a cloth out of square loses its slant and little more`() {
        val slanted = ringOf(0L to 0L, 1_500 * MM to 20 * MM, 1_500 * MM to 900 * MM, 0L to 900 * MM)
        val given = squared(measured(slanted, uncertainty = MM)).givenUp
        assertTrue(given.startY.value in 21 * MM..23 * MM, "$given")
        assertTrue(given.endY.value in 2 * MM..2 * MM + 4, "$given")
    }

    @Test
    fun `an L shape and a notch past the threshold are refused`() {
        val limit = MAX_SQUARING_LOSS.value
        val ell = ringOf(
            0L to 0L, 1_200 * MM to 0L, 1_200 * MM to 400 * MM, 600 * MM to 400 * MM, 600 * MM to 900 * MM,
            0L to 900 * MM,
        )
        fun notched(depth: Long) = ringOf(
            0L to 0L, 500 * MM to 0L, 500 * MM to depth, 560 * MM to depth, 560 * MM to 0L,
            1_200 * MM to 0L, 1_200 * MM to 900 * MM, 0L to 900 * MM,
        )
        fun corner(size: Long) = ringOf(
            size to 0L, 1_200 * MM to 0L, 1_200 * MM to 900 * MM, 0L to 900 * MM, 0L to size, size to size,
        )
        for (cloth in listOf(ell, notched(limit + 1), corner(limit + 1))) {
            assertIs<ClothSquaring.Refused>(squareCloth(measured(cloth)))
        }
        assertEquals(Um(limit), squared(measured(notched(limit))).givenUp.startY)
        // A missing corner costs one side or the other, whichever leaves more cloth.
        assertEquals(
            ClothGivenUp(Um(0), Um(limit), Um(0), Um(0)).largest,
            squared(measured(corner(limit))).givenUp.largest,
        )
        val corner = squared(measured(corner(limit))).givenUp
        assertTrue((corner.startX.value == 0L) xor (corner.startY.value == 0L), "$corner")
        // On a 200 mm scrap an eighth is the limit, well before 50 mm.
        val scrap = ringOf(
            0L to 0L, 200 * MM to 0L, 200 * MM to 200 * MM, 110 * MM to 200 * MM, 110 * MM to 170 * MM,
            90 * MM to 170 * MM, 90 * MM to 200 * MM, 0L to 200 * MM,
        )
        assertIs<ClothSquaring.Refused>(squareCloth(measured(scrap)))
    }

    @Test
    fun `an uncertain edge past the threshold and unusable input are refused`() {
        val good = measured(boxRing(0, 0, 1_200 * MM, 900 * MM), uncertainty = 2 * MM)
        assertIs<ClothSquaring.Squared>(squareCloth(good))
        val doubtful = good.outline.copy(uncertainty = good.outline.uncertainty.drop(1) + Um(30 * MM))
        val bowTie = ringOf(0L to 0L, 900 * MM to 900 * MM, 900 * MM to 0L, 0L to 900 * MM)
        for (bad in listOf(
            good.copy(outline = doubtful),
            good.copy(outline = good.outline.copy(uncertainty = emptyList())),
            good.copy(outline = good.outline.copy(uncertainty = List(4) { Um(-1) })),
            good.copy(grain = VecUm(Um(0), Um(0))),
            measured(bowTie),
            measured(ringOf(0L to 0L, 1L to 1L)),
            measured(boxRing(0, 0, Long.MAX_VALUE, 900 * MM)),
            good.copy(flaws = List(65) { boxRing(100 * MM, 100 * MM, 110 * MM, 110 * MM) }),
        )) {
            assertIs<ClothSquaring.Refused>(squareCloth(bad))
        }
    }

    @Test
    fun `a photographed record keeps its frame and pays for rounding`() {
        val lying = boxRing(0, 0, 1_000 * MM, 700 * MM).lying(-12.0, 80 * MM, 300 * MM)
        val record = ClothRecord(
            UncertainPolygon(
                lying.vertices.map { PointMm(Mm(it.x.value / 1_000.0 + 0.0003), Mm(it.y.value / 1_000.0)) },
                List(4) { Mm(1.5) },
            ),
            emptyList(), emptyList(), emptyList(), PrintRepeat.None, Axis.X, false,
            Rigid2D(12.0, VecMm(Mm(0.0), Mm(0.0))), CaptureMode.CLASSIC, 0, false,
        )
        val read = assertIs<ClothMeasurement.Ready>(measuredCloth(record)).cloth
        assertEquals(List(4) { Um(1_501) }, read.outline.uncertainty)
        val cloth = squared(read)
        assertTrue(cloth.inner.width.value in 996 * MM..998 * MM, "${cloth.inner}")
        val corner = cloth.frame.toMeasured(um(0, 0))
        assertTrue(abs(corner.x.value - 80 * MM) < 3 * MM && abs(corner.y.value - 300 * MM) < 3 * MM, "$corner")

        val band = BorderBand(ClothEdgeId("selvedge"), Polygon(record.outline.vertices), Mm(5.0), true)
        for (refused in listOf(
            record.copy(tableToCloth = null), record.copy(partial = true), record.copy(borders = listOf(band)),
            record.copy(repeat = PrintRepeat.Irregular), record.copy(grainAxis = Axis.Y),
            record.copy(tableToCloth = record.tableToCloth?.copy(reflected = true)),
            record.copy(outline = record.outline.copy(uncertainty = List(4) { Mm(Double.NaN) })),
        )) {
            assertIs<ClothMeasurement.Refused>(measuredCloth(refused))
        }
        assertFalse(cloth.clearsMeasuredCloth(cloth.inner.ring(), Um(1_000)))
    }
}
