package com.onelastcut.vision.capture

import com.onelastcut.core.model.Homography
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.TagId
import java.awt.Color
import java.awt.image.BufferedImage
import java.awt.image.ConvolveOp
import java.awt.image.Kernel
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The generated scenes of testdata/scenes as live frames, with desktop tag corners. Synthetic, not field evidence. */
class GuidedGateSourceTest {
    private class Scene(name: String) {
        private val truth = json("$name/truth.json")
        val image: BufferedImage = ImageIO.read(checkNotNull(javaClass.getResource("/$name/scene.png")))
        private val toImage = truth.getValue("table_mm_to_image_px").jsonArray
            .flatMap { row -> row.jsonArray.map { it.jsonPrimitive.double } }
        val centres = truth.getValue("tags").jsonArray.associate { tag ->
            val c = tag.jsonObject.getValue("center_mm").jsonArray
            TagId(tag.jsonObject.getValue("id").jsonPrimitive.int) to
                PointMm(Mm(c[0].jsonPrimitive.double), Mm(c[1].jsonPrimitive.double))
        }
        val corners = json("$name/detections.json").getValue("tags").jsonArray.associate { tag ->
            TagId(tag.jsonObject.getValue("id").jsonPrimitive.int) to
                tag.jsonObject.getValue("corners_px").jsonArray.map { p ->
                    FramePoint(p.jsonArray[0].jsonPrimitive.double, p.jsonArray[1].jsonPrimitive.double)
                }
        }
        val sight = TagSight.Seen(corners, Homography(invert(toImage)), 25.0, null)

        fun at(x: Double, y: Double): FramePoint {
            val h = toImage
            val w = h[6] * x + h[7] * y + h[8]
            return FramePoint((h[0] * x + h[1] * y + h[2]) / w, (h[3] * x + h[4] * y + h[5]) / w)
        }

        /** Paints a table rectangle. */
        fun paint(x0: Double, y0: Double, x1: Double, y1: Double, colour: Color) = apply {
            val points = listOf(at(x0, y0), at(x1, y0), at(x1, y1), at(x0, y1))
            image.createGraphics().apply { color = colour }.fillPolygon(
                points.map { it.x.toInt() }.toIntArray(), points.map { it.y.toInt() }.toIntArray(), 4,
            )
        }

        private fun json(path: String) =
            Json.parseToJsonElement(checkNotNull(javaClass.getResource("/$path")).readText()).jsonObject
    }

    private fun yuv(image: BufferedImage): YuvFrame {
        val w = image.width
        val h = image.height
        val frame = YuvFrame(w, h, ByteArray(w * h), ByteArray(w * h / 4), ByteArray(w * h / 4))
        for (y in 0 until h) {
            for (x in 0 until w) {
                val p = Color(image.getRGB(x, y))
                val luma = 0.299 * p.red + 0.587 * p.green + 0.114 * p.blue
                frame.y[y * w + x] = luma.toInt().toByte()
                if (x % 2 == 0 && y % 2 == 0) {
                    val i = y / 2 * (w / 2) + x / 2
                    frame.u[i] = (128 + 0.564 * (p.blue - luma)).toInt().coerceIn(0, 255).toByte()
                    frame.v[i] = (128 + 0.713 * (p.red - luma)).toInt().coerceIn(0, 255).toByte()
                }
            }
        }
        return frame
    }

