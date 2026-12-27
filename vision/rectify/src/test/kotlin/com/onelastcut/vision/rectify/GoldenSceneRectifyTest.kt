package com.onelastcut.vision.rectify

import com.onelastcut.core.model.IntrinsicsSource
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.TagId
import javax.imageio.ImageIO
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Golden scenes from tools/scenes/golden.py. Corners come from desktop OpenCV with the still detector's
 * settings, because the on-device detector needs the Android OpenCV build. Synthetic, not field evidence.
 */
class GoldenSceneRectifyTest {
    private class Scene(name: String) {
        val truth = json("$name/truth.json")
        val detections = json("$name/detections.json")
        val tableToImage = truth.getValue("table_mm_to_image_px").jsonArray
            .flatMap { row -> row.jsonArray.map { it.jsonPrimitive.double } }
        val image = ImageIO.read(
            GoldenSceneRectifyTest::class.java.getResource("/$name/scene.png") ?: fail("missing $name"),
        )

        fun project(x: Double, y: Double): Pair<Double, Double> {
            val h = tableToImage
            val w = h[6] * x + h[7] * y + h[8]
            return (h[0] * x + h[1] * y + h[2]) / w to (h[3] * x + h[4] * y + h[5]) / w
        }

        // Both lists swap corners 1 and 3, matching StillTagDetector: positive table area, negative image area.
        fun survey() = truth.getValue("tags").jsonArray.map { tag ->
            val o = tag.jsonObject
            val c = o.getValue("center_mm").jsonArray.point()
            val corners = o.getValue("corners_mm").jsonArray.map { it.jsonArray.point() }
            SurveyedTagCorners(TagId(o.getValue("id").jsonPrimitive.int), c, listOf(0, 3, 2, 1).map(corners::get))
        }

        fun detected() = detections.getValue("tags").jsonArray.map { tag ->
            val o = tag.jsonObject
            val px = o.getValue("corners_px").jsonArray.map { p ->
                p.jsonArray.let { StillPixel(it[0].jsonPrimitive.double, it[1].jsonPrimitive.double) }
            }
            DetectedTagCorners(TagId(o.getValue("id").jsonPrimitive.int), listOf(0, 3, 2, 1).map(px::get))
        }

        fun polygon(key: String) = truth.getValue("cloth").jsonObject.getValue(key).jsonArray

        fun rgba(): ByteArray {
            val out = ByteArray(image.width * image.height * 4)
            for (y in 0 until image.height) {
                for (x in 0 until image.width) {
                    val p = image.getRGB(x, y)
                    val i = (y * image.width + x) * 4
                    out[i] = (p shr 16).toByte()
                    out[i + 1] = (p shr 8).toByte()
                    out[i + 2] = p.toByte()
                    out[i + 3] = (p ushr 24).toByte()
                }
            }
            return out
        }

        private fun JsonArray.point() = PointMm(Mm(this[0].jsonPrimitive.double), Mm(this[1].jsonPrimitive.double))
        private companion object {
            fun json(path: String): JsonObject = Json.parseToJsonElement(
                GoldenSceneRectifyTest::class.java.getResource("/$path")?.readText() ?: fail("missing $path"),
            ).jsonObject
        }
    }

    private fun audited(name: String): Pair<Scene, StillCornerAudit.Consistent> {
        val scene = Scene(name)
        val audit = auditStillCorners(scene.detected(), scene.survey())
        return scene to assertIs<StillCornerAudit.Consistent>(audit, "$name: $audit")
    }

    private fun assertRecoversCloth(name: String) {
        val (scene, audit) = audited(name)
        assertEquals((0..5).map(::TagId), audit.perTag.map { it.id })
        val h = audit.imageToTable.rowMajor
        // Every vertex of the cloth, its cut-outs and its border, through the exact scene mapping and back.
        val vertices = listOf("outer_mm").flatMap { key -> scene.polygon(key).map { it.jsonArray } } +
            listOf("holes_mm", "borders_mm").flatMap { key ->
                scene.polygon(key).flatMap { ring -> ring.jsonArray.map { it.jsonArray } }
            }
        for (v in vertices) {
            val x = v[0].jsonPrimitive.double
            val y = v[1].jsonPrimitive.double
            val (u, w0) = scene.project(x, y)
            val w = h[6] * u + h[7] * w0 + h[8]
            val error = hypot((h[0] * u + h[1] * w0 + h[2]) / w - x, (h[3] * u + h[4] * w0 + h[5]) / w - y)
            assertTrue(error < MAX_POINT_ERROR_MM, "$name: ($x, $y) recovered $error mm away")
        }
    }

