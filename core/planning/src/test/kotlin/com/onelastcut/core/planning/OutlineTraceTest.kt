package com.onelastcut.core.planning

import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Um
import kotlin.math.hypot
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OutlineTraceTest {
    @Test
    fun `a pixel staircase becomes a few sides and every dropped point stays inside the stated doubt`() {
        val random = Random(3)
        val step = 500L
        // A slanted upper edge as a tracer returns it: one pixel across, sometimes one pixel down.
        val top = generateSequence(0L to 0L) { (x, y) -> x + step to y + step * (random.nextInt(40) / 39) }
            .takeWhile { it.first <= 900 * MM }.toList()
        val stairs = top.zipWithNext { a, b -> listOf(a, b.first to a.second) }.flatten().distinct()
        val traced = ringOf(*(stairs + (900 * MM to 600 * MM) + (0L to 600 * MM)).toTypedArray())
        val simple = assertNotNull(simplifiedRing(traced, Um(2_500), Um(500)))
        assertTrue(simple.ring.vertices.size < 60, "${simple.ring.vertices.size}")
        assertEquals(setOf(Um(3_000)), simple.uncertainty.toSet())
        assertEquals(simple.ring.vertices.size, simple.uncertainty.size)
        assertTrue(simple.ring.vertices.all { it in traced.vertices })
        for (point in traced.vertices) assertTrue(simple.ring.distanceTo(point.x.value, point.y.value) <= 500.0)
    }

    @Test
    fun `a notch deeper than the tolerance is kept`() {
        val notched = ringOf(
            0L to 0L, 300 * MM to 0L, 301 * MM to 4 * MM, 302 * MM to 0L, 600 * MM to 0L, 600 * MM to 400 * MM,
            0L to 400 * MM,
        )
        assertEquals(notched.vertices.toSet(), simplifiedRing(notched, Um(0), Um(500))?.ring?.vertices?.toSet())
    }

    @Test
    fun `nothing is returned when no outline is left`() {
        assertNull(simplifiedRing(ringOf(0L to 0L, 10L to 0L, 10L to 10L, 0L to 10L), Um(0), Um(500)))
        assertNull(simplifiedRing(ringOf(0L to 0L, 10L to 0L), Um(0), Um(500)))
    }

    private fun PolygonUm.distanceTo(x: Long, y: Long): Double = vertices.indices.minOf { i ->
        val a = vertices[i]
        val b = vertices[(i + 1) % vertices.size]
        val dx = (b.x.value - a.x.value).toDouble()
        val dy = (b.y.value - a.y.value).toDouble()
        val t = (((x - a.x.value) * dx + (y - a.y.value) * dy) / (dx * dx + dy * dy)).coerceIn(0.0, 1.0)
        hypot(x - a.x.value - t * dx, y - a.y.value - t * dy)
    }
}
