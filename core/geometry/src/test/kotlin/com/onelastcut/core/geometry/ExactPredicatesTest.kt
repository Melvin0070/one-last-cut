package com.onelastcut.core.geometry

import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Um
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExactPredicatesTest {
    @Test
    fun `proper edge crossings overlap without requiring a vertex inside`() {
        val a = box(-4, -1, 4, 1)
        val b = box(-1, -4, 1, 4)
        assertTrue(a.overlapsInterior(b))
        assertFalse(a.coversWithClearance(b))
        assertFalse(a.isSeparatedFrom(b))
    }

    @Test
    fun `common vertices can touch or cross through a reflex vertex`() {
        val notch = region(0, 0, 8, 0, 8, 8, 4, 4, 0, 8)
        val touches = region(4, 4, 5, 7, 3, 7)
        val straddles = region(4, 4, 6, 7, 8, 8, 6, 3)
        assertTrue(notch.isSeparatedFrom(touches))
        assertFalse(notch.isSeparatedFrom(touches, Um(1)))
        assertTrue(notch.overlapsInterior(straddles))
        assertFalse(notch.coversWithClearance(straddles))
        val sharedReflexEdges = region(4, 4, 8, 8, 6, 3, 2, 3, 0, 8)
        assertTrue(notch.overlapsInterior(sharedReflexEdges))
        assertTrue(notch.coversWithClearance(sharedReflexEdges))
        val chord = region(0, 0, 8, 0, 8, 8, 0, 8)
        assertFalse(notch.coversWithClearance(chord))
        assertTrue(chord.coversWithClearance(notch))
    }

    @Test
    fun `shared edge is allowed only for disjoint interiors at zero gap`() {
        val a = box(0, 0, 8, 4)
        val adjacent = region(2, 0, 4, 0, 6, 0, 6, -4, 2, -4)
        val sameSide = box(2, 0, 10, 4)
        val reversed = PolygonRegionUm(PolygonUm(a.outer.vertices.reversed()))
        assertTrue(a.isSeparatedFrom(adjacent))
        assertFalse(a.isSeparatedFrom(adjacent, Um(1)))
        assertTrue(a.overlapsInterior(sameSide))
        assertTrue(a.overlapsInterior(reversed))
        assertTrue(a.coversWithClearance(reversed))
        assertFalse(a.coversWithClearance(reversed, Um(1)))
    }

    @Test
    fun `holes are empty even with shared boundary and nested empty areas`() {
        val hole = box(10, 10, 30, 30)
        val cloth = box(0, 0, 40, 40).copy(holes = listOf(hole.outer))
        val inHole = box(12, 12, 28, 28)
        assertFalse(cloth.coversWithClearance(inHole))
        assertFalse(cloth.overlapsInterior(hole))
        assertTrue(cloth.isSeparatedFrom(inHole, Um(2)))
        assertFalse(cloth.isSeparatedFrom(inHole, Um(3)))
        val swallowsHole = box(5, 5, 35, 35)
        assertFalse(cloth.coversWithClearance(swallowsHole))
        val nested = swallowsHole.copy(holes = listOf(box(8, 8, 32, 32).outer))
        assertTrue(cloth.coversWithClearance(nested, Um(2)))
        assertFalse(cloth.coversWithClearance(nested, Um(3)))
        val insideOwnHole = nested.copy(holes = listOf(inHole.outer))
        assertFalse(cloth.coversWithClearance(insideOwnHole))
    }

    @Test
    fun `clearance equality and just below for projected and endpoint minima`() {
        val a = region(-40, -5, 0, 0, 30, 40, -40, 40)
        val equal = region(11, 23, 10, 29, 9, 35)
        val below = region(12, 23, 10, 29, 9, 35)
        assertTrue(a.coversWithClearance(equal, Um(5)))
        assertFalse(a.coversWithClearance(below, Um(5)))
        val b = box(0, 0, 10, 10)
        assertTrue(b.isSeparatedFrom(box(13, 14, 20, 20), Um(5)))
        assertFalse(b.isSeparatedFrom(box(13, 13, 20, 20), Um(5)))
    }

    @Test
    fun `full Long range survives determinants projections and squared clearances`() {
        val frame = box(Long.MIN_VALUE, Long.MIN_VALUE, Long.MAX_VALUE, Long.MAX_VALUE)
        val inset = box(-1, -1, 0, 0)
        assertTrue(frame.coversWithClearance(inset, Um(Long.MAX_VALUE)))
        val wide = box(Long.MIN_VALUE, -1, Long.MAX_VALUE, 0)
        assertTrue(wide.isSeparatedFrom(box(-5, Long.MAX_VALUE, 5, Long.MAX_VALUE - 1), Um(Long.MAX_VALUE - 1)))
        assertFalse(wide.isSeparatedFrom(box(-5, Long.MAX_VALUE, 5, Long.MAX_VALUE - 1), Um(Long.MAX_VALUE)))
        val tall = box(-1, Long.MIN_VALUE, 0, Long.MAX_VALUE)
        assertTrue(wide.overlapsInterior(tall))
        val left = box(Long.MIN_VALUE, 0, Long.MIN_VALUE + 1, 1)
        val right = box(Long.MAX_VALUE - 1, 0, Long.MAX_VALUE, 1)
        assertTrue(left.isSeparatedFrom(right, Um(Long.MAX_VALUE)))
    }

    @Test
    fun `large parallel edges remain just below clearance even when binary64 rounds up`() {
        val offset = 489_133_282_872_437_279L
        val gap = 345_869_461_223_138_161L
        val length = 1_000_000_000_000_000_000L
        val a = region(-length, -length, length, length, length, length - 1, -length, -length - 1)
        val b = region(0, offset, length, length + offset, length, length + offset + 1, 0, offset + 1)
        // The perpendicular foot lies on a. Pell's equation gives offset² = 2 * gap² - 1.
        assertFalse(a.isSeparatedFrom(b, Um(gap)))
        assertTrue(a.isSeparatedFrom(b, Um(gap - 1)))
    }

    @Test
    fun `ten thousand seeded pairs agree with live pinned Shapely`() {
        val python = System.getenv("OLC_PREDICATE_ORACLE_PYTHON") ?: return
        val seed = 103_009
        val random = Random(seed)
        val cases = List(10_000) { index -> generated(random, index % 10) }
        val directory = Files.createTempDirectory("predicate-oracle").toFile()
        try {
            val script = directory.resolve("oracle.py")
            javaClass.getResourceAsStream("/predicate_oracle.py")!!.use { source ->
                script.outputStream().use { source.copyTo(it) }
            }
            val batch = directory.resolve("pairs.tsv")
            val output = directory.resolve("results.txt")
            batch.printWriter().use { writer ->
                cases.forEach { (a, b, gap) -> writer.println("${a.wkt()}\t${b.wkt()}\t${gap.value}") }
            }
            val process = ProcessBuilder(python, script.path, batch.path)
                .redirectErrorStream(true).redirectOutput(output).start()
            if (!process.waitFor(60, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                error("Shapely oracle timed out")
            }
            assertEquals(0, process.exitValue(), output.readText().takeLast(2_000))
            val expected = output.readLines()
            assertEquals(cases.size, expected.size)
            cases.forEachIndexed { index, (a, b, gap) ->
                val actual = listOf(
                    a.coversWithClearance(b), a.overlapsInterior(b),
                    a.coversWithClearance(b, gap), a.isSeparatedFrom(b, gap),
                ).joinToString(" ") { if (it) "1" else "0" }
                assertEquals(expected[index], actual, "seed=$seed index=$index gap=$gap ${a.wkt()} ${b.wkt()}")
            }
            println("Shapely 2.2.0: ${cases.size} pairs, four predicate checks each, seed=$seed")
        } finally {
            directory.deleteRecursively()
        }
    }

    private fun generated(random: Random, kind: Int): Triple<PolygonRegionUm, PolygonRegionUm, Um> {
        fun shape(): PolygonRegionUm {
            val w = random.nextLong(11, 81)
            val h = random.nextLong(11, 81)
            return when (random.nextInt(4)) {
                0 -> box(0, 0, w, h)
                1 -> region(0, 0, w, 0, random.nextLong(1, w), h)
                2 -> region(0, 0, w, 0, w, h, w / 2, h / 3, 0, h)
                else -> box(0, 0, w, h).copy(holes = listOf(box(2, 2, w - 2, h - 2).outer))
            }
        }
        val size = random.nextLong(20, 51)
        val outer = box(0, 0, size, size)
        val hole = box(4, 4, size - 4, size - 4)
        val frame = outer.copy(holes = listOf(hole.outer))
        val randomShiftX = random.nextLong(-50, 51)
        val randomShiftY = random.nextLong(-50, 51)
        val (a, b) = when (kind) {
            0, 1, 2, 3 -> shape() to shape().map { x, y -> x + randomShiftX to y + randomShiftY }
            4 -> outer to box(2, 2, size - 2, size - 2)
            5 -> frame to box(2, 2, size - 2, size - 2)
            6 -> frame to hole
            7 -> outer to box(size, size / 2, size + 10, size + 10)
            8 -> frame to frame
            else -> frame to box(5, 5, size - 5, size - 5)
        }
        val shear = random.nextLong(-2, 3)
        val ox = random.nextLong(-2_000, 2_000)
        val oy = random.nextLong(-2_000, 2_000)
        val mirror = if (random.nextBoolean()) 1 else -1
        fun place(r: PolygonRegionUm) = r.map(random.nextBoolean()) { x, y -> mirror * x + shear * y + ox to y + oy }
        return Triple(place(a), place(b), Um(random.nextLong(0, 10)))
    }

    private fun PolygonRegionUm.map(reverse: Boolean = false, f: (Long, Long) -> Pair<Long, Long>): PolygonRegionUm {
        fun mapRing(ring: PolygonUm) = PolygonUm(
            (if (reverse) ring.vertices.reversed() else ring.vertices).map {
                val (x, y) = f(it.x.value, it.y.value)
                PointUm(Um(x), Um(y))
            },
        )
        return PolygonRegionUm(mapRing(outer), holes.map(::mapRing))
    }

    private fun PolygonRegionUm.wkt() = (listOf(outer) + holes).joinToString(",", "POLYGON (", ")") { ring ->
        (ring.vertices + ring.vertices.first()).joinToString(",", "(", ")") { "${it.x.value} ${it.y.value}" }
    }

    private fun box(x1: Long, y1: Long, x2: Long, y2: Long) = region(x1, y1, x2, y1, x2, y2, x1, y2)

    private fun region(vararg xy: Long) = PolygonRegionUm(
        PolygonUm(
            xy.toList().chunked(2).map { (x, y) ->
                PointUm(Um(x), Um(y))
            },
        ),
    )
}
