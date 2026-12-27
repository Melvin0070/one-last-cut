package com.onelastcut.core.planning

import com.onelastcut.core.drafting.TAPE_ROUNDING_LIMIT_UM
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Um
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot

/** The corner of the cloth, seen with the grain running right, that a chalk mark is found from. */
enum class ClothCorner { TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT }

/** A line of the squared rectangle that the piece marks are measured from. */
enum class ChalkLine { TOP, LEFT }

/**
 * One mark on [line]: from [corner] go [along] the cloth's own edge, then [inward] square to it. Both are whole eighths
 * of an inch. [at] is where the mark falls in the squared frame.
 */
data class ChalkMark(val line: ChalkLine, val corner: ClothCorner, val along: Int, val inward: Int, val at: PointUm)

/**
 * How to chalk the two lines that a squared layout is measured from, using only edges the tailor can touch.
 *
 * [reach] bounds how far a point given by its distances from the two chalked lines can lie from its place in the
 * squared frame. It covers the real edge being anywhere within its uncertainty, the edge's shape within
 * [STATION_SLACK_UM] of where the tape should land, the rounding to eighths, and the lines ending up slightly out of
 * square. It does not cover a misread tape or a slip of the hand; as everywhere, those belong to the seam allowance
 * (decision 0007).
 *
 * [reserve] is what planning keeps clear: [reach], and room to round a piece's marks to eighths as well. Marks are then
 * held to [reach] alone, so a layout that was planned can nearly always be marked.
 *
 * [squareCheck] is the unit of a 3-4-5 triangle on the two lines, in whole inches, or null on cloth too small for one.
 */
data class ChalkFrame(val marks: List<ChalkMark>, val reach: Um, val squareCheck: Int?) {
    val reserve: Um get() = Um(reach.value + TAPE_ROUNDING_LIMIT_UM)
}

sealed interface ChalkFraming {
    data class Ready(val frame: ChalkFrame) : ChalkFraming

    /** The cloth can be planned on but its rectangle cannot be found again with a tape. */
    data class Refused(val reason: String) : ChalkFraming
}

/** Finds the marks for each line that leave the least error. A nick or a corner under the tape rules a place out. */
fun chalkFrame(cloth: SquaredCloth): ChalkFraming {
    fun refuse() = ChalkFraming.Refused("The cloth edges are too uneven to chalk the rectangle from")
    val ring = cloth.frame.nearestSquared(cloth.measured.outline.ring)
    val spread = cloth.measured.outline.uncertainty
    val width = cloth.inner.width.value
    val height = cloth.inner.height.value
    val top = Side(ring.vertices.map { it.x.value to it.y.value }, spread, width, height).bestLine() ?: return refuse()
    val left = Side(ring.vertices.map { it.y.value to it.x.value }, spread, height, width).bestLine() ?: return refuse()
    // A point is found at its distance square to each line, so a line's own slope lengthens the other coordinate.
    val down = top.worst + (height + OVERHANG_UM) * top.slope * top.slope / 2
    val across = left.worst + (width + OVERHANG_UM) * left.slope * left.slope / 2
    val reach = ceil(hypot(down, across)).toLong() + ARITHMETIC_UM
    if (reach > MAX_REACH_UM) return refuse()
    val marks = listOf(
        ChalkMark(
            ChalkLine.TOP, ClothCorner.TOP_LEFT, top.near.along, top.near.inward, PointUm(Um(top.near.at), Um(0)),
        ),
        ChalkMark(
            ChalkLine.TOP, ClothCorner.TOP_RIGHT, top.far.along, top.far.inward, PointUm(Um(top.far.at), Um(0)),
        ),
        ChalkMark(
            ChalkLine.LEFT, ClothCorner.TOP_LEFT, left.near.along, left.near.inward, PointUm(Um(0), Um(left.near.at)),
        ),
        ChalkMark(
            ChalkLine.LEFT, ClothCorner.BOTTOM_LEFT, left.far.along, left.far.inward, PointUm(Um(0), Um(left.far.at)),
        ),
    )
    val unit = minOf(width / (4 * INCH_UM), height / (3 * INCH_UM), MAX_CHECK_UNIT).toInt()
    return ChalkFraming.Ready(ChalkFrame(marks, Um(reach), unit.takeIf { it >= MIN_CHECK_UNIT }))
}