    private fun blur(image: BufferedImage, size: Int): BufferedImage {
        val kernel = Kernel(size, size, FloatArray(size * size) { 1f / (size * size) })
        val rgb = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_RGB)
        rgb.createGraphics().drawImage(image, 0, 0, null)
        return ConvolveOp(kernel, ConvolveOp.EDGE_NO_OP, null).filter(rgb, null)
    }

    private val lens = CameraOptics("0", 1280, 960, 1.0, 1.0, null, emptySet())

    private fun source(sight: TagSight, optics: CameraOptics? = lens, scene: Scene) =
        GuidedGateSource(scene.centres, { _, _, _, _ -> sight }, { 0.1 }, { 5.0 }, { 0L }).also { it.optics = optics }

    /** A mat with one plain cloth, inside the margins. */
    private fun table(name: String = "classic-clean-seed12") = Scene(name)
        .paint(62.0, 187.0, 1138.0, 853.0, Color(40, 110, 70))
        .paint(200.0, 245.0, 1000.0, 795.0, Color(180, 90, 120))

    private fun facts(scene: Scene, image: BufferedImage = scene.image) =
        assertNotNull(source(scene.sight, scene = scene).judge(yuv(image), 90))

    @Test
    fun `a clear frame passes every gate`() {
        val facts = facts(table())
        val state = gateState(facts)
        assertTrue(state.ready, "$facts")
        assertTrue(abs(assertNotNull(facts.cloth).marginMm - 60) <= 10, "${facts.cloth}")
        assertEquals(6, facts.markerSidesPx.size)
    }

    @Test
    fun `cloth over the edge, no cloth, and shine are each seen`() {
        val over = facts(table().paint(600.0, 300.0, 1137.0, 500.0, Color(180, 90, 120)))
        assertEquals("capture.coverage_cause", gateState(over).firstRefusal()?.cause?.textKey)
        val bare = Scene("classic-clean-seed12").paint(62.0, 187.0, 1138.0, 853.0, Color(40, 110, 70))
        assertEquals("capture.cloth_not_seen_cause", gateState(facts(bare)).firstRefusal()?.cause?.textKey)
        val shine = facts(table().paint(500.0, 500.0, 530.0, 530.0, Color.WHITE))
        assertEquals("capture.glare_cause", gateState(shine).firstRefusal()?.cause?.textKey)
        assertTrue(assertNotNull(shine.cloth).largestClippedMm2 > 225)
    }

    @Test
    fun `edge width grows with blur and refuses a soft frame`() {
        val scene = table()
        val sharp = assertNotNull(facts(scene).edgeWidthPx)
        val soft = facts(scene, blur(scene.image, 5))
        assertTrue(sharp <= GateLimits.EDGE_WIDTH_PX, "$sharp")
        assertTrue(assertNotNull(soft.edgeWidthPx) > sharp + 1, "$sharp to ${soft.edgeWidthPx}")
        assertEquals("capture.sharpness_cause", gateState(soft).firstRefusal()?.cause?.textKey)
    }

    @Test
    fun `without lens data the angle stays unknown and the screen is told`() {
        val scene = table()
        val blind = source(scene.sight.copy(incidenceDeg = null), optics = null, scene = scene)
        assertNull(blind.problem)
        val state = gateState(assertNotNull(blind.judge(yuv(scene.image), 90)))
        assertEquals(GuidedProblem.NO_LENS_DATA, blind.problem)
        assertTrue(!state.ready)
    }

    @Test
    fun `one frame is judged fast enough for the shutter on a desktop`() {
        // Not a phone timing. It only catches a return to work that grows with every table cell.
        val scene = table()
        val frame = yuv(scene.image)
        val source = source(scene.sight, scene = scene)
        repeat(20) { source.judge(frame, 90) }
        val began = System.nanoTime()
        repeat(20) { source.judge(frame, 90) }
        assertTrue((System.nanoTime() - began) / 20 < source.maxUnobservedNanos / 4)
    }

    @Test
    fun `a phone that judges frames too slowly for the shutter is reported`() {
        val scene = table()
        for ((frameMs, slow) in listOf(150L to false, 250L to true)) {
            var now = 0L
            val locator = TagLocator { _, _, _, _ ->
                now += frameMs * 1_000_000
                scene.sight
            }
            val source = GuidedGateSource(scene.centres, locator, { 0.1 }, { 5.0 }, { now })
            source.optics = lens
            repeat(12) { source.timed { source.judge(yuv(scene.image), 90) } }
            assertEquals(slow, source.tooSlow, "$frameMs ms")
        }
    }

    @Test
    fun `a missing detector gives no facts at all`() {
        val scene = table()
        val broken = source(TagSight.Unavailable, scene = scene)
        assertNull(broken.judge(yuv(scene.image), 90))
        assertEquals(GuidedProblem.NO_DETECTOR, broken.problem)
    }

    @Test
    fun `the cloth region keeps clear of the sheets and needs a real table`() {
        val region = assertNotNull(ClothRegion.of(Scene("classic-clean-seed12").centres))
        assertEquals(ClothRegion(60.0, 1140.0, 185.0, 855.0), region)
        assertNull(ClothRegion.of((0..5).associate { TagId(it) to PointMm(Mm(it % 3 * 120.0), Mm(it / 3 * 300.0)) }))
        assertNull(ClothRegion.of(emptyMap()))
    }

    private companion object {
        fun invert(m: List<Double>) = listOf(
            m[4] * m[8] - m[5] * m[7], m[2] * m[7] - m[1] * m[8], m[1] * m[5] - m[2] * m[4],
            m[5] * m[6] - m[3] * m[8], m[0] * m[8] - m[2] * m[6], m[2] * m[3] - m[0] * m[5],
            m[3] * m[7] - m[4] * m[6], m[1] * m[6] - m[0] * m[7], m[0] * m[4] - m[1] * m[3],
        )
    }
}
