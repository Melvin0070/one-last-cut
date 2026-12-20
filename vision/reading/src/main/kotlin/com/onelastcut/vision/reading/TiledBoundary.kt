package com.onelastcut.vision.reading

import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.Polygon
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Axis-aligned tile in table mm (Y up). [left]/[top] is the outer upper-left corner. */
internal data class BoundaryTile(val left: Double, val top: Double, val width: Double, val height: Double) {
    val right: Double get() = left + width
    val bottom: Double get() = top - height
    fun contains(x: Double, y: Double) = x >= left && x < right && y <= top && y > bottom
}

/** Prompts for one tile decode, in table mm. The box is the coarse outline's extent clipped to the tile. */
internal data class BoundaryTilePrompts(
    val tile: BoundaryTile,
    val box: BoundaryTile,
    val positive: List<PointMm>,
    val negative: List<PointMm>,
)

/**
 * Section 11.1 tile placement: a grid of tiles with [overlap] fraction of overlap, keeping only tiles
 * that the coarse outline's boundary passes through. Defaults follow the spec (about 360 x 640 mm,
 * 20% overlap). Returns null for an unusable outline or tile shape. Placement only: no encoder runs here.
 */
internal fun planBoundaryTiles(
    outline: Polygon,
    tileWidth: Double = 360.0,
    tileHeight: Double = 640.0,
    overlap: Double = 0.2,
    promptInset: Double = 15.0,
): List<BoundaryTilePrompts>? {
    val ring = outline.vertices
    if (ring.size < 3 || edgeRefineWinding(ring) == 0) return null
    if (!(tileWidth > 0 && tileHeight > 0 && overlap in 0.0..0.5 && promptInset > 0)) return null
    val xs = ring.map { it.x.value }
    val ys = ring.map { it.y.value }
    val stepX = tileWidth * (1 - overlap)
    val stepY = tileHeight * (1 - overlap)
    val columns = max(1, ceil((xs.max() - xs.min() - tileWidth) / stepX).toInt() + 1)
    val rows = max(1, ceil((ys.max() - ys.min() - tileHeight) / stepY).toInt() + 1)
    if (columns.toLong() * rows > 4096) return null
    val path = EdgeRefinePath.create(ring, EDGE_MAX_VERTICES) ?: return null
    val direction = edgeRefineWinding(ring)
    val tiles = ArrayList<BoundaryTilePrompts>()
    for (r in 0 until rows) {
        for (c in 0 until columns) {
            val tile = BoundaryTile(xs.min() + c * stepX, ys.max() - r * stepY, tileWidth, tileHeight)
            val inside = path.points.indices.filter { tile.contains(path.points[it].x, path.points[it].y) }
            if (inside.isEmpty()) continue
            tiles.add(prompts(tile, ring, path, inside, direction, promptInset) ?: continue)
        }
    }
    return tiles
}

private fun prompts(
    tile: BoundaryTile,
    ring: List<PointMm>,
    path: EdgeRefinePath,
    inside: List<Int>,
    direction: Int,
    inset: Double,
): BoundaryTilePrompts? {
    val positive = ArrayList<PointMm>()
    val negative = ArrayList<PointMm>()
    // Two evenly spaced boundary samples; each gives one point inside and one outside the coarse edge.
    for (k in listOf(inside.size / 3, (2 * inside.size) / 3).distinct()) {
        val i = inside[k]
        // The path normal points outward for direction = winding (see refineEdges for the outer ring).
        val normal = path.normal(i, direction) ?: continue
        val p = path.points[i]
        val inPoint = p - normal * inset
        val outPoint = p + normal * inset
        if (tile.contains(inPoint.x, inPoint.y) && pointInRing(inPoint, ring)) positive += inPoint.mm()
        if (tile.contains(outPoint.x, outPoint.y) && !pointInRing(outPoint, ring)) negative += outPoint.mm()
    }
    val left = max(tile.left, ring.minOf { it.x.value })
    val right = min(tile.right, ring.maxOf { it.x.value })
    val top = min(tile.top, ring.maxOf { it.y.value })
    val bottom = max(tile.bottom, ring.minOf { it.y.value })
    if (right <= left || top <= bottom) return null
    return BoundaryTilePrompts(tile, BoundaryTile(left, top, right - left, top - bottom), positive, negative)
}

