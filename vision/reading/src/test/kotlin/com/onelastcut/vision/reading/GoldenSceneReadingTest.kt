package com.onelastcut.vision.reading

import javax.imageio.ImageIO
import kotlin.math.hypot
import kotlin.math.max
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Classic reading on golden scenes from tools/scenes/golden.py. The crop is rectified with the scene's exact
 * mapping so this isolates reading from rectification, which GoldenSceneRectifyTest covers. Synthetic only.
 */
class GoldenSceneReadingTest {
    private fun json(path: String): JsonObject = Json.parseToJsonElement(
        javaClass.getResource("/$path")?.readText() ?: fail("missing $path"),
    ).jsonObject

    private fun JsonArray.ring() = map { p ->
        p.jsonArray.let { it[0].jsonPrimitive.double to it[1].jsonPrimitive.double }
    }

    private fun segmentDistance(p: Pair<Double, Double>, a: Pair<Double, Double>, b: Pair<Double, Double>): Double {
        val dx = b.first - a.first
        val dy = b.second - a.second
        val t = (((p.first - a.first) * dx + (p.second - a.second) * dy) / (dx * dx + dy * dy)).coerceIn(0.0, 1.0)
        return hypot(p.first - a.first - t * dx, p.second - a.second - t * dy)
    }

    private fun distance(p: Pair<Double, Double>, ring: List<Pair<Double, Double>>) =
        ring.indices.minOf { segmentDistance(p, ring[it], ring[(it + 1) % ring.size]) }

    /** Symmetric worst distance between a traced ring (table mm) and the truth ring. */
    private fun hausdorff(traced: List<Pair<Double, Double>>, truth: List<Pair<Double, Double>>) =
        max(traced.maxOf { distance(it, truth) }, truth.maxOf { distance(it, traced) })

    private fun assertReads(name: String) {
        val truth = json("$name/truth.json")
        val h = truth.getValue("table_mm_to_image_px").jsonArray.flatMap { r ->
            r.jsonArray.map { it.jsonPrimitive.double }
        }
        val image = ImageIO.read(javaClass.getResource("/$name/scene.png") ?: fail("missing $name"))
        val result = ClassicMatSegmenter.segment(SCENE_WIDTH, SCENE_HEIGHT, sceneCrop(image, h), matPresent = true)
        val outline = assertIs<ClassicMatResult.Outline>(result, "$name: $result")
        fun table(ring: List<ClassicMatPoint>) = ring.map { SCENE_XMIN + it.x.value to SCENE_YMAX - it.y.value }
        val cloth = truth.getValue("cloth").jsonObject
        val outerError = hausdorff(table(outline.outer), cloth.getValue("outer_mm").jsonArray.ring())
        assertTrue(outerError <= MAX_EDGE_ERROR_MM, "$name: outer outline off by $outerError mm")
        val holes = cloth.getValue("holes_mm").jsonArray.map { it.jsonArray.ring() }
        assertEquals(holes.size, outline.holes.size, "$name: cut-out count")
        for (truthHole in holes) {
            val error = outline.holes.minOf { hausdorff(table(it), truthHole) }
            assertTrue(error <= MAX_HOLE_ERROR_MM, "$name: cut-out off by $error mm")
        }
        // The border band is the same cloth to classic mode; it must not appear as a hole or shrink the outline.
        val border = cloth.getValue("borders_mm").jsonArray.single().jsonArray.ring()
        val bandY = border.minOf { it.second } + 5.0
        val inside = outline.outer.let(::table)
        assertTrue(inside.any { it.second < bandY }, "$name: border band cut off the outline")
    }

    @Test
    fun `classic reading recovers outline and cut-outs on the clean scene`() = assertReads("classic-clean-seed12")

    @Test
    fun `classic reading recovers outline and cut-outs under blur and glare`() = assertReads("classic-default-seed12")

    private companion object {
        // Regression ceiling, not an accuracy claim. Pixel-edge tracing at 0.5 mm, the generator's documented
        // fill bias of up to one 1 mm texel and the 2 mm closing radius at sharp corners. When added, the worst
        // symmetric distance was about 2.24 mm (a cut-out corner, blurred scene). Raw classic output has no
        // uncertainty; edge refinement and the guard band are tested elsewhere.
        const val MAX_EDGE_ERROR_MM = 3.0

        // Known gap, recorded rather than hidden: closing at 2 mm radius rounds acute cut-out corners inward,
        // so the raw outline claims cloth inside the hole. When added, the worst was about 3.81 mm on the
        // triangular cut-out in both scenes. Tighten this when classic closing stops shrinking holes.
        const val MAX_HOLE_ERROR_MM = 4.0
    }
}
