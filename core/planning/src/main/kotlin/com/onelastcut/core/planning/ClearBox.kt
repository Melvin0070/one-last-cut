package com.onelastcut.core.planning

import com.onelastcut.core.geometry.OffsetResult
import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.offset
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Um
import kotlin.math.abs

/** Closed and axis-aligned in the squared frame, in whole micrometres. */
internal data class Box(val x0: Long, val y0: Long, val x1: Long, val y1: Long) {
    val width get() = x1 - x0
    val height get() = y1 - y0

    fun crossesX(other: Box) = x0 < other.x1 && x1 > other.x0
    fun crossesY(other: Box) = y0 < other.y1 && y1 > other.y0

    fun ring() = polygonOf(x0 to y0, x1 to y0, x1 to y1, x0 to y1)
}

private fun polygonOf(vararg points: Pair<Long, Long>) =
    PolygonUm(points.distinct().map { (x, y) -> PointUm(Um(x), Um(y)) })

/**
 * Boxes that together contain everywhere the real edge can be. Each segment is cut into short lengths, so that a slant
 * costs little more than its own depth, then boxed outwards and grown by its uncertainty.
 */
internal fun edgeBoxes(frame: SquareFrame, boundary: MeasuredRing): List<Box> {
    val floors = boundary.ring.vertices.map { point ->
        val (x, y) = frame.squaredTimesD(point)
        Math.floorDiv(x, frame.d) to Math.floorDiv(y, frame.d)
    }
    // A coordinate is at least its floor and less than one more, at both ends and so everywhere between them.
    val above = if (frame.d == 1L) 0L else 1L
    val mostParts = (MAX_BOXES / floors.size).coerceIn(1, MAX_PARTS).toLong()
    return floors.indices.flatMap { i ->
        val (ax, ay) = floors[i]
        val (bx, by) = floors[(i + 1) % floors.size]
        val spread = boundary.uncertainty[i].value
        val parts = (minOf(abs(bx - ax), abs(by - ay)) / BOX_DEPTH_UM + 1).coerceAtMost(mostParts)
        fun low(a: Long, b: Long, k: Long) = Math.floorDiv(a * (parts - k) + b * k, parts) - spread
        fun high(a: Long, b: Long, k: Long) = -Math.floorDiv(-(a * (parts - k) + b * k), parts) + above + spread
        (0 until parts).map { k ->
            Box(
                minOf(low(ax, bx, k), low(ax, bx, k + 1)),
                minOf(low(ay, by, k), low(ay, by, k + 1)),
                maxOf(high(ax, bx, k), high(ax, bx, k + 1)),
                maxOf(high(ay, by, k), high(ay, by, k + 1)),
            )
        }
    }
}

/** The largest box that contains [core] and overlaps no blocker, or null when a blocker already reaches into [core]. */
internal fun largestClearBox(blockers: List<Box>, core: Box): Box? {
    if (core.width <= 0 || core.height <= 0 || blockers.any { it.crossesX(core) && it.crossesY(core) }) return null
    val (beside, endwise) = blockers.partition { it.crossesY(core) }
    val left = beside.filter { it.x1 <= core.x0 }.maxOfOrNull { it.x1 } ?: return null
    val right = beside.filter { it.x0 >= core.x1 }.minOfOrNull { it.x0 } ?: return null
    // Blockers off a corner of the core can be avoided in either direction, so each one is a possible side.
    val starts = (endwise.map { it.x1 }.filter { it in left..core.x0 } + left).distinct()
    val byStart = endwise.sortedBy { it.x0 }
    var best: Box? = null
    for (start in starts) {
        var top: Long? = null
        var bottom: Long? = null
        fun consider(end: Long) {
            val box = Box(start, top ?: return, end, bottom ?: return)
            val old = best
            if (old == null || box.width.toDouble() * box.height > old.width.toDouble() * old.height) best = box
        }
        for (blocker in byStart) {
            if (blocker.x0 >= right) break
            if (blocker.x1 <= start) continue
            if (blocker.x0 >= core.x1) consider(blocker.x0)
            if (blocker.y1 <= core.y0) {
                top = maxOf(top ?: blocker.y1, blocker.y1)
            } else {
                bottom = minOf(bottom ?: blocker.y0, blocker.y0)
            }
        }
        consider(right)
    }
    return best
}

/**
 * This ring grown by at least [distance]: every point nearer than that is covered, even where the real ring is up to
 * 1 µm from this one. Keeps the shape while the offset has few enough vertices for the solver, and otherwise falls back
 * to an eight-sided outline, which needs no clipping. A gap that the growth closes in is given up too.
 */
internal fun PolygonUm.grownAtLeast(distance: Long): PolygonUm {
    val grown = (PolygonRegionUm(this).offset(Um(distance + OFFSET_SLACK_UM)) as? OffsetResult.Offset)
        ?.regions?.singleOrNull()?.outer
    if (grown != null && PolygonRegionUm(grown).isSupportedRegion()) return grown
    val reach = distance + OFFSET_SLACK_UM
    // Half as much again is more than √2 times the distance, which is how far a diagonal side moves.
    val diagonal = reach + (reach + 1) / 2
    val box = boundingBox()
    val x0 = box.x0 - reach
    val y0 = box.y0 - reach
    val x1 = box.x1 + reach
    val y1 = box.y1 + reach
    val leastSum = vertices.minOf { it.x.value + it.y.value } - diagonal
    val mostSum = vertices.maxOf { it.x.value + it.y.value } + diagonal
    val leastDifference = vertices.minOf { it.x.value - it.y.value } - diagonal
    val mostDifference = vertices.maxOf { it.x.value - it.y.value } + diagonal
    return polygonOf(
        leastSum - y0 to y0,
        mostDifference + y0 to y0,
        x1 to x1 - mostDifference,
        x1 to mostSum - x1,
        mostSum - y1 to y1,
        leastDifference + y1 to y1,
        x0 to x0 - leastDifference,
        x0 to leastSum - x0,
    )
}

/** Everywhere within [distance] of this box straight across or straight along it: a part of its round offset. */
internal fun Box.grownAtMost(distance: Long): PolygonUm = if (distance == 0L) {
    ring()
} else {
    polygonOf(
        x0 to y0 - distance, x1 to y0 - distance, x1 to y0, x1 + distance to y0,
        x1 + distance to y1, x1 to y1, x1 to y1 + distance, x0 to y1 + distance,
        x0 to y1, x0 - distance to y1, x0 - distance to y0, x0 to y0,
    )
}

internal fun PolygonUm.boundingBox() = Box(
    vertices.minOf { it.x.value },
    vertices.minOf { it.y.value },
    vertices.maxOf { it.x.value },
    vertices.maxOf { it.y.value },
)

/** Like [isSupportedRegion] without the solver's vertex limit: a long outline is squared, never solved on. */
internal fun PolygonRegionUm.isSimpleRegion(): Boolean = offset(Um(0)) is OffsetResult.Offset

/** The offset's 2 µm chord tolerance and its rounding, plus the 1 µm the ring itself may be out. */
private const val OFFSET_SLACK_UM = 4L
private const val BOX_DEPTH_UM = 1_000L
private const val MAX_PARTS = 32
private const val MAX_BOXES = 4_096
