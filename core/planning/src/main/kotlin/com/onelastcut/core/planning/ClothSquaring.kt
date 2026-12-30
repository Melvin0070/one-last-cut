package com.onelastcut.core.planning

import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.coversWithClearance
import com.onelastcut.core.geometry.isSeparatedFrom
import com.onelastcut.core.model.Axis
import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.LineUm
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.RectUm
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.UncertainPolygon
import com.onelastcut.core.model.VecUm
import java.math.BigInteger
import kotlin.math.abs
import kotlin.math.roundToLong

/** Losing more cloth than this along any one side means the cloth is not nearly rectangular (decision 0027). */
val MAX_SQUARING_LOSS = Um(50_000)

/** The same limit on small cloth: no side may lose more than this part of the cloth's size. */
const val MAX_SQUARING_LOSS_DIVISOR = 8L

/**
 * One closed ring as read. The real edge lies within `uncertainty[i]` of the segment from vertex `i` to the next one.
 * It excludes the base guard.
 */
data class MeasuredRing(val ring: PolygonUm, val uncertainty: List<Um>)

/**
 * A cloth as read, in any one frame: usually the table frame of its photo. [grain] is the direction in that frame that
 * becomes cloth +x; its length does not matter, its sense does (one-way cloth runs along it). [flaws] are not grown.
 *
 * [avoid] are areas to keep clear whose true extent is not known, such as the box around a slit the tailor calls
 * damage. Cloth may well be sound inside them, so they limit FITS and are never evidence for NO FIT.
 */
data class MeasuredCloth(
    val outline: MeasuredRing,
    val holes: List<MeasuredRing>,
    val flaws: List<PolygonUm>,
    val grain: VecUm,
    val avoid: List<MeasuredRing> = emptyList(),
)

sealed interface ClothMeasurement {
    data class Ready(val cloth: MeasuredCloth) : ClothMeasurement
    data class Refused(val reason: String) : ClothMeasurement
}

/**
 * The geometry of a confirmed cloth record, still in its table frame. Coordinates are rounded to whole micrometres and
 * 1 µm is added to every edge uncertainty for it. Borders and print repeats are refused, not dropped: they are not
 * carried into the squared frame yet. The caller still applies [ClothRecord.oneWay] to the allowed turns.
 */
fun measuredCloth(record: ClothRecord): ClothMeasurement {
    fun refuse(reason: String) = ClothMeasurement.Refused(reason)
    if (record.partial || record.grainAxis != Axis.X) return refuse("Expected full cloth with confirmed grain X")
    if (record.borders.isNotEmpty()) return refuse("Border bands are not carried into the squared frame")
    if (record.repeat != PrintRepeat.None) return refuse("Print repeats are not carried into the squared frame")
    val frame = record.tableToCloth ?: return refuse("Confirm cloth reference edges first")
    if (frame.reflected || !frame.rotationDeg.isFinite()) return refuse("Unsupported cloth frame")
    val radians = StrictMath.toRadians(frame.rotationDeg)
    // Table to cloth turns by this angle, so cloth +x lies at minus the angle in the table frame.
    val grain = VecUm(
        Um((StrictMath.cos(radians) * GEOMETRY_LIMIT).roundToLong()),
        Um((-StrictMath.sin(radians) * GEOMETRY_LIMIT).roundToLong()),
    )
    val outline = record.outline.measured() ?: return refuse("Invalid cloth outline or edge uncertainty")
    val holes = record.holes.map { it.measured() ?: return refuse("Invalid cloth hole or edge uncertainty") }
    val flaws = record.flaws.map { flaw ->
        PolygonUm(flaw.polygon.vertices.map { it.rounded() ?: return refuse("Invalid cloth flaw") })
    }
    return ClothMeasurement.Ready(MeasuredCloth(outline, holes, flaws, grain))
}

