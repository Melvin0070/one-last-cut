package com.onelastcut.core.geometry

import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.RectUm
import com.onelastcut.core.model.Um
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class LayoutMetricsTest {
    @Test
    fun `all small free masks match exhaustive rectangle enumeration`() {
        for (h in 1..3) {
            for (w in 1..4) {
                for (mask in 0 until (1 shl (w * h))) {
                    val free = BooleanArray(w * h) { mask and (1 shl it) != 0 }
                    checkMask(w, h, free)
                }
            }
        }
        val free = BooleanArray(67 * 4) { it % 67 != 33 }
        free[67 + 66] = false
        checkMask(67, 4, free)
    }

    private fun checkMask(w: Int, h: Int, free: BooleanArray) {
        val words = LongArray((free.size + 63) / 64)
        for (i in free.indices) if (free[i]) words[i / 64] = words[i / 64] or (1L shl (i % 64))
        val bits = CellBits(point(-7, 11), Um(3), w, h, words)
        var best: RemnantResult = RemnantResult.NoFreeCells
        var area = 0
        // Enumeration order breaks ties by lower y, then lower x, then greater width.
        for (y in 0 until h) {
            for (x in 0 until w) {
                for (dx in w - x downTo 1) {
                    for (dy in 1..h - y) {
                        val allFree = (y until y + dy).all { row ->
                            (x until x + dx).all { col -> free[row * w + col] }
                        }
                        if (dx * dy > area && allFree) {
                            area = dx * dy
                            val rectangle = RectUm(Um(-7 + x * 3L), Um(11 + y * 3L), Um(dx * 3L), Um(dy * 3L))
                            best = RemnantResult.Found(rectangle)
                        }
                    }
                }
            }
        }
        assertEquals(best, bits.largestFreeRectangle(), "$w x $h, words=${words.contentToString()}")
    }

    @Test
    fun `grid shape step and metric overflow are distinct from no free cells`() {
        fun mask(
            x: Long,
            step: Long,
            width: Int,
        ): RemnantResult = CellBits(point(x, 0), Um(step), width, 1, longArrayOf(3)).largestFreeRectangle()
        checkMask(0, 0, BooleanArray(0))
        assertEquals(RemnantResult.InvalidGrid, mask(0, 1, -1))
        assertEquals(RemnantResult.InvalidGrid, mask(0, 1, 65))
        assertEquals(RemnantResult.InvalidGrid, mask(0, 0, 2))
        assertEquals(RemnantResult.InvalidGrid, mask(0, -1, 2))
        assertEquals(RemnantResult.OutOfRange, mask(Long.MAX_VALUE - 1, 1, 2))
        assertEquals(RemnantResult.OutOfRange, mask(Long.MIN_VALUE, Long.MAX_VALUE, 2))
        val lastTwo = RectUm(Um(Long.MAX_VALUE - 2), Um(0), Um(2), Um(1))
        assertEquals(RemnantResult.Found(lastTwo), mask(Long.MAX_VALUE - 2, 1, 2))
    }

    @Test
    fun `generated box layouts match independent closed interval reference`() {
        val rng = Random(105)
        repeat(400) {
            fun randomBox() = Box(rng.nextLong(-40, 40), rng.nextLong(-40, 40), rng.nextLong(1, 9), rng.nextLong(1, 9))
            val pieces = List(3) { randomBox() }
            val obstacles = List(2) { randomBox() }
            val expected = (
                pieces.flatMap { p -> obstacles.map { p.squaredGap(it) } } +
                    pieces.indices.flatMap { i -> (0 until i).map { j -> pieces[i].squaredGap(pieces[j]) } }
                ).min()
            val floor = (0L..200L).last { it * it <= expected }
            val actual = minimumLayoutClearance(pieces.map(Box::region), obstacles = obstacles.map(Box::region))
            assertEquals(measured(floor), actual)
        }
    }

    @Test
    fun `oblique projections match analytic distance under generated integer transforms`() {
        val rng = Random(1105)
        repeat(150) {
            val p = rng.nextLong(1, 20)
            val q = rng.nextLong(1, 20)
            val k = rng.nextLong(1, 10)
            val x = rng.nextLong(-100, 100)
            val y = rng.nextLong(-100, 100)
            fun transform(u: Long, v: Long) = point(x + p * u - q * v, y + q * u + p * v)
            val a = region(transform(0, 0), transform(8, 0), transform(8, -3), transform(0, -3))
            val b = region(transform(2, k), transform(4, k + 1), transform(2, k + 2))
            val squared = k * k * (p * p + q * q)
            assertEquals(measured((0L..300L).last { it * it <= squared }), minimumLayoutClearance(listOf(a, b)))
        }
        // The closest vertex (3, 4) projects inside y=x, at distance 1/sqrt(2).
        val slope = region(point(0, 0), point(8, 8), point(8, 0))
        val triangle = region(point(3, 4), point(3, 5), point(2, 5))
        assertEquals(measured(0), minimumLayoutClearance(listOf(slope, triangle)))
    }

    @Test
    fun `cloth hole and obstacle boundaries contribute and invalid placement has zero clearance`() {
        val cloth = box(0, 0, 100, 100).copy(holes = listOf(box(40, 40, 20, 20).outer))
        val piece = box(30, 45, 7, 5)
        assertEquals(measured(3), minimumLayoutClearance(listOf(piece), cloth))
        assertEquals(measured(2), minimumLayoutClearance(listOf(piece), cloth, listOf(box(20, 46, 8, 1))))
        assertEquals(measured(0), minimumLayoutClearance(listOf(box(45, 45, 2, 2)), cloth))
        assertEquals(measured(0), minimumLayoutClearance(listOf(box(0, 3, 5, 5)), cloth))
        assertEquals(measured(5), minimumLayoutClearance(listOf(box(45, 45, 2, 2)), obstacles = listOf(cloth)))
        val a = box(-4, -1, 8, 2)
        for (b in listOf(box(-1, -4, 2, 8), box(4, 1, 1, 1), box(-2, -1, 3, 1), box(-9, -9, 18, 18))) {
            assertEquals(measured(0), minimumLayoutClearance(listOf(a, b)))
        }
    }

    @Test
    fun `empty constraints and floored distances greater than Long max are not measurements`() {
        val nearMin = box(Long.MIN_VALUE, 0, 1, 1)
        val nearMax = box(Long.MAX_VALUE - 1, 0, 1, 1)
        assertEquals(ClearanceResult.NoConstraints, minimumLayoutClearance(listOf(nearMin)))
        assertEquals(ClearanceResult.NoConstraints, minimumLayoutClearance(emptyList(), nearMin, listOf(nearMax)))
        assertEquals(ClearanceResult.OutOfRange, minimumLayoutClearance(listOf(nearMin, nearMax)))
        assertEquals(measured(Long.MAX_VALUE), minimumLayoutClearance(listOf(nearMin, box(0, 0, 1, 1))))
        // sqrt(Long.MAX_VALUE² + 1) still floors to Long.MAX_VALUE.
        assertEquals(measured(Long.MAX_VALUE), minimumLayoutClearance(listOf(nearMin, box(0, 2, 1, 1))))
        assertEquals(ClearanceResult.OutOfRange, minimumLayoutClearance(listOf(nearMin, box(1, 0, 1, 1))))
        val nearbyObstacle = box(Long.MIN_VALUE + 3, 0, 1, 1)
        assertEquals(measured(2), minimumLayoutClearance(listOf(nearMin, nearMax), obstacles = listOf(nearbyObstacle)))
    }

    private data class Box(val x: Long, val y: Long, val w: Long, val h: Long) {
        fun region() = box(x, y, w, h)
        fun squaredGap(other: Box): Long {
            val dx = maxOf(0, x - (other.x + other.w), other.x - (x + w))
            val dy = maxOf(0, y - (other.y + other.h), other.y - (y + h))
            return dx * dx + dy * dy
        }
    }
}

private fun measured(n: Long) = ClearanceResult.Measured(Um(n))
private fun point(x: Long, y: Long) = PointUm(Um(x), Um(y))
private fun region(vararg points: PointUm) = PolygonRegionUm(PolygonUm(points.toList()))
private fun box(x: Long, y: Long, w: Long, h: Long) =
    region(point(x, y), point(x + w, y), point(x + w, y + h), point(x, y + h))
