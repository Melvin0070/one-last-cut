package com.onelastcut.app

import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VecUm
import com.onelastcut.core.planning.ChalkFrame
import com.onelastcut.core.planning.ChalkFraming
import com.onelastcut.core.planning.ClothSquaring
import com.onelastcut.core.planning.MeasuredCloth
import com.onelastcut.core.planning.MeasuredRing
import com.onelastcut.core.planning.SquaredCloth
import com.onelastcut.core.planning.chalkFrame
import com.onelastcut.core.planning.simplifiedRing
import com.onelastcut.core.planning.squareCloth
import com.onelastcut.vision.reading.CLASSIC_EDGE_UNCERTAINTY
import com.onelastcut.vision.reading.ClassicMatPoint
import com.onelastcut.vision.reading.ClassicMatResult
import com.onelastcut.vision.reading.SkippedKind
import com.onelastcut.vision.reading.SkippedRegion
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlinx.serialization.Serializable

/** Square to the photo's top view, whose x runs along the marker rows and whose y falls towards the tailor. */
@Serializable
internal data class PhotoArea(val left: Um, val top: Um, val right: Um, val bottom: Um) {
    fun grown(x: Long, y: Long) =
        PhotoArea(Um(left.value - x), Um(top.value - y), Um(right.value + x), Um(bottom.value + y))

    fun ring() = PolygonUm(
        listOf(PointUm(left, top), PointUm(right, top), PointUm(right, bottom), PointUm(left, bottom)),
    )
}

@Serializable
internal enum class GapAnswer { NOT_A_HOLE, DAMAGE }

/**
 * An opening the reading closed or skipped (decision 0025). [corners] are on the photo, for showing it. Without an
 * [answer] it counts as damage.
 */
@Serializable
internal data class ScanGap(
    val corners: List<ImageFraction>,
    val area: PhotoArea,
    val slit: Boolean,
    val answer: GapAnswer? = null,
) {
    val blocks get() = answer != GapAnswer.NOT_A_HOLE
}

/**
 * The outline an audited photo gave, in the top view. The real edge lies within [uncertainty] of each side. [holes] are
 * cut-outs the reading is sure of.
 */
@Serializable
internal data class ScannedOutline(
    val outer: List<PointUm>,
    val holes: List<List<PointUm>>,
    val uncertainty: Um,
    /** The base guard the audit asks for, on top of [uncertainty]. */
    val guard: Um,
)

/**
 * What a photo adds to the sizes being planned. With an [outline] the plan is made on the cloth as photographed. Without
 * one the typed rectangle is the cloth, and [avoid] is measured from its upper-left corner. The areas are already
 * grown by the doubt about where they are.
 */
@Serializable
internal data class PhotoCloth(val outline: ScannedOutline?, val avoid: List<PhotoArea>)

/** Why the cloth on screen cannot be confirmed yet. */
internal enum class ClothBlock { UNANSWERED, DAMAGE_NOT_PLACED, SCAN_OUTDATED }

internal fun ClothScan.block(input: TapeInput): ClothBlock? = when {
    // Scans saved before openings and outlines were kept would pass for a plain rectangle.
    grain != null && (origin == null || (basis == ScanBasis.AUDITED && outline == null)) -> ClothBlock.SCAN_OUTDATED
    skipped.any { it.answer == null } -> ClothBlock.UNANSWERED
    // Without a size from the photo nothing says where on the typed rectangle the damage lies.
    origin == null && input.flaw == null && skipped.any { it.blocks } -> ClothBlock.DAMAGE_NOT_PLACED
    else -> null
}

/** Null when the photo adds nothing to the typed rectangle, which is then planned exactly as a taped one. */
internal fun ClothScan.photoCloth(input: TapeInput): PhotoCloth? {
    val damage = skipped.filter { it.blocks }.map { it.area.grown(EDGE_UM, EDGE_UM) }
    if (outline != null && applyTo(input) == input) return PhotoCloth(outline, damage)
    val from = origin ?: return null
    val length = input.length.toLong() * 1_000
    val width = input.width.toLong() * 1_000
    // A corrected size moves an edge by as much as it differs, and nobody says which edge.
    val alongDoubt = abs(length - checkNotNull(grain) * 1_000L)
    val acrossDoubt = abs(width - checkNotNull(this.width) * 1_000L)
    // A typed rectangle has no outline to carry the cut-outs, so they are kept clear like damage.
    val cutOuts = outline?.let { read ->
        read.holes.map { it.bounds().grown(read.uncertainty.value, read.uncertainty.value) }
    }.orEmpty()
    val areas = (damage + cutOuts).mapNotNull { area ->
        val moved = area.grown(alongDoubt, acrossDoubt)
        val left = (moved.left.value - from.x.value).coerceAtLeast(0)
        val top = (moved.top.value - from.y.value).coerceAtLeast(0)
        val right = (moved.right.value - from.x.value).coerceAtMost(length)
        val bottom = (moved.bottom.value - from.y.value).coerceAtMost(width)
        if (left < right && top < bottom) PhotoArea(Um(left), Um(top), Um(right), Um(bottom)) else null
    }
    return if (areas.isEmpty()) null else PhotoCloth(null, areas)
}