private fun UncertainPolygon.measured(): MeasuredRing? {
    if (vertices.size != uncertainty.size) return null
    val ring = PolygonUm(vertices.map { it.rounded() ?: return null })
    return MeasuredRing(ring, uncertainty.map { Um((it.restrictedMarginUm() ?: return null).value + ROUNDING_UM) })
}

private fun PointMm.rounded(): PointUm? {
    val scaled = listOf(x.value * 1_000, y.value * 1_000)
    if (scaled.any { !it.isFinite() || abs(it) > GEOMETRY_LIMIT }) return null
    return PointUm(Um(scaled[0].roundToLong()), Um(scaled[1].roundToLong()))
}

/** The most cloth given up along each side: from the furthest the real edge can reach to the inner rectangle. */
data class ClothGivenUp(val startX: Um, val startY: Um, val endX: Um, val endY: Um) {
    val largest: Um get() = Um(maxOf(startX.value, startY.value, endX.value, endY.value))
}

/**
 * A nearly rectangular cloth between two rectangles, both in the squared frame: [inner] lies inside the real outline
 * and [outer] contains it, wherever within its uncertainty the real edge is. [inner] starts at (0, 0) with x along the
 * grain. Its height is a multiple of 4 µm so that a lengthwise or gate fold lands on whole micrometres.
 *
 * The rectangle's sides are not edges the tailor can touch. A distance measured from one of them needs that side
 * chalked first, up to [givenUp] in from the real edge.
 */
class SquaredCloth internal constructor(
    val measured: MeasuredCloth,
    val frame: SquareFrame,
    val inner: RectUm,
    val outer: RectUm,
) {
    val givenUp: ClothGivenUp
        get() = ClothGivenUp(
            Um(-outer.x.value),
            Um(-outer.y.value),
            Um(outer.x.value + outer.width.value - inner.width.value),
            Um(outer.y.value + outer.height.value - inner.height.value),
        )

    /** The full-length centre crease of [inner]: what a half's `FoldMark.onto` must list for the ordinary fold. */
    val centreCrease: LineUm
        get() {
            val middle = Um(inner.height.value / 2)
            return LineUm(PointUm(Um(0), middle), PointUm(inner.width, middle))
        }

    private val scaledCloth =
        PolygonRegionUm(measured.outline.ring * frame.d, measured.holes.map { it.ring * frame.d })
    private val scaledFlaws = measured.flaws.map { PolygonRegionUm(it * frame.d) }
    private val scaledAvoid = measured.avoid.map { area ->
        PolygonRegionUm(area.ring * frame.d) to area.uncertainty.maxOf { it.value }
    }
    private val scaledEdges = (listOf(measured.outline) + measured.holes)
        .flatMap { (it.ring * frame.d).sides().zip(it.uncertainty) }

    /**
     * Whether a cut placed in the squared frame is safe on the cloth as measured: on the cloth, at least [guard] plus
     * the edge's own uncertainty from every edge of the outline and holes and from every area to avoid, and at least
     * [guard] from every flaw. Exact, and independent of the rectangles and of every approximation made to find them.
     */
    fun clearsMeasuredCloth(cut: PolygonUm, guard: Um): Boolean {
        if (guard.value !in 0..GEOMETRY_LIMIT || !cut.vertices.all { it.isBounded() }) return false
        val placed = PolygonRegionUm(frame.scaled(cut))
        if (!scaledCloth.coversWithClearance(placed)) return false
        val cutSides = placed.outer.sides()
        // The cut is inside, so no edges cross and an endpoint attains each distance.
        return scaledEdges.all { (edge, uncertainty) ->
            val distance = Um((guard.value + uncertainty.value) * frame.d)
            cutSides.all { side ->
                side.from.isAtLeast(distance, edge) && side.to.isAtLeast(distance, edge) &&
                    edge.from.isAtLeast(distance, side) && edge.to.isAtLeast(distance, side)
            }
        } && scaledFlaws.all { it.isSeparatedFrom(placed, Um(guard.value * frame.d)) } &&
            scaledAvoid.all { (area, spread) -> area.isSeparatedFrom(placed, Um((guard.value + spread) * frame.d)) }
    }

    /** Whether [cut] crosses none of these measured edges and stays at least the given distance from each. Exact. */
    internal fun staysFrom(cut: PolygonUm, edges: List<Pair<LineUm, Um>>): Boolean {
        val sides = frame.scaled(cut).sides()
        return edges.all { (measured, kept) ->
            val edge = PolygonUm(listOf(measured.from, measured.to)).times(frame.d).vertices.let {
                LineUm(it[0], it[1])
            }
            val distance = Um(kept.value * frame.d)
            sides.all { side ->
                !side.crosses(edge) && side.from.isAtLeast(distance, edge) && side.to.isAtLeast(distance, edge) &&
                    edge.from.isAtLeast(distance, side) && edge.to.isAtLeast(distance, side)
            }
        }
    }
}

