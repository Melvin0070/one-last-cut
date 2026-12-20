package com.onelastcut.vision.reading

import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.Polygon
import kotlin.math.abs
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Synthetic rasters only. Nothing here is a field accuracy figure for real photos. */
class TiledBoundaryTest {
    private val outline = Polygon(listOf(point(20.0, 20.0), point(50.0, 20.0), point(50.0, 50.0), point(20.0, 50.0)))

    @Test
    fun `tiles cover the coarse boundary with prompts on the correct side`() {
        val cloth = Polygon(listOf(point(0.0, 0.0), point(1100.0, 0.0), point(1100.0, 1000.0), point(0.0, 1000.0)))
        val tiles = assertNotNull(planBoundaryTiles(cloth))
        // A 1.1 x 1.0 m cloth gives a 4 x 2 grid at 360 x 640 mm with 20% overlap; every tile meets the edge.
        assertEquals(8, tiles.size)
        for (t in tiles) {
            assertTrue(t.positive.isNotEmpty() || t.negative.isNotEmpty())
            t.positive.forEach { assertTrue(it.x.value in 0.0..1100.0 && it.y.value in 0.0..1000.0) }
            t.negative.forEach { assertTrue(it.x.value !in 0.0..1100.0 || it.y.value !in 0.0..1000.0) }
            assertTrue(t.box.left >= t.tile.left && t.box.right <= t.tile.right)
        }
        val edgeIsCovered = (0..1100 step 25).all { x ->
            tiles.any { it.tile.contains(x.toDouble().coerceAtMost(1099.9), 999.9) }
        }
        assertTrue(edgeIsCovered)
    }

    @Test
    fun `interior tiles that the boundary never crosses are skipped`() {
        val cloth = Polygon(listOf(point(0.0, 0.0), point(2000.0, 0.0), point(2000.0, 2000.0), point(0.0, 2000.0)))
        val tiles = assertNotNull(planBoundaryTiles(cloth, tileWidth = 400.0, tileHeight = 400.0))
        assertTrue(
            tiles.none {
                it.tile.left > 400 && it.tile.right < 1600 && it.tile.top < 1600 && it.tile.bottom > 400
            },
        )
    }

    @Test
    fun `cosine blend hands over smoothly and leaves uncovered pixels on the base`() {
        val base = raster(band = 4.0)
        val ones = TileProbability(0, 0, 80, 144, FloatArray(80 * 144) { 1f })
        val zeros = TileProbability(64, 0, 80, 144, FloatArray(80 * 144) { 0f })
        val blended = assertNotNull(blendTileProbabilities(base, listOf(ones, zeros)))
        val row = 70 * 144
        assertEquals(1f, blended.probabilityAtIndex(row + 10), 1e-6f)
        assertEquals(0f, blended.probabilityAtIndex(row + 130), 1e-6f)
        val seam = (60..84).map { blended.probabilityAtIndex(row + it) }
        assertTrue(seam.zipWithNext().all { (a, b) -> b <= a + 1e-6f }, "monotone handover: $seam")
        val partial =
            assertNotNull(blendTileProbabilities(base, listOf(TileProbability(0, 0, 10, 10, FloatArray(100) { 1f }))))
        assertEquals(base.probabilityAtIndex(row + 100), partial.probabilityAtIndex(row + 100))
        assertNull(blendTileProbabilities(base, listOf(TileProbability(140, 0, 10, 10, FloatArray(100)))))
    }

    @Test
    fun `sharper tile decode lowers outline uncertainty against the coarse path on the same raster`() {
        val coarse = assertIs<EdgeRefineResult.Estimated>(refineEdges(raster(band = 4.0), outline))
        val sharpTile = raster(band = 1.5)
        val tile = TileProbability(0, 0, 144, 144, FloatArray(144 * 144, sharpTile.probabilityAtIndex))
        val tiled = assertIs<EdgeRefineResult.Estimated>(refineTiled(raster(band = 4.0), listOf(tile), outline))
        val truth = 19.25
        val coarseError = abs(coarse.outer.vertices.minOf { it.x.value } - truth)
        val tiledError = abs(tiled.outer.vertices.minOf { it.x.value } - truth)
        assertTrue(tiledError <= coarseError + 1e-9, "tiled $tiledError vs coarse $coarseError")
        assertTrue(tiled.audit.accepted >= coarse.audit.accepted)
        assertTrue(
            tiled.outer.uncertainty.maxOf { it.value } < coarse.outer.uncertainty.maxOf { it.value },
            "tiled ${tiled.outer.uncertainty} vs coarse ${coarse.outer.uncertainty}",
        )
    }

    @Test
    fun `malformed tiles fall back to the retained outline`() {
        val bad = TileProbability(0, 0, 10, 10, FloatArray(5))
        val result = assertIs<EdgeRefineResult.Retained>(refineTiled(raster(band = 1.5), listOf(bad), outline))
        assertEquals(EdgeRefineReason.INPUT, result.reason)
    }

    private fun raster(band: Double): EdgeRefineRaster {
        val size = 144
        fun x(i: Int) = (i % size + 0.5) * 0.5
        fun y(i: Int) = 72.0 - (i / size + 0.5) * 0.5
        val l = FloatArray(size * size) { if (distance(x(it), y(it), 19.25, 50.75) >= 0) 75f else 25f }
        val p =
            FloatArray(size * size) {
                (0.5 + 0.4 * distance(x(it), y(it), 20.0, 50.0) / band).coerceIn(0.0, 1.0).toFloat()
            }
        return EdgeRefineRaster(size, size, point(0.0, 72.0), l, p)
    }

    private fun point(x: Double, y: Double) = PointMm(Mm(x), Mm(y))

    private fun distance(x: Double, y: Double, lo: Double, hi: Double) = min(min(x - lo, hi - x), min(y - lo, hi - y))
}
