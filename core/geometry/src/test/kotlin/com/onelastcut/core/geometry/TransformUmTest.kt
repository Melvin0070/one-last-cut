package com.onelastcut.core.geometry

import com.onelastcut.core.model.LineUm
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VecUm
import io.kotest.common.ExperimentalKotest
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.checkAll
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalKotest::class)
class TransformUmTest {
    @Test
    fun `composition matches successive transforms on generated regions`() {
        runBlocking {
            checkAll(PropTestConfig(seed = 101_001L), region, transform, transform) { shape, first, second ->
                val composed = first.then(second).value()
                assertEquals(second.apply(first.apply(shape).value()).value(), composed.apply(shape).value())
            }
        }
    }

    @Test
    fun `inverses undo either order on generated regions`() {
        runBlocking {
            checkAll(PropTestConfig(seed = 101_002L), region, transform) { shape, forward ->
                val backward = forward.inverse().value()
                assertEquals(shape, backward.apply(forward.apply(shape).value()).value())
                assertEquals(shape, forward.apply(backward.apply(shape).value()).value())
                assertEquals(TransformUm(), forward.then(backward).value())
                assertEquals(TransformUm(), backward.then(forward).value())
            }
        }
    }

    @Test
    fun `a positive quarter turn maps positive x to positive y`() {
        assertEquals(point(-7, 3), TransformUm(turn = Turn.DEG_90).apply(point(3, 7)).value())
    }

    @Test
    fun `reflection precedes turn and translation and preserves segment indices`() {
        val transform = TransformUm(turn = Turn.DEG_90, translation = vector(20, -10), reflected = true)
        val outer = ring(0, 0, 12, 0, 10, 10, 0, 8)
        val hole = ring(2, 2, 2, 4, 4, 2)
        val expectedOuter = ring(20, -10, 20, 2, 30, 0, 28, -10)
        val expectedHole = ring(22, -8, 24, -8, 22, -6)

        assertEquals(
            PolygonRegionUm(expectedOuter, listOf(expectedHole)),
            transform.apply(PolygonRegionUm(outer, listOf(hole))).value(),
        )
        assertEquals(
            LineUm(point(20, 2), point(30, 0)),
            transform.apply(LineUm(outer.vertices[1], outer.vertices[2])).value(),
        )
        assertEquals(vector(7, 3), transform.apply(vector(3, 7)).value())
    }

    @Test
    fun `out of range positions and transforms return overflow`() {
        val shift = TransformUm(translation = vector(1, 0))
        val minShift = TransformUm(translation = vector(Long.MIN_VALUE, 0))
        assertEquals(TransformResult.Overflow, shift.apply(point(Long.MAX_VALUE, 0)))
        assertEquals(TransformResult.Overflow, minShift.inverse())
        assertEquals(TransformResult.Overflow, shift.then(TransformUm(translation = vector(Long.MAX_VALUE, 0))))
        assertEquals(
            TransformResult.Overflow,
            shift.apply(PolygonRegionUm(ring(0, 0, Long.MAX_VALUE, 0, 0, 1))),
        )
    }

    @Test
    fun `signed coordinates are checked after translation rather than before`() {
        val mirror = TransformUm(translation = vector(0, -1), reflected = true)
        assertEquals(point(0, Long.MAX_VALUE), mirror.apply(point(0, Long.MIN_VALUE)).value())
        assertEquals(TransformResult.Overflow, mirror.apply(vector(0, Long.MIN_VALUE)))
        assertEquals(mirror, mirror.inverse().value())
        val halfTurn = TransformUm(turn = Turn.DEG_180, translation = vector(Long.MIN_VALUE, Long.MAX_VALUE))
        assertEquals(halfTurn, halfTurn.inverse().value())
    }

    private val region = arbitrary { source ->
        val random = source.random
        val x = random.nextLong(-4_000_000, 4_000_001)
        val y = random.nextLong(-4_000_000, 4_000_001)
        val width = random.nextLong(8, 800_001)
        val height = random.nextLong(8, 800_001)
        val notchX = x + random.nextLong(width / 2, width)
        val notchY = y + random.nextLong(height / 2, height)
        val outer = ring(x, y, x + width, y, x + width, notchY, notchX, notchY, notchX, y + height, x, y + height)
        val holeA = ring(x + 1, y + 1, x + 1, y + height / 2, x + width / 4, y + 1)
        val holeB = ring(x + width / 2, y + 1, x + width / 2, y + 3, x + width - 1, y + 1)
        val holes = when (random.nextInt(3)) {
            0 -> emptyList()
            1 -> listOf(holeA)
            else -> listOf(holeA, holeB)
        }
        PolygonRegionUm(outer, holes)
    }

    private val transform = arbitrary { source ->
        val random = source.random
        TransformUm(
            turn = Turn.entries[random.nextInt(Turn.entries.size)],
            translation = vector(random.nextLong(-5_000_000, 5_000_001), random.nextLong(-5_000_000, 5_000_001)),
            reflected = random.nextBoolean(),
        )
    }
}

private fun point(x: Long, y: Long) = PointUm(Um(x), Um(y))

private fun vector(x: Long, y: Long) = VecUm(Um(x), Um(y))

private fun ring(vararg coordinates: Long) = PolygonUm(coordinates.toList().chunked(2).map { point(it[0], it[1]) })

private fun <T> TransformResult<T>.value(): T = assertIs<TransformResult.Success<T>>(this).value