sealed interface ClothSquaring {
    data class Squared(val cloth: SquaredCloth) : ClothSquaring

    /** Not a verdict on the order. The cloth needs the general outline, not this shortcut, or the reading is unusable. */
    data class Refused(val reason: String) : ClothSquaring
}

/**
 * Squares a measured cloth to its grain (decision 0027).
 *
 * Refuses a cloth that is not nearly rectangular: when no grain-aligned rectangle inside it comes within
 * [MAX_SQUARING_LOSS], or an eighth of the cloth on small pieces, of all four outermost sides at once. An L-shape or a
 * deep notch ends here. Holes and flaws do not affect the rectangle; [squaredProblems] keeps them as obstacles.
 *
 * How a planner uses the result:
 * 1. [squaredProblems] gives an inner and an outer problem for the prepared pieces.
 * 2. Solve the inner one. If it fits, [squaredVerdict] checks the layout on the measured cloth and returns it.
 * 3. Otherwise solve the outer one too and pass both to [squaredVerdict]. Only the outer problem can prove NO FIT, and
 *    its own layouts are never shown.
 */
fun squareCloth(cloth: MeasuredCloth): ClothSquaring {
    fun refuse(reason: String) = ClothSquaring.Refused(reason)
    val stable = cloth.snapshot()
    stable.defect()?.let { return refuse(it) }
    val turned = SquareFrame.along(stable.grain)
    val blockers = edgeBoxes(turned, stable.outline)
    val reach = Box(
        blockers.minOf { it.x0 },
        blockers.minOf { it.y0 },
        blockers.maxOf { it.x1 },
        blockers.maxOf { it.y1 },
    )
    val lossX = minOf(MAX_SQUARING_LOSS.value, reach.width / MAX_SQUARING_LOSS_DIVISOR)
    val lossY = minOf(MAX_SQUARING_LOSS.value, reach.height / MAX_SQUARING_LOSS_DIVISOR)
    val core = Box(reach.x0 + lossX, reach.y0 + lossY, reach.x1 - lossX, reach.y1 - lossY)
    val found = largestClearBox(blockers, core) ?: return refuse(NOT_RECTANGULAR)
    val height = found.height - found.height % FOLD_MULTIPLE_UM
    if (found.width > GEOMETRY_LIMIT || height !in 1..GEOMETRY_LIMIT) return refuse("Unsupported cloth size")
    val squared = SquaredCloth(
        stable,
        turned.startingAt(found.x0, found.y0),
        RectUm(Um(0), Um(0), Um(found.width), Um(height)),
        RectUm(Um(reach.x0 - found.x0), Um(reach.y0 - found.y0), Um(reach.width), Um(reach.height)),
    )
    // Being clear of every edge does not say which side of them the rectangle is on.
    val outline = PolygonRegionUm(stable.outline.ring * turned.d)
    val inside = outline.coversWithClearance(PolygonRegionUm(squared.frame.scaled(squared.inner.ring())))
    return if (inside) ClothSquaring.Squared(squared) else refuse(NOT_RECTANGULAR)
}

