package com.onelastcut.core.geometry

import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VecUm
import java.math.BigInteger

/** A build without a usable mask cannot establish a positive placement. */
sealed interface RasterBuild<out T> {
    data class Ready<T>(val value: T) : RasterBuild<T>
    data object Empty : RasterBuild<Nothing>
    data class Indeterminate(val reason: Reason) : RasterBuild<Nothing>

    enum class Reason { INVALID_INPUT, COORDINATE_OVERFLOW, CELL_LIMIT }
}

/** Rejected is a cautious miss, not an exact infeasibility result. */
enum class RasterCheck { Accepted, Rejected, Indeterminate }

/** Guard for this flaw only. Pass zero if the input flaw has already been grown. */
data class RasterFlaw(val region: PolygonRegionUm, val guard: Um)

/**
 * Closed cells with faces at origin + integer multiples of step, including at negative coordinates.
 * Rings follow [PolygonRegionUm]'s topology precondition (not a topology validator). Empty outer
 * rings without holes and cloth with no proven free cells return [RasterBuild.Empty]. Invalid
 * dimensions, degenerate rings, out-of-Um faces and boxes exceeding 1,048,576 cells are indeterminate.
 */
data class RasterGrid(val origin: PointUm, val step: Um) {
    /**
     * A free cell is wholly in cloth material, touches no boundary or flaw, and meets every
     * segment's guard and every flaw's guard. Positive guard equality is allowed. Guard lists
     * follow the input ring order, vertex i to i+1. Null means all guards in that group are zero.
     */
    fun cloth(
        region: PolygonRegionUm,
        outerGuards: List<Um>? = null,
        holeGuards: List<List<Um>>? = null,
        flaws: List<RasterFlaw> = emptyList(),
    ): RasterBuild<CautiousCloth> {
        if (step.value <= 0L || !region.hasRings() ||
            !region.outer.acceptsGuards(outerGuards) ||
            (
                holeGuards != null && (
                    holeGuards.size != region.holes.size ||
                        region.holes.indices.any { !region.holes[it].acceptsGuards(holeGuards[it]) }
                    )
                ) ||
            flaws.any { it.guard.value < 0 || !it.region.hasRings() || it.region.outer.vertices.isEmpty() }
        ) {
            return invalid
        }
        if (region.outer.vertices.isEmpty()) return RasterBuild.Empty
        val boundary = CellRegion(region)
        val guardedEdges = boundary.edgesByRing.flatMapIndexed { ring, edges ->
            val guards = if (ring == 0) outerGuards else holeGuards?.get(ring - 1)
            edges.mapIndexed { i, edge -> edge to Radius.guard(guards?.get(i) ?: Um(0)) }
        }
        val obstacles = flaws.map { CellRegion(it.region) to Radius.guard(it.guard) }
        val window = window(region.outer, Radius.ZERO, outer = false)
        if (window !is RasterBuild.Ready) return noMask(window)
        val mask = window.value.mask(step) { cell ->
            guardedEdges.none { (edge, guard) -> edge.reaches(cell, guard, inclusive = false) } &&
                boundary.contains(cell.low) &&
                obstacles.none { (flaw, guard) -> flaw.reaches(cell, guard, inclusive = false) }
        }
        return if (mask.isEmpty) RasterBuild.Empty else RasterBuild.Ready(CautiousCloth(mask))
    }

    /**
     * Material covers every touching cell. The separate pair mask covers the closed Euclidean
     * gap/2 neighbourhood (including exact half-micrometres). Only material is tested against cloth.
     */
    fun piece(region: PolygonRegionUm, pairGap: Um = Um(0)): RasterBuild<CautiousPiece> {
        if (step.value <= 0L || pairGap.value < 0 || !region.hasRings()) return invalid
        if (region.outer.vertices.isEmpty()) return RasterBuild.Empty
        val radius = Radius(bi(pairGap.value))
        val pairWindow = window(region.outer, radius, outer = true)
        if (pairWindow !is RasterBuild.Ready) return noMask(pairWindow)
        val piece = CellRegion(region)
        fun cover(window: CellWindow, reach: Radius) = window.mask(step) { piece.reaches(it, reach, inclusive = true) }
        val materialWindow = window(region.outer, Radius.ZERO, outer = true)
        if (materialWindow !is RasterBuild.Ready) return noMask(materialWindow)
        val material = cover(materialWindow.value, Radius.ZERO)
        if (material.isEmpty) return RasterBuild.Empty
        val pair = if (pairGap.value == 0L) material else cover(pairWindow.value, radius)
        return RasterBuild.Ready(CautiousPiece(material, pair, pairGap))
    }