    @Test
    fun `clean scene audit is consistent and recovers every cloth vertex`() = assertRecoversCloth("clean-seed12")

    @Test
    fun `blurred and glared scene audit is consistent and recovers every cloth vertex`() =
        assertRecoversCloth("default-seed12")

    @Test
    fun `a live frame gives the same table view, its angle and the marker that moved`() {
        val scene = Scene("default-seed12")
        val centres = scene.survey().associate { it.id to it.centre }
        val lens = SensorIntrinsics(1000.0, 1000.0, 639.5, 479.5, IntrinsicsSource.FOCAL_LENGTH)
        val seen = previewTags(scene.detected(), centres, lens)
        assertEquals((0..5).map(::TagId).toSet(), seen.corners.keys)
        assertEquals(null, seen.moved)
        assertTrue(assertNotNull(seen.maxIncidenceDeg) in 10.0..60.0, "${seen.maxIncidenceDeg}")
        val h = assertNotNull(seen.imageToTable).rowMajor
        val (u, v) = scene.project(600.0, 520.0)
        val w = h[6] * u + h[7] * v + h[8]
        assertTrue(hypot((h[0] * u + h[1] * v + h[2]) / w - 600, (h[3] * u + h[4] * v + h[5]) / w - 520) < 2)

        assertEquals(null, previewTags(scene.detected(), centres, null).maxIncidenceDeg)
        val moved = centres + (TagId(1) to centres.getValue(TagId(1)).let { PointMm(it.x, Mm(it.y.value + 15)) })
        assertNotNull(previewTags(scene.detected(), moved, lens).moved)
        val five = previewTags(scene.detected().dropLast(1), centres, lens)
        assertEquals(5, five.corners.size)
        assertEquals(null, five.imageToTable)
        val twice = previewTags(scene.detected() + scene.detected().first(), centres, lens)
        assertEquals((1..5).map(::TagId).toSet(), twice.corners.keys)
    }

    @Test
    fun `metric raster from the audited still puts the cut-outs and border where the scene drew them`() {
        val (scene, audit) = audited("clean-seed12")
        val inverse = invert(audit.imageToTable.rowMajor)
        val raster = assertIs<MetricRasterResult.Success>(
            warpMetricRaster(
                scene.rgba(), scene.image.width, scene.image.height,
                MetricRasterBounds(Mm(60.0), Mm(60.0), Mm(1140.0), Mm(980.0)), inverse,
            ),
        )
        fun colour(x: Double, y: Double): Triple<Int, Int, Int> {
            val p = raster.frame.toRaster(MetricRasterWorldPoint(Mm(x), Mm(y)))
            val i = (p.v.toInt() * raster.frame.width + p.u.toInt()) * 4
            val rgba = raster.rgba
            return Triple(rgba[i].toInt() and 255, rgba[i + 1].toInt() and 255, rgba[i + 2].toInt() and 255)
        }
        val wood = colour(80.0, 520.0)
        for (ring in scene.polygon("holes_mm")) {
            val points = ring.jsonArray.map { it.jsonArray }
            val cx = points.sumOf { it[0].jsonPrimitive.double } / points.size
            val cy = points.sumOf { it[1].jsonPrimitive.double } / points.size
            assertTrue(distance(colour(cx, cy), wood) < 6, "cut-out centre ($cx, $cy) is not tabletop")
        }
        val cloth = colour(400.0, 600.0)
        val border = colour(600.0, 123.0)
        assertTrue(distance(cloth, wood) > 50)
        assertTrue(distance(border, wood) > 50)
        assertTrue(distance(border, cloth) > 50)
    }

    private fun distance(a: Triple<Int, Int, Int>, b: Triple<Int, Int, Int>) =
        hypot(hypot((a.first - b.first).toDouble(), (a.second - b.second).toDouble()), (a.third - b.third).toDouble())

    private fun invert(m: List<Double>): DoubleArray {
        val (a, b, c, d, e) = m
        val f = m[5]
        val g = m[6]
        val i = m[7]
        val j = m[8]
        return doubleArrayOf(
            e * j - f * i, c * i - b * j, b * f - c * e,
            f * g - d * j, a * j - c * g, c * d - a * f,
            d * i - e * g, b * g - a * i, a * e - b * d,
        )
    }

    private companion object {
        // Regression ceiling, not an accuracy claim. When added, the worst vertex in both scenes was about
        // 1.02 mm (desktop detector corners on a synthetic still). It stays well under the 5 mm minimum guard.
        const val MAX_POINT_ERROR_MM = 1.5
    }
}
