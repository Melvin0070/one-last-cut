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
internal enum class ClothBlock { UNANSWERED, DAMAGE_NOT_PLACED, BOX_NOT_CONFIRMED, SIZE_DIFFERS, SCAN_OUTDATED }

/** True while the sizes are still the photo's own, so what it says about places on the cloth holds. */
private fun ClothScan.placedOn(input: TapeInput) = origin != null && applyTo(input) == input

private val ClothScan.damaged get() = skipped.any { it.blocks }

/** Damage that only the tailor's own box can place, because the size is not the photo's. */
internal fun ClothScan.needsBox(input: TapeInput) = damaged && !placedOn(input)

internal fun ClothScan.block(input: TapeInput): ClothBlock? = when {
    // Scans saved before openings and outlines were kept would pass for a plain rectangle.
    grain != null && (origin == null || (basis == ScanBasis.AUDITED && outline == null)) -> ClothBlock.SCAN_OUTDATED
    // A typed rectangle can reach over a missing corner that the outline shows.
    outline != null && !placedOn(input) -> ClothBlock.SIZE_DIFFERS
    skipped.any { it.answer == null } -> ClothBlock.UNANSWERED
    needsBox(input) && input.flaw == null -> ClothBlock.DAMAGE_NOT_PLACED
    else -> null
}

/** [block], and the tailor's word that the box covers every damaged opening. A changed box has to be confirmed again. */
internal fun ClothScan.hold(input: TapeInput): ClothBlock? =
    block(input) ?: ClothBlock.BOX_NOT_CONFIRMED.takeIf { needsBox(input) && boxed != input.flaw }

/** Why an order past the cloth step may not go on, whichever version of the app saved it. */
internal fun LiveTicket.hold(): ClothBlock? {
    if (scan == null || step == LiveStep.DONE) return null
    return scan.hold(input)
        ?: ClothBlock.SCAN_OUTDATED.takeIf { step > LiveStep.CLOTH && input.photo != scan.photoCloth(input) }
}

/**
 * Null when the photo adds nothing to the typed rectangle, which is then planned as a taped one. Once a size is
 * corrected the photo no longer says how far its damage is from the real edges, so none of it is carried over.
 */
internal fun ClothScan.photoCloth(input: TapeInput): PhotoCloth? {
    if (!placedOn(input)) return null
    val reach = edge?.value ?: EDGE_UM
    val damage = skipped.filter { it.blocks }.map { it.area.grown(reach, reach) }
    if (outline != null) return PhotoCloth(outline, damage)
    val from = checkNotNull(origin)
    val length = input.length.toLong() * 1_000
    val width = input.width.toLong() * 1_000
    // The tailor measures from the real edge. That is up to the inset outside the rectangle, give or take the edge,
    // and the rectangle was already drawn in by what the edge is worse than the classic one.
    val outside = MAX_INSET_MM * 1_000L + Um(reach).beyondClassic() + reach
    val areas = damage.mapNotNull { area ->
        val left = (area.left.value - from.x.value - EDGE_UM).coerceAtLeast(0)
        val top = (area.top.value - from.y.value - EDGE_UM).coerceAtLeast(0)
        val right = (area.right.value - from.x.value + outside).coerceAtMost(length)
        val bottom = (area.bottom.value - from.y.value + outside).coerceAtMost(width)
        if (left < right && top < bottom) PhotoArea(Um(left), Um(top), Um(right), Um(bottom)) else null
    }
    return if (areas.isEmpty()) null else PhotoCloth(null, areas)
}

/** A photographed cloth that can be planned on and marked, or the reason it cannot. */
internal sealed interface SquaredPhoto {
    class Ready(val outline: ScannedOutline, val cloth: SquaredCloth, val chalk: ChalkFrame) : SquaredPhoto
    data class Refused(val message: String, val cause: String) : SquaredPhoto
}

internal fun squarePhoto(shape: ClassicMatResult.Outline, guard: Um, edge: Um = Um(EDGE_UM)): SquaredPhoto {
    fun simple(ring: List<ClassicMatPoint>) = simplifiedRing(PolygonUm(ring.map { it.um() }), edge, TRACE_TOLERANCE)
    val outer = simple(shape.outer) ?: return SquaredPhoto.Refused(SCAN_SQUARE, "No outline left")
    val holes = shape.holes.map { simple(it) ?: return SquaredPhoto.Refused(SCAN_SQUARE, "Unusable cut-out") }
    val outline = ScannedOutline(
        outer.ring.vertices, holes.map { it.ring.vertices }, outer.uncertainty.first(), guard,
    )
    // Every opening is tried as an obstacle now, so no answer can make the cloth unusable later.
    val all = shape.skipped.map { it.area().grown(edge.value, edge.value) }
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

/** How much less well an edge is known than the classic reading knows it. */
internal fun Um.beyondClassic() = maxOf(0L, value - EDGE_UM)

/** The outline with few enough points to save and draw. Empty when it cannot be placed on the photo. */
internal fun ClassicMatResult.Outline.trace(
    edge: Um,
    place: (List<ScanPoint>) -> List<ImageFraction>?,
): List<ImageFraction> {
    val ring = simplifiedRing(PolygonUm(outer.map { it.um() }), edge, DRAWN_TOLERANCE)?.ring?.vertices.orEmpty()
    return place(ring.map { ScanPoint(it.x.value / 1e3, it.y.value / 1e3) }).orEmpty()
}

private val EDGE_UM = (CLASSIC_EDGE_UNCERTAINTY.value * 1_000).roundToLong()

/** One raster pixel, which is as fine as the trace itself. */
private val TRACE_TOLERANCE = Um(500)

/** Under a pixel on the photo as shown. */
private val DRAWN_TOLERANCE = Um(1_500)

/** The tailor lays the grain along the marker rows. The photo cannot tell. */
private val ALONG_ROWS = VecUm(Um(1), Um(0))

/** More openings than anyone will look at one by one. */
internal const val MAX_GAPS = 24
