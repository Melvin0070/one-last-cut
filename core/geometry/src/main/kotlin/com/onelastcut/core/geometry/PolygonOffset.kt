package com.onelastcut.core.geometry

import com.github.micycle1.clipper2.Clipper
import com.github.micycle1.clipper2.core.ClipType
import com.github.micycle1.clipper2.core.FillRule
import com.github.micycle1.clipper2.core.Path64
import com.github.micycle1.clipper2.core.Paths64
import com.github.micycle1.clipper2.core.Point64
import com.github.micycle1.clipper2.engine.Clipper64
import com.github.micycle1.clipper2.engine.PointInPolygonResult
import com.github.micycle1.clipper2.engine.PolyPath64
import com.github.micycle1.clipper2.engine.PolyTree64
import com.github.micycle1.clipper2.offset.ClipperOffset
import com.github.micycle1.clipper2.offset.EndType
import com.github.micycle1.clipper2.offset.JoinType
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Um
import java.math.BigInteger
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToLong

sealed interface OffsetResult {
    /** Empty and split regions are valid results. Output indices do not correspond to input edges. */
    data class Offset(val regions: List<PolygonRegionUm>) : OffsetResult

    data class Invalid(val reason: Reason) : OffsetResult

    enum class Reason { MALFORMED_REGION, EDGE_COUNT, MIXED_DIRECTIONS, RANGE, CLIPPING_FAILED, QUANTIZATION }
}

/**
 * Round-join offset. Positive grows material and negative erodes it, including around holes.
 * Arcs use a 2 µm chord tolerance before whole-µm quantisation. Offsets are geometric approximations,
 * not a certificate of guard clearance: verify against the original geometry for a cut verdict.
 * Coordinates and distances must each lie within ±100 m of the frame origin.
 */
fun PolygonRegionUm.offset(distance: Um): OffsetResult {
    if (!inRange(distance.value)) return invalid(OffsetResult.Reason.RANGE)
    if (!coordinatesInRange()) return invalid(OffsetResult.Reason.RANGE)
    val paths = validatedPaths() ?: return invalidRegion()
    if (distance.value == 0L) return OffsetResult.Offset(listOf(this))
    val tree = PolyTree64()
    val offset = ClipperOffset(2.0, minOf(2.0, abs(distance.value) / 2.0))
    offset.addPaths(paths, JoinType.Round, EndType.Polygon)
    offset.execute(distance.value.toDouble(), tree)
    return if (distance.value > 0 && tree.count == 0) invalid(OffsetResult.Reason.CLIPPING_FAILED) else tree.result()
}

/**
 * Signed strip widths in original vertex order, outer first and then each hole. All nonzero widths
 * must have the same sign. Growth unions strips and convex bevels with the material; erosion removes
 * strips and corresponding bevels at reentrant corners. An inward strip overlaps its source edge and ends by 2 µm to avoid uncut slivers.
 * Overlay runs on a sub-micrometre grid, then its output is rounded to whole µm.
 * Unlike [offset], this uses bevels even when neighbouring widths are equal.
 */
fun PolygonRegionUm.offsetEdges(distances: List<Um>): OffsetResult {
    val rings = listOf(outer) + holes
    if (distances.size != rings.sumOf { it.vertices.size }) return invalid(OffsetResult.Reason.EDGE_COUNT)
    if (distances.any { !inRange(it.value) }) return invalid(OffsetResult.Reason.RANGE)
    val inward = distances.any { it.value < 0 }
    if (inward && distances.any { it.value > 0 }) return invalid(OffsetResult.Reason.MIXED_DIRECTIONS)
    if (!coordinatesInRange()) return invalid(OffsetResult.Reason.RANGE)
    val paths = validatedPaths() ?: return invalidRegion()
    if (distances.all { it.value == 0L }) return OffsetResult.Offset(listOf(this))

    var start = 0
    val strips = Paths64()
    for ((index, ring) in rings.withIndex()) {
        val vertices = ring.vertices.map { Point64(it.x.value, it.y.value) }
        val materialOnLeft = (areaSign(vertices) > 0) == (index == 0)
        val left = if (inward) materialOnLeft else !materialOnLeft
        addStrips(strips, vertices, distances.subList(start, start + vertices.size), left, inward)
        start += vertices.size
    }
    val clipper = Clipper64()
    clipper.setPreserveCollinear(false)
    clipper.addSubject(Paths64(paths.map { path -> Path64(path.map { it.scaled() }) }))
    val type = if (inward) {
        clipper.addClip(strips)
        ClipType.Difference
    } else {
        clipper.addSubject(strips)
        ClipType.Union
    }
    val tree = PolyTree64()
    if (!clipper.execute(type, FillRule.NonZero, tree)) return invalid(OffsetResult.Reason.CLIPPING_FAILED)
    return tree.result(EDGE_SCALE)
}