    private fun window(ring: PolygonUm, radius: Radius, outer: Boolean): RasterBuild<CellWindow> {
        val h = bi(step.value)
        fun limits(base: Um, coord: (PointUm) -> Um): Pair<BigInteger, BigInteger> {
            val o = bi(base.value)
            val lo = bi(ring.vertices.minOf { coord(it).value }) - o
            val hi = bi(ring.vertices.maxOf { coord(it).value }) - o
            val first: BigInteger
            val past: BigInteger
            if (outer) {
                // Include the cell on each side of a face exactly at the expanded bound.
                first = (lo.shiftLeft(1) - radius.twice).ceilDiv(h.shiftLeft(1)) - BigInteger.ONE
                past = (hi.shiftLeft(1) + radius.twice).floorDiv(h.shiftLeft(1)) + BigInteger.ONE
            } else {
                first = lo.ceilDiv(h)
                past = hi.floorDiv(h)
            }
            return o + first * h to o + past * h
        }
        val (x0, x1) = limits(origin.x, PointUm::x)
        val (y0, y1) = limits(origin.y, PointUm::y)
        if (x0 >= x1 || y0 >= y1) return RasterBuild.Empty
        if (!x0.fitsLong() || !x1.fitsLong() || !y0.fitsLong() || !y1.fitsLong()) {
            return RasterBuild.Indeterminate(RasterBuild.Reason.COORDINATE_OVERFLOW)
        }
        val width = (x1 - x0) / h
        val height = (y1 - y0) / h
        if (width * height > bi(MAX_CELLS.toLong())) return RasterBuild.Indeterminate(RasterBuild.Reason.CELL_LIMIT)
        return RasterBuild.Ready(CellWindow(XY(x0, y0), width.toInt(), height.toInt()))
    }
}

class CautiousCloth internal constructor(val free: CellBits) {
    /**
     * A translation must put the piece on this lattice (same step and matching phase after the
     * shift). Unrepresentable translated faces or phase mismatch are indeterminate.
     *
     * Every point of the piece is in a marked closed cell. Each of these cells must be free,
     * so the whole piece is in cloth material and respects every cloth/hole/flaw guard.
     */
    fun accepts(piece: CautiousPiece, shift: VecUm): RasterCheck {
        val material = piece.material
        if (!material.canShift(shift) ||
            !free.alignedWith(material, shift, ZERO_SHIFT)
        ) {
            return RasterCheck.Indeterminate
        }
        val (dx, dy) = free.offsetOf(material, shift, ZERO_SHIFT)
        if (dx < 0 || dy < 0 || dx + material.width > free.width || dy + material.height > free.height) {
            return RasterCheck.Rejected
        }
        for (y in 0 until material.height) {
            for (x in 0 until material.width step WORD) {
                val n = minOf(WORD, material.width - x)
                if (material.chunk(x, y, n) and free.chunk(dx + x, dy + y, n).inv() != 0L) {
                    return RasterCheck.Rejected
                }
            }
        }
        return RasterCheck.Accepted
    }
}

class CautiousPiece internal constructor(
    val material: CellBits,
    val pairMask: CellBits,
    val pairGap: Um,
) {
    /**
     * Both translations must have representable mask faces and put the masks on a common lattice.
     * A common point of the two closed grown pieces would mark at least one common cell. Disjoint
     * masks therefore imply disjoint material and at least pairGap separation. Equality may miss
     * conservatively because the closed grown pieces would touch.
     */
    fun separatedFrom(shift: VecUm, other: CautiousPiece, otherShift: VecUm): RasterCheck {
        if (pairGap != other.pairGap ||
            !pairMask.canShift(shift) || !other.pairMask.canShift(otherShift) ||
            !pairMask.alignedWith(other.pairMask, otherShift, shift)
        ) {
            return RasterCheck.Indeterminate
        }
        val (dx, dy) = pairMask.offsetOf(other.pairMask, otherShift, shift)
        val x0 = maxOf(0, dx)
        val x1 = minOf(pairMask.width, dx + other.pairMask.width)
        val y0 = maxOf(0, dy)
        val y1 = minOf(pairMask.height, dy + other.pairMask.height)
        for (y in y0 until y1) {
            for (x in x0 until x1 step WORD) {
                val n = minOf(WORD, x1 - x)
                if (pairMask.chunk(x, y, n) and other.pairMask.chunk(x - dx, y - dy, n) != 0L) {
                    return RasterCheck.Rejected
                }
            }
        }
        return RasterCheck.Accepted
    }
}