private fun List<PointUm>.bounds() = PhotoArea(
    Um(minOf { it.x.value }), Um(minOf { it.y.value }), Um(maxOf { it.x.value }), Um(maxOf { it.y.value }),
)

/** A photographed cloth that can be planned on and marked, or the reason it cannot. */
internal sealed interface SquaredPhoto {
    class Ready(val outline: ScannedOutline, val cloth: SquaredCloth, val chalk: ChalkFrame) : SquaredPhoto
    data class Refused(val message: String, val cause: String) : SquaredPhoto
}

internal fun squarePhoto(shape: ClassicMatResult.Outline, guard: Um): SquaredPhoto {
    val edge = Um(EDGE_UM)
    fun simple(ring: List<ClassicMatPoint>) = simplifiedRing(PolygonUm(ring.map { it.um() }), edge, TRACE_TOLERANCE)
    val outer = simple(shape.outer) ?: return SquaredPhoto.Refused(SCAN_SQUARE, "No outline left")
    val holes = shape.holes.map { simple(it) ?: return SquaredPhoto.Refused(SCAN_SQUARE, "Unusable cut-out") }
    val outline = ScannedOutline(
        outer.ring.vertices, holes.map { it.ring.vertices }, outer.uncertainty.first(), guard,
    )
    // Every opening is tried as an obstacle now, so no answer can make the cloth unusable later.
    val all = shape.skipped.map { it.area().grown(EDGE_UM, EDGE_UM) }
    val cloth = when (val squaring = squareCloth(outline.measured(all))) {
        is ClothSquaring.Refused -> return SquaredPhoto.Refused(SCAN_SQUARE, squaring.reason)
        is ClothSquaring.Squared -> squaring.cloth
    }
    return when (val framing = chalkFrame(cloth)) {
        is ChalkFraming.Refused -> SquaredPhoto.Refused(SCAN_CHALK, framing.reason)
        is ChalkFraming.Ready -> SquaredPhoto.Ready(outline, cloth, framing.frame)
    }
}

/**
 * The top view is already seen as the plan is drawn, x along the grain and y down, so it needs no mirroring. A
 * [com.onelastcut.core.model.ClothRecord] is in the table frame, where y points the other way.
 */
internal fun ScannedOutline.measured(avoid: List<PhotoArea>): MeasuredCloth {
    fun read(ring: List<PointUm>) = MeasuredRing(PolygonUm(ring), List(ring.size) { uncertainty })
    return MeasuredCloth(read(outer), holes.map(::read), emptyList(), ALONG_ROWS, avoid.map { it.known() })
}

internal fun PhotoArea.known() = MeasuredRing(ring(), List(4) { Um(0) })

/** The size a tape would give: the rectangle in the outline before any doubt is taken off. */
internal fun nominalRectangle(shape: ClassicMatResult.Outline, cloth: SquaredCloth): PhotoArea {
    rectangularBounds(shape.copy(holes = emptyList()))?.let { box ->
        return PhotoArea(box[0].x.um(), box[0].y.um(), box[2].x.um(), box[2].y.um())
    }
    val outer = cloth.measured.outline.ring
    val certain = MeasuredRing(outer, List(outer.vertices.size) { Um(0) })
    val exact = MeasuredCloth(certain, emptyList(), emptyList(), ALONG_ROWS)
    return ((squareCloth(exact) as? ClothSquaring.Squared)?.cloth ?: cloth).planArea()
}

/** The squared rectangle where it lies in the top view. Its sides run with the view's axes, as the grain does. */
internal fun SquaredCloth.planArea(): PhotoArea {
    val from = frame.toMeasured(PointUm(Um(0), Um(0)))
    val to = frame.toMeasured(PointUm(inner.width, inner.height))
    return PhotoArea(from.x, from.y, to.x, to.y)
}

internal fun SkippedRegion.area() = PhotoArea(topLeft.um().x, topLeft.um().y, bottomRight.um().x, bottomRight.um().y)

/** [place] takes top-view millimetres to a fraction of the photo, or null when a corner falls outside it. */
internal fun ClassicMatResult.Outline.gaps(place: (List<ScanPoint>) -> List<ImageFraction>?): List<ScanGap> =
    skipped.map { region ->
        val (a, b) = region.topLeft to region.bottomRight
        val box = listOf(a.x to a.y, b.x to a.y, b.x to b.y, a.x to b.y).map { (x, y) -> ScanPoint(x.value, y.value) }
        ScanGap(place(box).orEmpty(), region.area(), region.kind == SkippedKind.CLOSED_GAP)
    }

private fun ClassicMatPoint.um() = PointUm(x.um(), y.um())

internal fun ScanPoint.um() = PointUm(x.um(), y.um())

private fun Mm.um() = value.um()

private fun Double.um() = Um((this * 1_000).roundToLong())

private val EDGE_UM = (CLASSIC_EDGE_UNCERTAINTY.value * 1_000).roundToLong()

/** One raster pixel, which is as fine as the trace itself. */
private val TRACE_TOLERANCE = Um(500)

/** The tailor lays the grain along the marker rows. The photo cannot tell. */
private val ALONG_ROWS = VecUm(Um(1), Um(0))

/** More openings than anyone will look at one by one. */
internal const val MAX_GAPS = 24
