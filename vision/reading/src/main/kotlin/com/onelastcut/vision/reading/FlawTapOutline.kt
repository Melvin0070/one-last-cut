package com.onelastcut.vision.reading

import com.onelastcut.core.geometry.OffsetResult
import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.offset
import com.onelastcut.core.model.FlawSource
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Polygon
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Um
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToLong

internal enum class FlawTapRefusal {
    INPUT,
    TAP_OUTSIDE_CROP,
    TAP_NOT_ON_MASK,
    TOUCHES_CROP_BORDER,
    TOO_LARGE,
    NOT_SIMPLE,
    GROW_FAILED,
}

/**
 * A proposed flaw outline. Source is always [FlawSource.MODEL]; the tailor must accept or edit it before
 * it becomes a [com.onelastcut.core.model.Flaw]. [grownBy] is the outward margin already applied to
 * [outline]; [refined] says whether section 4 refinement produced it or the raw 0.5 contour was kept.
 */
internal data class FlawTapProposal(
    val outline: Polygon,
    val raw: Polygon,
    val grownBy: Mm,
    val refined: Boolean,
    val areaMm2: Double,
) {
    val source: FlawSource get() = FlawSource.MODEL
}

internal sealed interface FlawTapResult {
    data class Proposed(val proposal: FlawTapProposal) : FlawTapResult
    data class Refused(val reason: FlawTapRefusal) : FlawTapResult
}

/** Spec 11.2: masks of 0.04 m2 or more are not flaws. */
internal const val FLAW_TAP_MAX_AREA_MM2 = 40_000.0

/** Margin applied when refinement is unavailable: two pixels of the 0.5 mm raster. */
private const val RAW_GROW_MM = 1.0

/**
 * Section 11.2 admission after the decoder ran on a crop around [tap] with the tap as a positive point.
 * [crop] holds the decoded probability and lightness on the 0.5 mm grid. Takes the 4-connected
 * component at 0.5 that contains the tap, fills its holes, refuses a mask that touches the crop border
 * or reaches 0.04 m2, traces it, edge-refines it, and grows it outward by its largest uncertainty.
 * No encoder or decoder runs here, and nothing is accepted on the tailor's behalf.
 */
internal fun outlineFlawFromTap(crop: EdgeRefineRaster, tap: PointMm): FlawTapResult {
    fun refuse(reason: FlawTapRefusal) = FlawTapResult.Refused(reason)
    if (!crop.validShape()) return refuse(FlawTapRefusal.INPUT)
    val w = crop.width
    val h = crop.height
    val tx = floor((tap.x.value - crop.origin.x.value) * 2).toInt()
    val ty = floor((crop.origin.y.value - tap.y.value) * 2).toInt()
    if (!tap.x.value.isFinite() || !tap.y.value.isFinite() || tx !in 0 until w || ty !in 0 until h) {
        return refuse(FlawTapRefusal.TAP_OUTSIDE_CROP)
    }
    val on = BooleanArray(w * h) { crop.probabilityAtIndex(it) >= 0.5f }
    if (!on[ty * w + tx]) return refuse(FlawTapRefusal.TAP_NOT_ON_MASK)

    val component = flood(w, h, ty * w + tx) { on[it] }
    for (i in 0 until w * h) {
        if (!component[i]) continue
        val x = i % w
        val y = i / w
        if (x == 0 || y == 0 || x == w - 1 || y == h - 1) return refuse(FlawTapRefusal.TOUCHES_CROP_BORDER)
    }
    // Fill holes: everything the outside cannot reach without crossing the component belongs to it.
    val outside = flood(w, h, 0) { !component[it] }
    val filled = BooleanArray(w * h) { !outside[it] }
    val area = filled.count { it } * 0.25
    if (area >= FLAW_TAP_MAX_AREA_MM2) return refuse(FlawTapRefusal.TOO_LARGE)

    val ring = trace(filled, w, h)?.map { (cx, cy) ->
        PointMm(Mm(crop.origin.x.value + cx * 0.5), Mm(crop.origin.y.value - cy * 0.5))
    } ?: return refuse(FlawTapRefusal.NOT_SIMPLE)
    val raw = Polygon(ring.map(::edgeRefineGridPoint))
    if (!edgeRefineValidRegion(listOf(raw.vertices))) return refuse(FlawTapRefusal.NOT_SIMPLE)

    val (base, margin, refined) = when (val result = refineEdges(crop, raw)) {
        is EdgeRefineResult.Estimated ->
            Triple(Polygon(result.outer.vertices), result.outer.uncertainty.maxOf { it.value }, true)
        is EdgeRefineResult.Retained -> Triple(raw, RAW_GROW_MM, false)
    }
    val grown = grow(base, margin) ?: return refuse(FlawTapRefusal.GROW_FAILED)
    return FlawTapResult.Proposed(FlawTapProposal(grown, raw, Mm(margin), refined, area))
}