/** Immutable row-major packed bits. The origin is the lower-left face of local cell (0, 0). */
class CellBits internal constructor(
    val origin: PointUm,
    val step: Um,
    val width: Int,
    val height: Int,
    private val words: LongArray,
) {
    val isEmpty: Boolean get() = words.all { it == 0L }

    /** Outside the stored window no cells are marked. */
    operator fun get(x: Int, y: Int): Boolean = x in 0 until width && y in 0 until height && chunk(x, y, 1) != 0L

    internal fun hasValidStorage(): Boolean {
        val cells = width.toLong() * height
        return width >= 0 && height >= 0 && cells <= Int.MAX_VALUE && words.size.toLong() == (cells + WORD - 1) / WORD
    }

    internal fun chunk(x: Int, y: Int, size: Int): Long {
        val index = y * width + x
        val word = index / WORD
        val skip = index % WORD
        var bits = words[word] ushr skip
        if (skip + size > WORD) bits = bits or (words[word + 1] shl (WORD - skip))
        return bits and (-1L ushr (WORD - size))
    }

    internal fun canShift(shift: VecUm): Boolean {
        fun axis(start: Um, delta: Um, count: Int): Boolean {
            val low = bi(start.value) + bi(delta.value)
            val high = low + bi(step.value) * bi(count.toLong())
            return low.fitsLong() && high.fitsLong()
        }
        return axis(origin.x, shift.dx, width) && axis(origin.y, shift.dy, height)
    }

    internal fun alignedWith(other: CellBits, shift: VecUm, own: VecUm): Boolean {
        if (step != other.step) return false
        val delta = displacement(other, shift, own)
        val h = bi(step.value)
        return delta.x.mod(h) == BigInteger.ZERO && delta.y.mod(h) == BigInteger.ZERO
    }

    internal fun offsetOf(other: CellBits, shift: VecUm, own: VecUm): Pair<Int, Int> {
        val delta = displacement(other, shift, own)
        val h = bi(step.value)
        // Beyond the maximum window span the masks cannot intersect, so an exact Int is unnecessary.
        val limit = bi(MAX_CELLS.toLong())
        fun clip(d: BigInteger) = (d / h).coerceIn(-limit, limit).toInt()
        return clip(delta.x) to clip(delta.y)
    }

    private fun displacement(other: CellBits, shift: VecUm, own: VecUm) = XY(
        bi(other.origin.x.value) + bi(shift.dx.value) - bi(origin.x.value) - bi(own.dx.value),
        bi(other.origin.y.value) + bi(shift.dy.value) - bi(origin.y.value) - bi(own.dy.value),
    )
}

private const val WORD = 64
private const val MAX_CELLS = 1_048_576
private val ZERO_SHIFT = VecUm(Um(0), Um(0))
private val invalid = RasterBuild.Indeterminate(RasterBuild.Reason.INVALID_INPUT)

private fun noMask(build: RasterBuild<CellWindow>): RasterBuild<Nothing> = when (build) {
    RasterBuild.Empty -> RasterBuild.Empty
    is RasterBuild.Indeterminate -> build
    is RasterBuild.Ready -> error("Expected no window")
}

private fun PolygonUm.acceptsGuards(guards: List<Um>?) =
    guards == null || (guards.size == vertices.size && guards.all { it.value >= 0 })

private fun PolygonRegionUm.hasRings(): Boolean {
    if (outer.vertices.isEmpty()) return holes.isEmpty()
    return (listOf(outer) + holes).all { ring ->
        val points = ring.vertices.map { XY(it) }
        points.size >= 3 && points.indices.fold(BigInteger.ZERO) { sum, i ->
            sum + points[i].cross(points[(i + 1) % points.size])
        }.signum() != 0
    }
}

private class CellWindow(val origin: XY, val width: Int, val height: Int) {
    fun mask(step: Um, includes: (Cell) -> Boolean): CellBits {
        val words = LongArray((width * height + WORD - 1) / WORD)
        val h = bi(step.value)
        var y = origin.y
        for (row in 0 until height) {
            var x = origin.x
            val top = y + h
            for (col in 0 until width) {
                val right = x + h
                if (includes(Cell(XY(x, y), XY(right, top)))) {
                    val index = row * width + col
                    words[index / WORD] = words[index / WORD] or (1L shl (index % WORD))
                }
                x = right
            }
            y = top
        }
        return CellBits(PointUm(Um(origin.x.toLong()), Um(origin.y.toLong())), step, width, height, words)
    }
}