private fun MeasuredCloth.defect(): String? {
    val boundaries = listOf(outline) + holes + avoid
    val rings = boundaries.map { it.ring } + flaws
    return when {
        (grain.dx.value == 0L && grain.dy.value == 0L) || !PointUm(grain.dx, grain.dy).isBounded() ->
            "Invalid grain direction"
        holes.size + flaws.size + avoid.size > MAX_OBSTACLES -> "Too many cloth obstructions"
        rings.any { ring -> ring.vertices.size !in 3..MAX_RING || !ring.vertices.all { it.isBounded() } } ->
            "Invalid cloth, hole or flaw outline"
        boundaries.any { it.uncertainty.size != it.ring.vertices.size } ||
            boundaries.any { ring -> ring.uncertainty.any { it.value !in 0..GEOMETRY_LIMIT } } ->
            "Invalid edge uncertainty"
        !PolygonRegionUm(outline.ring, holes.map { it.ring }).isSimpleRegion() ||
            (
                flaws + avoid.map {
                    it.ring
                }
                ).any { !PolygonRegionUm(it).isSimpleRegion() } -> "Invalid cloth, hole or flaw outline"
        else -> null
    }
}

private fun MeasuredCloth.snapshot(): MeasuredCloth {
    fun MeasuredRing.frozen() = MeasuredRing(ring.foldSnapshot(), uncertainty.foldFrozenList())
    return MeasuredCloth(
        outline.frozen(),
        holes.map { it.frozen() }.foldFrozenList(),
        flaws.map { it.foldSnapshot() }.foldFrozenList(),
        grain,
        avoid.map { it.frozen() }.foldFrozenList(),
    )
}

internal fun RectUm.ring(): PolygonUm {
    val right = Um(x.value + width.value)
    val bottom = Um(y.value + height.value)
    return PolygonUm(listOf(PointUm(x, y), PointUm(right, y), PointUm(right, bottom), PointUm(x, bottom)))
}

private operator fun PolygonUm.times(scale: Long) =
    PolygonUm(vertices.map { PointUm(Um(it.x.value * scale), Um(it.y.value * scale)) })

internal fun PolygonUm.sides() = vertices.indices.map { LineUm(vertices[it], vertices[(it + 1) % vertices.size]) }

private data class Exact(val x: BigInteger, val y: BigInteger) {
    fun dot(other: Exact): BigInteger = x * other.x + y * other.y
    fun cross(other: Exact): BigInteger = x * other.y - y * other.x
}

private operator fun PointUm.minus(other: PointUm) =
    Exact(BigInteger.valueOf(x.value - other.x.value), BigInteger.valueOf(y.value - other.y.value))

private fun PointUm.isAtLeast(distance: Um, segment: LineUm): Boolean {
    val along = segment.to - segment.from
    val here = this - segment.from
    val length = along.dot(along)
    val projection = along.dot(here)
    val squared = BigInteger.valueOf(distance.value).pow(2)
    return when {
        projection.signum() <= 0 -> here.dot(here) >= squared
        projection >= length -> (this - segment.to).let { it.dot(it) } >= squared
        else -> along.cross(here).pow(2) >= squared * length
    }
}

private fun LineUm.crosses(other: LineUm): Boolean {
    fun LineUm.side(p: PointUm) = (to - from).cross(p - from).signum()
    return side(other.from) * side(other.to) < 0 && other.side(from) * other.side(to) < 0
}

/** Rounding a point to whole micrometres moves it, and any edge between two such points, by less than this. */
private const val ROUNDING_UM = 1L
private const val FOLD_MULTIPLE_UM = 4L
private const val MAX_OBSTACLES = 64
private const val MAX_RING = 1_024
private const val NOT_RECTANGULAR = "Cloth is too far from a rectangle to square"