private inline fun flood(w: Int, h: Int, seed: Int, crossable: (Int) -> Boolean): BooleanArray {
    val seen = BooleanArray(w * h)
    if (!crossable(seed)) return seen
    val stack = IntArray(w * h)
    var top = 0
    stack[top++] = seed
    seen[seed] = true
    while (top > 0) {
        val i = stack[--top]
        val x = i % w
        val y = i / w
        if (x > 0 && !seen[i - 1] && crossable(i - 1)) {
            seen[i - 1] = true
            stack[top++] = i - 1
        }
        if (x < w - 1 && !seen[i + 1] && crossable(i + 1)) {
            seen[i + 1] = true
            stack[top++] = i + 1
        }
        if (y > 0 && !seen[i - w] && crossable(i - w)) {
            seen[i - w] = true
            stack[top++] = i - w
        }
        if (y < h - 1 && !seen[i + w] && crossable(i + w)) {
            seen[i + w] = true
            stack[top++] = i + w
        }
    }
    return seen
}

/** Pixel-edge boundary of a hole-free mask as one ring of corner coordinates, or null at a pinch. */
private fun trace(mask: BooleanArray, w: Int, h: Int): List<Pair<Int, Int>>? {
    fun at(x: Int, y: Int) = x in 0 until w && y in 0 until h && mask[y * w + x]
    val stride = w + 1L
    fun key(x: Int, y: Int) = y * stride + x
    val next = HashMap<Long, Long>()
    fun edge(ax: Int, ay: Int, bx: Int, by: Int): Boolean = next.put(key(ax, ay), key(bx, by)) == null
    for (y in 0 until h) {
        for (x in 0 until w) {
            if (!mask[y * w + x]) continue
            // One consistent cycle per pixel; shared sides cancel because only exposed sides are added.
            if (!at(x, y - 1) && !edge(x + 1, y, x, y)) return null
            if (!at(x - 1, y) && !edge(x, y, x, y + 1)) return null
            if (!at(x, y + 1) && !edge(x, y + 1, x + 1, y + 1)) return null
            if (!at(x + 1, y) && !edge(x + 1, y + 1, x + 1, y)) return null
        }
    }
    if (next.isEmpty()) return null
    val start = next.keys.first()
    val corners = ArrayList<Pair<Int, Int>>()
    var k = start
    do {
        corners += (k % stride).toInt() to (k / stride).toInt()
        k = next[k] ?: return null
        if (corners.size > next.size) return null
    } while (k != start)
    if (corners.size != next.size) return null
    // Keep only true corners.
    return corners.filterIndexed { i, p ->
        val a = corners[(i - 1 + corners.size) % corners.size]
        val b = corners[(i + 1) % corners.size]
        (p.first - a.first) * (b.second - p.second) != (p.second - a.second) * (b.first - p.first)
    }
}

private fun grow(polygon: Polygon, margin: Double): Polygon? {
    fun um(v: Double) = Um((v * 1000).roundToLong())
    var ring = polygon.vertices.map { PointUm(um(it.x.value), um(it.y.value)) }
    if (edgeRefineWinding(polygon.vertices) < 0) ring = ring.reversed()
    val result = PolygonRegionUm(PolygonUm(ring)).offset(Um(ceil(margin * 1000).toLong()))
    val region = (result as? OffsetResult.Offset)?.regions?.singleOrNull() ?: return null
    return Polygon(region.outer.vertices.map { PointMm(Mm(it.x.value / 1000.0), Mm(it.y.value / 1000.0)) })
}