private fun bi(value: Long) = BigInteger.valueOf(value)
private fun BigInteger.fitsLong() = bitLength() <= 63
private fun BigInteger.floorDiv(divisor: BigInteger): BigInteger {
    val (quotient, remainder) = divideAndRemainder(divisor)
    return if (remainder.signum() < 0) quotient - BigInteger.ONE else quotient
}
private fun BigInteger.ceilDiv(divisor: BigInteger) = -(-this).floorDiv(divisor)

private data class XY(val x: BigInteger, val y: BigInteger) {
    constructor(point: PointUm) : this(bi(point.x.value), bi(point.y.value))

    operator fun minus(other: XY) = XY(x - other.x, y - other.y)
    fun cross(other: XY) = x * other.y - y * other.x
    fun dot(other: XY) = x * other.x + y * other.y
}

private class Radius(val twice: BigInteger) {
    val squareTimesFour = twice * twice

    fun reaches(distanceSquareTimesFour: BigInteger, inclusive: Boolean): Boolean =
        if (inclusive) distanceSquareTimesFour <= squareTimesFour else distanceSquareTimesFour < squareTimesFour

    companion object {
        val ZERO = Radius(BigInteger.ZERO)
        fun guard(guard: Um) = Radius(bi(guard.value).shiftLeft(1))
    }
}

private class Cell(val low: XY, val high: XY) {
    val corners = listOf(low, XY(high.x, low.y), high, XY(low.x, high.y))

    fun distanceSquareTimesFour(p: XY): BigInteger {
        val dx = maxOf(low.x - p.x, p.x - high.x, BigInteger.ZERO)
        val dy = maxOf(low.y - p.y, p.y - high.y, BigInteger.ZERO)
        return (dx * dx + dy * dy).shiftLeft(2)
    }
}

/** Independent of the polygon-vs-polygon verifier. Each cell is classified by its actual faces. */
private class CellRegion(region: PolygonRegionUm) {
    val edgesByRing = (listOf(region.outer) + region.holes).map { ring ->
        val points = ring.vertices.map { XY(it) }
        points.indices.map { CellEdge(points[it], points[(it + 1) % points.size]) }
    }
    private val edges = edgesByRing.flatten()

    // Only queried once boundary contact has been ruled out. Even-odd works for either winding.
    fun contains(point: XY): Boolean {
        var inside = false
        for (edge in edges) {
            if ((edge.a.y > point.y) != (edge.b.y > point.y) &&
                edge.side(point) == edge.b.y.compareTo(edge.a.y)
            ) {
                inside = !inside
            }
        }
        return inside
    }

    // Without boundary contact, the connected cell is entirely material or entirely void.
    // A disjoint cell's nearest material point must be on a boundary, including hole edges.
    fun reaches(cell: Cell, radius: Radius, inclusive: Boolean): Boolean =
        edges.any { it.reaches(cell, radius, inclusive) } || contains(cell.low)
}

private class CellEdge(val a: XY, val b: XY) {
    private val direction = b - a
    private val lengthSquared = direction.dot(direction)
    private val xmin = minOf(a.x, b.x)
    private val xmax = maxOf(a.x, b.x)
    private val ymin = minOf(a.y, b.y)
    private val ymax = maxOf(a.y, b.y)

    fun side(p: XY) = direction.cross(p - a).signum()

    fun reaches(cell: Cell, radius: Radius, inclusive: Boolean): Boolean {
        val dx = maxOf(cell.low.x - xmax, xmin - cell.high.x, BigInteger.ZERO)
        val dy = maxOf(cell.low.y - ymax, ymin - cell.high.y, BigInteger.ZERO)
        if (dx.signum() == 0 && dy.signum() == 0) {
            // The separating axes of a rectangle and a segment are x, y, and the segment normal.
            // Weak comparisons include contact, even when the segment degenerates to a point.
            val sides = cell.corners.map(::side)
            if (sides.min() <= 0 && sides.max() >= 0) return true
        }
        if (radius.twice.signum() == 0 || !radius.reaches((dx * dx + dy * dy).shiftLeft(2), inclusive)) return false
        // For disjoint segment/face pairs a minimum is attained at an endpoint of one of them.
        return radius.reaches(cell.distanceSquareTimesFour(a), inclusive) ||
            radius.reaches(cell.distanceSquareTimesFour(b), inclusive) ||
            cell.corners.any { corner ->
                val relative = corner - a
                val projection = direction.dot(relative)
                if (projection.signum() <= 0 || projection >= lengthSquared) {
                    false // The segment endpoints have already been tested against the entire cell.
                } else {
                    val cross = direction.cross(relative)
                    val numerator = (cross * cross).shiftLeft(2)
                    val threshold = radius.squareTimesFour * lengthSquared
                    if (inclusive) numerator <= threshold else numerator < threshold
                }
            }
    }
}
