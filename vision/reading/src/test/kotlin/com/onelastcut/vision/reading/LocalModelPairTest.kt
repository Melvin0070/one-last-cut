package com.onelastcut.vision.reading

import com.onelastcut.core.model.Backend
import com.onelastcut.core.model.InferenceStage
import com.onelastcut.ml.ModelInstall
import com.onelastcut.ml.laptopModelFolder
import java.awt.Color
import java.awt.geom.Path2D
import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.Executors
import javax.imageio.ImageIO
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.measureTimedValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The real pair on a laptop CPU, on scenes drawn by tools/scenes. Gradle leaves this class out unless it is told where
 * the pair is (tools/models/README.md). What it prints is synthetic: it says nothing about cloth, a camera or a phone.
 */
class LocalModelPairTest {
    private fun property(name: String) = checkNotNull(System.getProperty(name)) { name }

    private data class Spot(val x: Double, val y: Double)

    private class Scene(val name: String, val rgb: IntArray, val outer: List<Spot>, val holes: List<List<Spot>>)

    /** Truth rings in crop pixels. */
    private fun scene(folder: File): Scene {
        val truth = Json.parseToJsonElement(File(folder, "truth.json").readText()).jsonObject
        val h = truth.getValue("table_mm_to_image_px").jsonArray
            .flatMap { row -> row.jsonArray.map { it.jsonPrimitive.double } }
        fun ring(points: JsonArray) = points.map { p ->
            val (x, y) = p.jsonArray.map { it.jsonPrimitive.double }
            Spot((x - SCENE_XMIN) / SCENE_MM_PER_PX, (SCENE_YMAX - y) / SCENE_MM_PER_PX)
        }
        val cloth = truth.getValue("cloth").jsonObject
        return Scene(
            folder.name, sceneCrop(ImageIO.read(File(folder, "scene.png")), h),
            ring(cloth.getValue("outer_mm").jsonArray), cloth.getValue("holes_mm").jsonArray.map { ring(it.jsonArray) },
        )
    }

    private fun mask(outer: List<Spot>, holes: List<List<Spot>>): BooleanArray {
        val image = BufferedImage(SCENE_WIDTH, SCENE_HEIGHT, BufferedImage.TYPE_BYTE_GRAY)
        val canvas = image.createGraphics()
        for ((ring, color) in listOf(outer to Color.WHITE) + holes.map { it to Color.BLACK }) {
            canvas.color = color
            canvas.fill(
                Path2D.Double().apply {
                    moveTo(ring[0].x, ring[0].y)
                    for (p in ring.drop(1)) lineTo(p.x, p.y)
                    closePath()
                },
            )
        }
        return BooleanArray(SCENE_WIDTH * SCENE_HEIGHT) {
            image.raster.getSample(it % SCENE_WIDTH, it / SCENE_WIDTH, 0) > 0
        }
    }

    private fun spots(ring: List<ClassicMatPoint>) =
        ring.map { Spot(it.x.value / SCENE_MM_PER_PX, it.y.value / SCENE_MM_PER_PX) }

    private fun mask(shape: ClassicMatResult.Outline) = mask(spots(shape.outer), shape.holes.map(::spots))

    private fun iou(a: BooleanArray, b: BooleanArray) =
        a.indices.count { a[it] && b[it] }.toDouble() / a.indices.count { a[it] || b[it] }

    private fun distance(p: Spot, ring: List<Spot>) = ring.indices.minOf { i ->
        val a = ring[i]
        val b = ring[(i + 1) % ring.size]
        val dx = b.x - a.x
        val dy = b.y - a.y
        val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / (dx * dx + dy * dy)).coerceIn(0.0, 1.0)
        hypot(p.x - a.x - t * dx, p.y - a.y - t * dy)
    }

    /** Worst distance either way between the traced edge and the drawn one, in mm. */
    private fun worst(shape: ClassicMatResult.Outline, scene: Scene): Double {
        val traced = spots(shape.outer)
        val there = traced.maxOf { distance(it, scene.outer) }
        return maxOf(there, scene.outer.maxOf { distance(it, traced) }) * SCENE_MM_PER_PX
    }

    @Test
    fun `the pair in the folder reads drawn cloth`() = runBlocking {
        val thread = Executors.newSingleThreadExecutor()
        val pair = laptopModelFolder(
            File(property("olc.modelFolder")), property("olc.modelPython"),
            property("olc.modelServer"), thread.asCoroutineDispatcher(), CoroutineScope(SupervisorJob()),
        )
        val ready = assertIs<ModelInstall.Ready>(pair, "$pair")
        val report = ready.runtime.selfTest()
        assertTrue(report.chosen.values.all { it == Backend.CPU }, "$report")
        println("SYNTHETIC scenes on a laptop CPU. Self-test reference is of real cloth: ${ready.clothReference}")
        val root = File(property("olc.modelScenes"))
        val scenes = root.listFiles().orEmpty().filter { File(it, "truth.json").isFile && "classic" in it.name }
        assertTrue(scenes.isNotEmpty(), "No classic scene in $root")
        for (scene in scenes.sorted().map(::scene)) check(scene, ready)
        ready.close()
        thread.shutdown()
    }

    private suspend fun check(scene: Scene, ready: ModelInstall.Ready) {
        val calls = mutableListOf<MobileSamCall>()
        val segmenter = ModelClothSegmenter(ready.runtime, ready.abi) { calls += it }
        val (result, took) = measureTimedValue {
            segmenter.segment(SCENE_WIDTH, SCENE_HEIGHT, scene.rgb, matPresent = true)
        }
        val classic = ClassicMatSegmenter.segment(SCENE_WIDTH, SCENE_HEIGHT, scene.rgb, matPresent = true)
        val truth = mask(scene.outer, scene.holes)
        fun figures(
            shape: ClassicMatResult.Outline,
        ) = "IoU %.4f, edge off by up to %.2f mm, cut-outs %d of %d, asked %d"
            .format(
                iou(mask(shape), truth), worst(shape, scene), shape.holes.size, scene.holes.size, shape.skipped.size,
            )
        println("${scene.name} classic: ${(classic as? ClassicMatResult.Outline)?.let(::figures) ?: classic}")
        val outline = result as? ModelClothResult.Outline
        println("${scene.name} AI: ${outline?.let { figures(it.shape) } ?: result}")
        if (result is ModelClothResult.Refusal) {
            // The mat's colour may overrule the model. Any other refusal means the binding is broken.
            assertEquals(ModelClothFault.OUTLINE_CONTRADICTED, result.fault, result.detail)
            return
        }
        assertIs<ModelClothResult.Outline>(result)
        val solid = iou(mask(spots(result.shape.outer), emptyList()), mask(scene.outer, emptyList()))
        println(
            "${scene.name} AI: outline alone IoU %.4f, stated ±%s mm, score %.3f, stability %.3f, encode %.0f ms, all %d ms"
                .format(
                    solid, result.uncertainty.value, result.predictedIou, result.stability,
                    calls.single { it.stage == InferenceStage.ENCODE }.facts.runMs, took.inWholeMilliseconds,
                ),
        )
        assertTrue(iou(mask(result.shape), truth) >= 0.95)
        assertTrue(worst(result.shape, scene) <= result.uncertainty.value)
        assertEquals(scene.holes.size, result.shape.holes.size)
    }
}
