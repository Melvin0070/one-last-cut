package com.onelastcut.core.planning

import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Um
import kotlin.math.hypot
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ChalkFrameTest {
    private class P(val x: Double, val y: Double)

    /** A tailor with a tape on the real cloth, who can only see its edges. Everything is in the squared frame. */
    private class Tailor(real: List<P>, private val random: Random) {
        private val ring = real
        private val corners = mapOf(
            ClothCorner.TOP_LEFT to real.minBy { it.x + it.y },
            ClothCorner.TOP_RIGHT to real.minBy { it.y - it.x },
            ClothCorner.BOTTOM_LEFT to real.minBy { it.x - it.y },
        )

        private fun List<P>.edgeAt(u: Double, across: (P) -> Double, into: (P) -> Double) = indices.mapNotNull { i ->
            val a = this[i]
            val b = this[(i + 1) % size]
            val (from, to) = across(a) to across(b)
            if (from == to || u < minOf(from, to) || u > maxOf(from, to)) return@mapNotNull null
            into(a) + (into(b) - into(a)) * (u - from) / (to - from)
        }.min()

        fun chalk(mark: ChalkMark): P {
            val corner = corners.getValue(mark.corner)
            val along = mark.along * EIGHTH + random.nextDouble(-SLIP, SLIP)
            val inward = mark.inward * EIGHTH
            return if (mark.line == ChalkLine.TOP) {
                val x = if (mark.corner == ClothCorner.TOP_RIGHT) corner.x - along else corner.x + along
                P(x, ring.edgeAt(x, P::x, P::y) + inward)
            } else {
                val y = if (mark.corner == ClothCorner.BOTTOM_LEFT) corner.y - along else corner.y + along
                P(ring.edgeAt(y, P::y, P::x) + inward, y)
            }
        }
    }

    /** Where a point falls that is measured square from the two chalked lines. */
    private fun fromLines(top: List<P>, left: List<P>, along: Double, across: Double): P {
        fun line(a: P, b: P, inside: P, distance: Double): Triple<Double, Double, Double> {
            val length = hypot(b.x - a.x, b.y - a.y)
            var nx = -(b.y - a.y) / length
            var ny = (b.x - a.x) / length
            if (nx * (inside.x - a.x) + ny * (inside.y - a.y) < 0) {
                nx = -nx
                ny = -ny
            }
            return Triple(nx, ny, nx * a.x + ny * a.y + distance)
        }
        val inside = P(100_000.0, 100_000.0)
        val (a, b, c) = line(top[0], top[1], inside, across)
        val (d, e, f) = line(left[0], left[1], inside, along)
        val whole = a * e - b * d
        return P((c * e - b * f) / whole, (a * f - c * d) / whole)
    }

    private fun PolygonUm.inFrameOf(cloth: SquaredCloth) = vertices.map {
        val (x, y) = cloth.frame.squaredTimesD(it)
        P(x.toDouble() / cloth.frame.d, y.toDouble() / cloth.frame.d)
    }

    @Test
    fun `a point measured from chalked lines on the real cloth lands within the stated reach`() {
        val random = Random(29)
        var ready = 0
        var furthest = 0.0
        repeat(300) { index ->
            val width = random.nextLong(500, 2_000) * MM
            val height = random.nextLong(500, 1_300) * MM
            val degrees = random.nextDouble(-180.0, 180.0)
            val real = raggedCloth(width, height, 2 * MM, 6 * MM, random).lying(degrees, 40 * MM, -70 * MM)
            val doubt = 3 * MM
            val read = real.readWithin(doubt, random)
            val cloth = squared(measured(read, doubt, grainAt(degrees + random.nextDouble(-0.3, 0.3))))
            val frame = (chalkFrame(cloth) as? ChalkFraming.Ready ?: return@repeat).frame
            ready++
            val tailor = Tailor(real.inFrameOf(cloth), random)
            val (top, left) = frame.marks.partition { it.line == ChalkLine.TOP }
            val chalked = top.map(tailor::chalk) to left.map(tailor::chalk)
            for (x in listOf(0L, cloth.inner.width.value / 2, cloth.inner.width.value)) {
                for (y in listOf(0L, cloth.inner.height.value / 2, cloth.inner.height.value)) {
                    val lands = fromLines(chalked.first, chalked.second, x.toDouble(), y.toDouble())
                    val off = hypot(lands.x - x, lands.y - y)
                    furthest = maxOf(furthest, off / frame.reach.value)
                    assertTrue(off <= frame.reach.value, "case $index: $off past ${frame.reach}")
                }
            }
        }
        assertTrue(ready >= 250, "Only $ready of 300 cloths could be chalked")
        assertTrue(furthest > 0.3, "The bound is never approached: $furthest")
    }

    @Test
    fun `a straight cloth is chalked from its nearest corners in eighths`() {
        val cloth = squared(measured(boxRing(0, 0, 1_200 * MM, 800 * MM), 3 * MM))
        val frame = assertIs<ChalkFraming.Ready>(chalkFrame(cloth)).frame
        assertEquals(
            listOf(ClothCorner.TOP_LEFT, ClothCorner.TOP_RIGHT, ClothCorner.TOP_LEFT, ClothCorner.BOTTOM_LEFT),
            frame.marks.map { it.corner },
        )
        assertEquals(listOf(ChalkLine.TOP, ChalkLine.TOP, ChalkLine.LEFT, ChalkLine.LEFT), frame.marks.map { it.line })
        // The rectangle starts 3 mm in, and an eighth of an inch is 3.175 mm.
        assertTrue(frame.marks.all { it.inward == 1 && it.along >= 16 })
        assertTrue(frame.reach.value in 3 * MM..6 * MM, "${frame.reach}")
        assertEquals(9, frame.squareCheck)
    }

    @Test
    fun `a nick where the tape would go moves the mark past it`() {
        val plain = squared(measured(boxRing(0, 0, 1_200 * MM, 800 * MM), 3 * MM))
        val usual = assertIs<ChalkFraming.Ready>(chalkFrame(plain)).frame.marks.first()
        val at = usual.at.x.value
        val nicked = ringOf(
            0L to 0L, at - 2 * MM to 0L, at to 30 * MM, at + 2 * MM to 0L, 1_200 * MM to 0L,
            1_200 * MM to 800 * MM, 0L to 800 * MM,
        )
        val moved = chalkFrame(squared(measured(nicked, 3 * MM)))
        val mark = assertIs<ChalkFraming.Ready>(moved).frame.marks.first()
        assertTrue(mark.at.x.value > at + STATION_SLACK_UM || mark.at.x.value < at - STATION_SLACK_UM, "$mark")
    }

    @Test
    fun `an edge too uneven to measure from is refused by name`() {
        val teeth = (0 until 60).flatMap { i -> listOf(i * 20 * MM to 0L, (i * 20 + 10) * MM to 30 * MM) }
        val ring = ringOf(*(teeth + (1_200 * MM to 0L) + (1_200 * MM to 800 * MM) + (0L to 800 * MM)).toTypedArray())
        val refused = assertIs<ChalkFraming.Refused>(chalkFrame(squared(measured(ring, 3 * MM))))
        assertContains(refused.reason, "uneven")
    }

    @Test
    fun `the reach is charged to fits and never to no fit`() {
        val cloth = squared(measured(boxRing(0, 0, 400 * MM, 400 * MM)))
        val pieces = listOf(panel("p", 100 * MM, 100 * MM))
        val problems = squaredProblems(cloth, pieces, Um(5 * MM), Um(MM), Um(MM), chalk = Um(8 * MM))
        assertEquals(setOf(Um(13 * MM)), problems.inner.edgeGuard.toSet())
        assertEquals(setOf(Um(5 * MM)), problems.outer.edgeGuard.toSet())
    }

    private companion object {
        const val EIGHTH = 3_175.0

        /** Half the slack, in micrometres: the rest is left for the corner itself. */
        const val SLIP = 5_000.0
    }
}