/** [error] is the furthest the mark can be off its line, in micrometres square to the line. */
private class Station(val at: Long, val along: Int, val inward: Int, val error: Long)

private class StationPair(val near: Station, val far: Station, val worst: Double, val slope: Double)

/**
 * One side of the cloth with its line on `v = 0`: `u` runs along the line and `v` into the cloth, so the edge itself
 * lies at small negative `v`.
 */
private class Side(
    private val points: List<Pair<Long, Long>>,
    private val spread: List<Um>,
    private val length: Long,
    private val depth: Long,
) {
    fun bestLine(): StationPair? {
        val nearCorner = points.minBy { (u, v) -> u + v }.first
        val farCorner = points.minBy { (u, v) -> v - u }.first
        val near = STATIONS.mapNotNull { station(it, nearCorner + it * EIGHTH_UM) }
        val far = STATIONS.mapNotNull { station(it, farCorner - it * EIGHTH_UM) }
        return near.flatMap { a -> far.mapNotNull { b -> line(a, b) } }.minByOrNull { it.worst }
    }

    private fun line(near: Station, far: Station): StationPair? {
        // Each mark may also sit off its station along the edge, which brings the two closer together.
        val span = far.at - near.at - 2 * STATION_SLACK_UM
        if (span < length / 2) return null
        val slope = (near.error + far.error).toDouble() / span
        val before = near.error + (abs(near.at) + OVERHANG_UM + STATION_SLACK_UM) * slope
        val after = far.error + (abs(length - far.at) + OVERHANG_UM + STATION_SLACK_UM) * slope
        return StationPair(near, far, maxOf(before, after), slope)
    }

    private fun station(along: Int, at: Long): Station? {
        // The real edge above the tape was read as a point up to its uncertainty further along.
        val window = STATION_SLACK_UM + spread.maxOf { it.value }
        val from = at - window
        val to = at + window
        var least = Long.MAX_VALUE
        var most = Long.MIN_VALUE
        var doubt = 0L
        for (i in points.indices) {
            val (a, b) = listOf(points[i], points[(i + 1) % points.size]).sortedBy { it.first }
            if (b.first < from || a.first > to) continue
            val reached = a.between(b, maxOf(from, a.first), minOf(to, b.first))
            if (reached.first >= depth / 2) continue
            least = minOf(least, reached.first)
            most = maxOf(most, reached.last)
            doubt = maxOf(doubt, spread[i].value)
        }
        if (least > most) return null
        val inward = Math.floorDiv(-(least + most) / 2 + EIGHTH_UM / 2, EIGHTH_UM)
        if (inward < 1) return null
        val placed = inward * EIGHTH_UM
        val error = maxOf(abs(placed + least), abs(placed + most)) + doubt + ARITHMETIC_UM
        return Station(at, along, inward.toInt(), error)
    }

    /** The least and most `v` of this segment while `u` runs over the given stretch of it. */
    private fun Pair<Long, Long>.between(end: Pair<Long, Long>, from: Long, to: Long): LongRange {
        if (end.first == first) return minOf(second, end.second)..maxOf(second, end.second)
        fun at(u: Long) = second + (end.second - second).toDouble() * (u - first) / (end.first - first)
        return floor(minOf(at(from), at(to))).toLong()..ceil(maxOf(at(from), at(to))).toLong()
    }
}

/** How far from the intended place along the edge the tape may be put down: a worn corner, or a rounded distance. */
const val STATION_SLACK_UM = 10_000L
private const val EIGHTH_UM = 3_175L
private const val INCH_UM = 25_400L

/** More than [MAX_REACH_UM], so that a displaced point is still between the places where the error was worked out. */
private const val OVERHANG_UM = 20_000L
private const val MAX_REACH_UM = 15_000L
private const val ARITHMETIC_UM = 5L
private const val MIN_CHECK_UNIT = 2
private const val MAX_CHECK_UNIT = 9L

/** Two inches to ten from a corner, in eighths. */
private val STATIONS = listOf(16, 24, 32, 48, 64, 80)
