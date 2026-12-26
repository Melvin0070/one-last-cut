package com.onelastcut.vision.reading

import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.Polygon
import kotlin.math.abs
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class EdgeRefineTest {
    @Test
    fun `subpixel geometry improves against independently specified synthetic rectangle`() {
        val result = assertIs<EdgeRefineResult.Estimated>(scene())
        val reference = 19.25
        val found = result.outer.vertices.minOf { it.x.value }
        assertTrue(abs(found - reference) < 0.25, "left edge: $found")
        assertTrue(abs(found - reference) < abs(20.0 - reference))
        assertTrue(result.audit.accepted > 0)
        assertEquals(result.outer.vertices.size, result.outer.uncertainty.size)
    }

    @Test
    fun `weak edge rejects snap and broad raw transition increases uncertainty`() {
        val sharp = assertIs<EdgeRefineResult.Estimated>(scene())
        val weak = assertIs<EdgeRefineResult.Estimated>(scene(band = 4.0, light = { _, _ -> 50.0 }))
        assertEquals(outline.vertices, weak.outer.vertices)
        assertEquals(0, weak.audit.accepted)
        assertTrue(weak.outer.uncertainty.minOf { it.value } > sharp.outer.uncertainty.maxOf { it.value })
    }

    @Test
    fun `strong opposite polarity is not accepted based on a weaker plausible edge`() {
        val raster = raster(light = { x, _ ->
            val d = x - 20
            if (d >= 1.25) 50.0 else 20.0 + (0.5 - d).coerceIn(0.0, 4.0) * 10
        })
        val probe = assertIs<EdgeRefineProbe.Sample>(
            edgeRefineProbe(EdgeRefineSampler(raster), EdgeRefineVec(20.0, 35.0), EdgeRefineVec(-1.0, 0.0)),
        )
        assertEquals(null, probe.offset)
    }

    @Test
    fun `two similar gradient peaks from a shadow do not choose a side`() {
        val result = assertIs<EdgeRefineResult.Estimated>(
            scene(light = { x, y ->
                val d = distance(x, y, 20.0, 50.0)
                when {
                    d < -1.25 -> 20.0
                    d < 1.25 -> 50.0
                    else -> 80.0
                }
            }),
        )
        assertEquals(0, result.audit.accepted)
        assertEquals(outline.vertices, result.outer.vertices)
    }

    @Test
    fun `window clipped by crop retains certified outline without fabricated uncertainty`() {
        val nearBorder = rectangle(2.0, 40.0)
        val result = assertIs<EdgeRefineResult.Retained>(scene(raw = nearBorder))
        assertEquals(nearBorder, result.outer)
        assertEquals(EdgeRefineReason.RASTER_SUPPORT, result.reason)
    }

    @Test
    fun `missing confidence crossings retain original instead of assuming a narrow band`() {
        val result = assertIs<EdgeRefineResult.Retained>(scene(probability = { _, _ -> 0.5 }))
        assertEquals(outline, result.outer)
        assertEquals(EdgeRefineReason.CONFIDENCE_BAND, result.reason)
    }

    @Test
    fun `exact region gate rejects a hole touching the outer and holes nested in another`() {
        assertTrue(edgeRefineValidRegion(listOf(outline.vertices, rectangle(22.0, 50.0).vertices)).not())
        val valid = listOf(outline.vertices, rectangle(25.0, 45.0).vertices)
        assertTrue(edgeRefineValidRegion(valid))
        assertTrue(edgeRefineValidRegion(valid + listOf(rectangle(30.0, 40.0).vertices)).not())
    }

    @Test
    fun `off-window transition counts a limit but leaves sample in place`() {
        val raster = raster(light = { x, _ -> if (x < 23.75) 25.0 else 75.0 })
        val probe = assertIs<EdgeRefineProbe.Sample>(
            edgeRefineProbe(EdgeRefineSampler(raster), EdgeRefineVec(20.0, 35.0), EdgeRefineVec(-1.0, 0.0)),
        )
        assertTrue(probe.atLimit)
        assertEquals(null, probe.offset)
    }

    @Test
    fun `hole normal points into the void irrespective of supplied winding`() {
        val outer = rectangle(12.0, 60.0)
        val hole = Polygon(rectangle(28.0, 44.0).vertices.reversed())
        val raster = raster(
            light = { x, y -> if (min(distance(x, y, 12.0, 60.0), -distance(x, y, 28.75, 43.25)) >= 0) 80.0 else 20.0 },
            probability = { x, y ->
                val depth = min(distance(x, y, 12.0, 60.0), -distance(x, y, 28.0, 44.0))
                fixtureProbability(depth, 1.6)
            },
        )
        val result = assertIs<EdgeRefineResult.Estimated>(refineEdges(raster, outer, listOf(hole)))
        val found = result.holes.single().vertices.minOf { it.x.value }
        assertTrue(abs(found - 28.75) < 0.25, "hole left edge: $found")
    }

    @Test
    fun `admitted mask refines toward a synthetic reference and faint contrast widens uncertainty`() {
        val size = 144
        val registration = ModelMaskAdmissionRegistration(size, size)
        val input = raster(light = { x, y -> if (distance(x, y, 19.25, 50.75) >= 0) 75.0 else 25.0 })
        val probabilities = FloatArray(size * size) {
            val x = (it % size + 0.5) * 0.5
            val y = 72.0 - (it / size + 0.5) * 0.5
            fixtureProbability(distance(x, y, 20.0, 50.0), 1.5).toFloat()
        }
        val candidate = ModelMaskAdmissionCandidate(registration, 1.0, probabilities)
        val proposal = assertIs<ModelMaskAdmissionResult.Proposal>(
            ModelMaskAdmission.select(registration, ModelMaskAdmissionBox(24, 24, 120, 120), listOf(candidate)),
        )
        val sharp = assertIs<EdgeRefineResult.Estimated>(
            refineAdmittedMaskEdges(proposal, registration, input.origin, input.lightness, outline),
        )
        val faint = assertIs<EdgeRefineResult.Estimated>(
            refineAdmittedMaskEdges(proposal, registration, input.origin, FloatArray(size * size) { 50f }, outline),
        )
        val reference = 19.25
        val sharpMin = sharp.outer.vertices.minOf { it.x.value }
        assertTrue(abs(sharpMin - reference) < abs(20.0 - reference))
        assertEquals(0, faint.audit.accepted)
        assertEquals(outline.vertices, faint.outer.vertices)
        assertTrue(faint.outer.uncertainty.minOf { it.value } > sharp.outer.uncertainty.minOf { it.value })

        val differentGrid = ModelMaskAdmissionRegistration(size, size)
        val unregistered = assertIs<EdgeRefineResult.Retained>(
            refineAdmittedMaskEdges(proposal, differentGrid, input.origin, input.lightness, outline),
        )
        assertEquals(EdgeRefineReason.INPUT, unregistered.reason)
        assertEquals(outline, unregistered.outer)
        assertEquals(0, unregistered.audit.sampled)
    }

    private val outline = rectangle(20.0, 50.0)

    private fun scene(
        raw: Polygon = outline,
        band: Double = 1.5,
        light: (Double, Double) -> Double = { x, y -> if (distance(x, y, 19.25, 50.75) >= 0) 75.0 else 25.0 },
        probability: (Double, Double) -> Double = { x, y -> fixtureProbability(distance(x, y, 20.0, 50.0), band) },
    ): EdgeRefineResult = refineEdges(raster(light, probability), raw)

    private fun raster(
        light: (Double, Double) -> Double,
        probability: (Double, Double) -> Double = { x, y -> fixtureProbability(distance(x, y, 20.0, 50.0), 1.5) },
    ): EdgeRefineRaster {
        val size = 144
        val l = FloatArray(size * size) { light((it % size + 0.5) * 0.5, 72.0 - (it / size + 0.5) * 0.5).toFloat() }
        val p =
            FloatArray(size * size) { probability((it % size + 0.5) * 0.5, 72.0 - (it / size + 0.5) * 0.5).toFloat() }
        return EdgeRefineRaster(size, size, point(0.0, 72.0), l, p)
    }

    private fun fixtureProbability(depth: Double, band: Double) = (0.5 + 0.4 * depth / band).coerceIn(0.0, 1.0)

    private fun rectangle(lo: Double, hi: Double) =
        Polygon(listOf(point(lo, lo), point(hi, lo), point(hi, hi), point(lo, hi)))

    private fun point(x: Double, y: Double) = PointMm(Mm(x), Mm(y))

    private fun distance(x: Double, y: Double, lo: Double, hi: Double) = min(min(x - lo, hi - x), min(y - lo, hi - y))
}