private fun EdgeRefineVec.mm() = PointMm(Mm(x), Mm(y))

private fun pointInRing(p: EdgeRefineVec, ring: List<PointMm>): Boolean {
    var inside = false
    for (i in ring.indices) {
        val a = ring[i]
        val b = ring[(i + 1) % ring.size]
        val ay = a.y.value
        val by = b.y.value
        if ((ay > p.y) != (by > p.y)) {
            val x = a.x.value + (p.y - ay) * (b.x.value - a.x.value) / (by - ay)
            if (p.x < x) inside = !inside
        }
    }
    return inside
}

/** A decoded tile probability on the base raster's 0.5 mm grid, already sigmoid-converted. Row-major. */
internal class TileProbability(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
    val probability: FloatArray,
)

/**
 * Blends tile probabilities into the base raster with cosine (raised sine) weights that fall to zero at
 * each tile's edge, so overlapping tiles hand over smoothly. Pixels no tile covers with positive weight
 * keep the base probability. Lightness is shared. Returns null for malformed tiles. Section 4 then runs
 * unchanged via [refineTiled].
 */
internal fun blendTileProbabilities(base: EdgeRefineRaster, tiles: List<TileProbability>): EdgeRefineRaster? {
    if (!base.validShape()) return null
    val sum = DoubleArray(base.width * base.height)
    val weight = DoubleArray(base.width * base.height)
    for (tile in tiles) {
        if (tile.width < 2 || tile.height < 2 || tile.left < 0 || tile.top < 0 ||
            tile.left.toLong() + tile.width > base.width || tile.top.toLong() + tile.height > base.height ||
            tile.probability.size.toLong() != tile.width.toLong() * tile.height
        ) {
            return null
        }
        for (y in 0 until tile.height) {
            val wy = cosineWeight(y, tile.height)
            for (x in 0 until tile.width) {
                val p = tile.probability[y * tile.width + x]
                if (!(p in 0f..1f)) return null
                val w = cosineWeight(x, tile.width) * wy
                if (w <= 0) continue
                val index = (tile.top + y) * base.width + tile.left + x
                sum[index] += w * p
                weight[index] += w
            }
        }
    }
    val blended = FloatArray(sum.size) { i ->
        if (weight[i] > 1e-9) (sum[i] / weight[i]).toFloat() else base.probabilityAtIndex(i)
    }
    return EdgeRefineRaster(base.width, base.height, base.origin, base.lightness, blended)
}

private fun cosineWeight(i: Int, n: Int): Double {
    val s = sin(PI * (i + 0.5) / n)
    return s * s
}

/** Tiled path of section 11.1: blend, then the unchanged section 4 refinement. */
internal fun refineTiled(
    base: EdgeRefineRaster,
    tiles: List<TileProbability>,
    outer: Polygon,
    holes: List<Polygon> = emptyList(),
): EdgeRefineResult {
    val blended = blendTileProbabilities(base, tiles)
        ?: return EdgeRefineResult.Retained(outer, holes, EdgeRefineReason.INPUT, EdgeRefineAudit(0, 0, 0))
    return refineEdges(blended, outer, holes)
}

/** Pixel rectangle on [base] covering a table-mm tile, clipped to the raster. */
internal fun BoundaryTile.pixels(base: EdgeRefineRaster): IntArray? {
    val x0 = floor((left - base.origin.x.value) * 2).toInt().coerceAtLeast(0)
    val y0 = floor((base.origin.y.value - top) * 2).toInt().coerceAtLeast(0)
    val x1 = ceil((right - base.origin.x.value) * 2).toInt().coerceAtMost(base.width)
    val y1 = ceil((base.origin.y.value - bottom) * 2).toInt().coerceAtMost(base.height)
    return if (x1 - x0 < 2 || y1 - y0 < 2) null else intArrayOf(x0, y0, x1 - x0, y1 - y0)
}