private fun addStrips(result: Paths64, ring: List<Point64>, widths: List<Um>, left: Boolean, inward: Boolean) {
    val shifted = ring.indices.map { index ->
        val a = ring[index]
        val b = ring[(index + 1) % ring.size]
        val dx = (b.x - a.x).toDouble()
        val dy = (b.y - a.y).toDouble()
        val normal = (if (left) 1 else -1) / hypot(dx, dy)
        val width = abs(widths[index].value) * EDGE_SCALE
        val shiftX = (-dy * normal * width).roundToLong()
        val shiftY = (dx * normal * width).roundToLong()
        val start = Point64(a.x * EDGE_SCALE + shiftX, a.y * EDGE_SCALE + shiftY)
        val end = Point64(b.x * EDGE_SCALE + shiftX, b.y * EDGE_SCALE + shiftY)
        if (width != 0L) {
            // Overlap the seam by a quantisation cell so rounding intersections cannot leave a long sliver.
            val backX = if (!inward) 0 else (dy * normal * 2 * EDGE_SCALE).roundToLong()
            val backY = if (!inward) 0 else (-dx * normal * 2 * EDGE_SCALE).roundToLong()
            val alongX = if (!inward) 0 else (2 * EDGE_SCALE * dx / hypot(dx, dy)).roundToLong()
            val alongY = if (!inward) 0 else (2 * EDGE_SCALE * dy / hypot(dx, dy)).roundToLong()
            val baseA = Point64(a.x * EDGE_SCALE + backX - alongX, a.y * EDGE_SCALE + backY - alongY)
            val baseB = Point64(b.x * EDGE_SCALE + backX + alongX, b.y * EDGE_SCALE + backY + alongY)
            result.addPositive(
                baseA, baseB,
                Point64(end.x + alongX, end.y + alongY), Point64(start.x - alongX, start.y - alongY),
            )
        }
        start to end
    }
    for (index in ring.indices) {
        val previous = (index + ring.size - 1) % ring.size
        val corner = ring[index]
        val cross = cross(ring[previous], corner, ring[(index + 1) % ring.size])
        if ((left && cross < 0) || (!left && cross > 0)) {
            result.addPositive(corner.scaled(), shifted[previous].second, shifted[index].first)
        }
    }
}

private fun Paths64.addPositive(vararg points: Point64) {
    val vertices = points.distinct()
    when (areaSign(vertices)) {
        1 -> add(Path64(vertices))
        -1 -> add(Path64(vertices.reversed()))
    }
}

private fun PolygonRegionUm.coordinatesInRange(): Boolean = (listOf(outer) + holes).all { ring ->
    ring.vertices.all { inRange(it.x.value) && inRange(it.y.value) }
}

private fun PolygonRegionUm.validatedPaths(): Paths64? {
    val rings = (listOf(outer) + holes).map { ring ->
        Path64(ring.vertices.map { Point64(it.x.value, it.y.value) })
    }
    for ((index, ring) in rings.withIndex()) {
        if (!isSimple(ring)) return null
        if (index > 0 &&
            Clipper.pointInPolygon(ring.first(), rings.first()) != PointInPolygonResult.IsInside
        ) {
            return null
        }
        for (prior in 0 until index) {
            val other = rings[prior]
            if (edgesTouch(ring, other)) return null
            if (prior > 0 && (
                    Clipper.pointInPolygon(ring.first(), other) != PointInPolygonResult.IsOutside ||
                        Clipper.pointInPolygon(other.first(), ring) != PointInPolygonResult.IsOutside
                    )
            ) {
                return null
            }
        }
    }
    return Paths64(
        rings.mapIndexed { index, ring ->
            if ((areaSign(ring) > 0) == (index == 0)) ring else Path64(ring.reversed())
        },
    )
}

