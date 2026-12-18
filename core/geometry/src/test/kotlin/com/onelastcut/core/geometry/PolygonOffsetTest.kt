package com.onelastcut.core.geometry

import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Um
import java.io.File
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PolygonOffsetTest {
    @Test
    fun `rounding keeps a long diagonal arm when its nearest vertices backtrack`() {
        val actual = diagonalArm.offsetEdges(armWidths).regions().single()
        assertTrue(actual.outer.vertices.any { it.x.value >= 4_999 && it.y.value >= 4_999 })
    }

    @Test
    fun `an inward strip does not remove the untouched arm across a narrow notch`() {
        val actual = narrowNotch.offsetEdges(notchWidths).regions().single()
        assertEquals(notchExpected.vertices.toSet(), actual.outer.vertices.toSet())
    }

    @Test
    fun `micro erosion retains a representable triangle`() {
        val actual = microTriangle.offset(Um(-1)).regions().single()
        assertEquals(ring(1, 1, 3, 1, 1, 3).vertices.toSet(), actual.outer.vertices.toSet())
    }

    @Test
    fun `wide regions retain micrometre features in directional erosion`() {
        fun wide(ring: PolygonUm) = PolygonUm(
            ring.vertices.map { if (it.x == Um(0)) it.copy(x = Um(-100_000_000)) else it },
        )
        val shape = PolygonRegionUm(wide(narrowNotch.outer))
        val expected = wide(notchExpected)
        val actual = shape.offsetEdges(notchWidths).regions().single().outer
        assertEquals(expected.vertices.toSet(), actual.vertices.toSet())
    }

    @Test
    fun `micro erosion works near the frame limits`() {
        for (origin in listOf(-100_000_000L, 99_999_995L)) {
            val shape = PolygonRegionUm(ring(origin, origin, origin + 5, origin, origin, origin + 5))
            val actual = shape.offset(Um(-1)).regions().single()
            val expected = ring(origin + 1, origin + 1, origin + 3, origin + 1, origin + 1, origin + 3)
            assertEquals(expected.vertices.toSet(), actual.outer.vertices.toSet())
        }
    }

    @Test
    fun `growth beyond the frame is rejected instead of returning unusable geometry`() {
        val shape = PolygonRegionUm(ring(99_999_990, 0, 100_000_000, 0, 100_000_000, 10, 99_999_990, 10))
        val range = OffsetResult.Invalid(OffsetResult.Reason.RANGE)
        assertEquals(range, shape.offset(Um(1)))
        assertEquals(range, shape.offsetEdges(listOf(Um(0), Um(1), Um(0), Um(0))))
    }

    @Test
    fun `erosion can split or erase a region`() {
        assertEquals(2, dumbbell.offset(Um(-2_000)).regions().size)
        assertEquals(emptyList(), dumbbell.offset(Um(-12_000)).regions())
    }

    @Test
    fun `unequal allowances bevel corners and leave a zero allowance fold in place`() {
        val rectangle = PolygonRegionUm(ring(0, 0, 10_000, 0, 10_000, 10_000, 0, 10_000))
        val actual = rectangle.offsetEdges(listOf(1_000, 2_000, 3_000, 0).map { Um(it.toLong()) }).regions().single()
        val expected = ring(0, -1_000, 10_000, -1_000, 12_000, 0, 12_000, 10_000, 10_000, 13_000, 0, 13_000)
        assertEquals(expected.vertices.toSet(), actual.outer.vertices.toSet())
    }

    @Test
    fun `malformed input and unsupported offset requests fail explicitly`() {
        val bowTie = PolygonRegionUm(ring(0, 0, 200, 200, 200, 0, 0, 200))
        assertIs<OffsetResult.Invalid>(bowTie.offset(Um(100)))
        assertIs<OffsetResult.Invalid>(dumbbell.offsetEdges(listOf(Um(100))))
        val mixed = dumbbell.outer.vertices.indices.map { Um(if (it == 0) -100 else 100) }
        assertIs<OffsetResult.Invalid>(dumbbell.offsetEdges(mixed))
        assertIs<OffsetResult.Invalid>(dumbbell.offset(Um(Long.MIN_VALUE)))
    }

    @Test
    fun `generated and hand crafted offsets agree with Shapely`() {
        // The opt-in oracle task requires pinned Python dependencies, never an app/runtime dependency.
        val python = System.getenv("OLC_OFFSET_ORACLE_PYTHON") ?: return
        val reference = File.createTempFile("offset-oracle", ".py")
        val batch = File.createTempFile("offset-cases", ".jsonl")
        try {
            javaClass.getResourceAsStream("/offset_oracle.py")!!.use { source ->
                reference.outputStream().use { source.copyTo(it) }
            }
            batch.printWriter().use { input ->
                val seed = 102_008
                val random = Random(seed)
                val shapes = listOf(dumbbell, holed, PolygonRegionUm(ring(0, 0, 100_000, 0, 99_900, 900))) +
                    List(60) { index ->
                        val w = random.nextLong(18_000, 90_001)
                        val h = random.nextLong(18_000, 90_001)
                        val x = random.nextLong(-100_000, 0)
                        val y = random.nextLong(-100_000, 0)
                        val outline = if (index % 2 == 0) {
                            ring(x, y, x + w, y, x + w, y + h / 2, x + w / 2, y + h / 2, x + w / 2, y + h, x, y + h)
                        } else {
                            ring(x, y, x + w, y + 100, x + w - 400, y + h, x - 200, y + h - 100)
                        }
                        PolygonRegionUm(if (index % 3 == 0) PolygonUm(outline.vertices.reversed()) else outline)
                    }
                for ((index, shape) in shapes.withIndex()) {
                    for (distance in listOf(-12_000L, -2_000L, 0, 900, 4_000)) {
                        input.println(case(seed, index, shape, "$distance", shape.offset(Um(distance)).regions()))
                    }
                    val count = shape.outer.vertices.size + shape.holes.sumOf { it.vertices.size }
                    for (sign in listOf(-1, 1)) {
                        val distances = List(count) { if (it == 0) Um(0) else Um(sign * random.nextLong(400, 4_500)) }
                        val json = distances.joinToString(",", "[", "]") { it.value.toString() }
                        val actual = shape.offsetEdges(distances).regions("$index $json ${shape.json()}")
                        input.println(case(seed, index, shape, json, actual))
                    }
                }
                val widths = notchWidths.joinToString(",", "[", "]") { it.value.toString() }
                input.println(case(seed, 63, narrowNotch, widths, narrowNotch.offsetEdges(notchWidths).regions()))
                input.println(case(seed, 64, microTriangle, "-1", microTriangle.offset(Um(-1)).regions()))
                val arm = armWidths.joinToString(",", "[", "]") { it.value.toString() }
                input.println(case(seed, 65, diagonalArm, arm, diagonalArm.offsetEdges(armWidths).regions()))
            }
            val process = ProcessBuilder(python, reference.path).redirectInput(batch).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            assertEquals(0, process.waitFor(), output)
            assertTrue(output.contains("444 comparisons"), output)
            print(output)
        } finally {
            reference.delete()
            batch.delete()
        }
    }

    private fun case(seed: Int, index: Int, shape: PolygonRegionUm, distance: String, actual: List<PolygonRegionUm>) =
        """{"seed":$seed,"index":$index,"input":${shape.json()},"distance":$distance,"actual":${actual.joinToString(",", "[", "]") {
            it.json()
        }}}"""

    private fun PolygonRegionUm.json() = (listOf(outer) + holes).joinToString(",", "[", "]") { ring ->
        ring.vertices.joinToString(",", "[", "]") { "[${it.x.value},${it.y.value}]" }
    }

    private val diagonalArm = PolygonRegionUm(
        ring(0, 0, 5_000, 5_000, 5_000, 5_002, 1_000, 1_002, 1_000, 2_000, 0, 1_000),
    )
    private val armWidths = List(6) { Um(if (it == 2) -1 else 0) }

    private val narrowNotch = PolygonRegionUm(
        ring(0, 0, 5_003, 0, 5_003, 10_000, 5_002, 10_000, 5_002, 100, 5_001, 100, 5_001, 10_000, 0, 10_000),
    )
    private val notchExpected = ring(
        0, 0, 5_003, 0, 5_003, 10_000, 5_002, 10_000, 5_002, 100, 4_001, 100, 4_001, 10_000, 0, 10_000,
    )
    private val notchWidths = List(8) { Um(if (it == 5) -1_000 else 0) }
    private val microTriangle = PolygonRegionUm(ring(0, 0, 5, 0, 0, 5))

    private val dumbbell = PolygonRegionUm(
        ring(
            0, 0, 20_000, 0, 20_000, 9_000, 30_000, 9_000, 30_000, 0, 50_000, 0,
            50_000, 20_000, 30_000, 20_000, 30_000, 11_000, 20_000, 11_000, 20_000, 20_000, 0, 20_000,
        ),
    )

    private val holed = PolygonRegionUm(
        ring(0, 0, 40_000, 0, 40_000, 40_000, 0, 40_000),
        listOf(ring(14_000, 14_000, 24_000, 14_000, 24_000, 24_000, 14_000, 24_000)),
    )
}

private fun ring(vararg xy: Long) = PolygonUm(xy.toList().chunked(2).map { PointUm(Um(it[0]), Um(it[1])) })

private fun OffsetResult.regions(context: String = "") = assertIs<OffsetResult.Offset>(this, "$context: $this").regions