private fun isSimple(ring: Path64): Boolean {
    if (ring.size < 3 || ring.toSet().size != ring.size || areaSign(ring) == 0) return false
    for (i in ring.indices) {
        val a = ring[i]
        val b = ring[(i + 1) % ring.size]
        val c = ring[(i + 2) % ring.size]
        if (cross(a, b, c) == 0L && (inBounds(c, a, b) || inBounds(a, b, c))) return false
        for (j in i + 2 until ring.size) {
            if (i == 0 && j == ring.lastIndex) continue
            if (intersects(a, b, ring[j], ring[(j + 1) % ring.size])) return false
        }
    }
    return true
}

private fun edgesTouch(a: Path64, b: Path64): Boolean = a.indices.any { i ->
    b.indices.any { j -> intersects(a[i], a[(i + 1) % a.size], b[j], b[(j + 1) % b.size]) }
}

private fun intersects(a: Point64, b: Point64, c: Point64, d: Point64): Boolean {
    val cSide = cross(a, b, c)
    val dSide = cross(a, b, d)
    val aSide = cross(c, d, a)
    val bSide = cross(c, d, b)
    return (cSide == 0L && inBounds(c, a, b)) || (dSide == 0L && inBounds(d, a, b)) ||
        (aSide == 0L && inBounds(a, c, d)) || (bSide == 0L && inBounds(b, c, d)) ||
        (
            ((cSide > 0 && dSide < 0) || (cSide < 0 && dSide > 0)) &&
                ((aSide > 0 && bSide < 0) || (aSide < 0 && bSide > 0))
            )
}

private fun inBounds(p: Point64, a: Point64, b: Point64): Boolean =
    p.x in minOf(a.x, b.x)..maxOf(a.x, b.x) && p.y in minOf(a.y, b.y)..maxOf(a.y, b.y)

// The input range bounds individual products below Long.MAX_VALUE. The area sum has no vertex-count bound.
private fun cross(a: Point64, b: Point64, c: Point64): Long =
    (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)

private fun areaSign(points: List<Point64>): Int = points.indices.fold(BigInteger.ZERO) { area, i ->
    val a = points[i]
    val b = points[(i + 1) % points.size]
    area + BigInteger.valueOf(a.x) * BigInteger.valueOf(b.y) - BigInteger.valueOf(a.y) * BigInteger.valueOf(b.x)
}.signum()

private fun PolyTree64.result(scale: Long = 1): OffsetResult {
    val regions = mutableListOf<PolygonRegionUm>()
    fun visit(container: PolyPath64) {
        for (i in 0 until container.count) {
            val outer = container[i]
            val holes = List(outer.count) { outer[it] }
            regions.add(PolygonRegionUm(outer.polygon.toRing(scale), holes.map { it.polygon.toRing(scale) }))
            holes.forEach(::visit)
        }
    }
    visit(this)
    if (regions.any { it.validatedPaths() == null }) return invalid(OffsetResult.Reason.QUANTIZATION)
    return OffsetResult.Offset(regions)
}

private fun Path64.toRing(scale: Long): PolygonUm {
    val quantized = Path64(
        map {
            Point64((it.x.toDouble() / scale).roundToLong(), (it.y.toDouble() / scale).roundToLong())
        },
    )
    return PolygonUm(Clipper.trimCollinear(quantized).map { PointUm(Um(it.x), Um(it.y)) })
}

private const val EDGE_SCALE = 1_024L

private fun Point64.scaled() = Point64(x * EDGE_SCALE, y * EDGE_SCALE)

private fun inRange(value: Long): Boolean = value in -100_000_000L..100_000_000L

private fun invalid(reason: OffsetResult.Reason) = OffsetResult.Invalid(reason)

private fun invalidRegion() = invalid(OffsetResult.Reason.MALFORMED_REGION)
