package com.onelastcut.core.drafting

import com.onelastcut.core.geometry.OffsetResult
import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.TransformResult
import com.onelastcut.core.geometry.TransformUm
import com.onelastcut.core.geometry.coversWithClearance
import com.onelastcut.core.geometry.isSeparatedFrom
import com.onelastcut.core.geometry.offsetEdges
import com.onelastcut.core.model.AllowanceClass
import com.onelastcut.core.model.Axis
import com.onelastcut.core.model.DraftPoint
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.MarkingPlan
import com.onelastcut.core.model.MarkingStep
import com.onelastcut.core.model.Piece
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.Placement
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.Reference
import com.onelastcut.core.model.SolvePiece
import com.onelastcut.core.model.SpokenArg
import com.onelastcut.core.model.SpokenText
import com.onelastcut.core.model.StepKind
import com.onelastcut.core.model.TapeDistance
import com.onelastcut.core.model.TapeUnit
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VecUm
import com.onelastcut.core.model.Verdict
import kotlin.math.abs

/**
 * A tape distance is never further than this from the distance it was rounded from. An eighth is 3175 µm, an odd number, so there is
 * no tie and the nearest eighth is at most 1587 µm away.
 */
const val TAPE_ROUNDING_LIMIT_UM = (TAPE_EIGHTH_UM - 1) / 2

/**
 * How far a whole piece may slide, unchanged in shape, before its marks are rounded. Solved layouts sit so close to the
 * guard that rounding alone would nearly always breach it. The same 2 mm limit applies in [FlatGuidanceBuilder].
 */
const val TAPE_SLIDE_LIMIT_UM = 2_000L

/**
 * One chalk mark in the cloth frame: where the [approved] layout has it, where it is after its piece has [slid], and
 * where the tape distances, rounded from there, put it.
 */
data class TapeMark(val step: Int, val approved: PointUm, val slid: PointUm, val marked: PointUm)

sealed interface TapeGuideResult {
    /**
     * [plan] has the steps of each piece together: its marks, then its lines. In a mark's step, `from` and `distances`
     * are the cross edge (distance along the grain) and then the edge along the grain. [markedCuts] holds the cutting
     * outline that each piece's rounded marks lead to; these outlines, not just the approved ones, passed the exact
     * guard and gap check.
     */
    data class Ready(
        val plan: MarkingPlan,
        val marks: List<TapeMark>,
        val markedCuts: Map<PieceId, PolygonUm>,
    ) : TapeGuideResult

    /** `NOT_VERIFIED` includes a layout so tight that every allowed slide and rounding could breach the guard or gap. */
    data class Refused(val reason: GuidanceRefusal) : TapeGuideResult
}

internal class TapeShape(val piece: Piece, val fold: String?, val edgeClasses: Map<String, AllowanceClass>)

private class RingPoint(val id: String, val at: PointUm, val edges: Set<String>)

/** `edges[i]` runs from vertex `i` to the next one. */
private class SeamRing(val points: List<RingPoint>, val edges: List<String>)

/** [exact] is after the piece's [slide]. */
private class Mark(val term: String, val exact: PointUm, val slide: VecUm, val along: Int, val across: Int) {
    val approved get() = PointUm(Um(exact.x.value - slide.dx.value), Um(exact.y.value - slide.dy.value))
    val marked get() = PointUm(Um(along * TAPE_EIGHTH_UM), Um(across * TAPE_EIGHTH_UM))
}

private class MarkedPiece(
    val shape: TapeShape,
    val id: PieceId,
    val name: String,
    val axis: Long,
    val marks: List<Mark>,
    val cut: PolygonUm,
)

internal fun buildTapeGuide(
    shapes: List<TapeShape>,
    widths: Map<AllowanceClass, Um>,
    problem: Problem,
    fit: Verdict.Fits,
): TapeGuideResult {
    fun refuse(reason: GuidanceRefusal) = TapeGuideResult.Refused(reason)
    val layout = fit.layout
    val guard = problem.edgeGuard.maxByOrNull { it.value }
    if (fit.scheme != FoldScheme.FLAT || layout.foldLines.isNotEmpty() || layout.stripDepth != null ||
        layout.placements.any { it.mirrored || it.layers != 1 } || problem.holes.isNotEmpty() ||
        problem.bands.isNotEmpty() || problem.links.isNotEmpty() || problem.repeat != PrintRepeat.None
    ) {
        return refuse(GuidanceRefusal.UNSUPPORTED)
    }
    if (guard == null || guard.value <= 0 || problem.pieceGap.value <= 0 || fit.basis.proof != Proof.SAFE_LAYOUT ||
        fit.basis.guard != guard || fit.basis.pieceGap != problem.pieceGap || fit.basis.grid != problem.grid
    ) {
        return refuse(GuidanceRefusal.NOT_VERIFIED)
    }
    if (!problem.cloth.isSquareAtOrigin()) return refuse(GuidanceRefusal.REFERENCES)
    if (widths.values.any { it.value < 0 || it.value % TAPE_EIGHTH_UM != 0L }) return refuse(GuidanceRefusal.OFF_TAPE)
    val solved = problem.pieces.associateBy { it.id }
    val poses = layout.placements.associateBy { it.pieceId }
    if (poses.size != layout.placements.size || solved.size != problem.pieces.size ||
        shapes.map { it.piece.id }.toSet() != solved.keys || poses.keys != solved.keys
    ) {
        return refuse(GuidanceRefusal.GEOMETRY)
    }
    if (solved.values.any { it.pairOf != null && poses[it.pairOf]?.turn != poses.getValue(it.id).turn }) {
        return refuse(GuidanceRefusal.NOT_VERIFIED)
    }

    val site = Site(problem, guard)
    val approved = mutableListOf<PolygonUm>()
    val slides = mutableListOf<List<Lazy<MarkedPiece?>>>()
    for (shape in shapes) {
        val solve = solved.getValue(shape.piece.id)
        val pose = poses.getValue(shape.piece.id)
        if (pose.turn !in solve.turns || pose.turn !in shape.piece.turns) return refuse(GuidanceRefusal.NOT_VERIFIED)
        if (!shape.matches(solve)) return refuse(GuidanceRefusal.GEOMETRY)
        val placed = (pose.moveBy(NO_SLIDE).apply(solve.cutLine) as? TransformResult.Success)?.value
            ?: return refuse(GuidanceRefusal.GEOMETRY)
        if (!site.clears(placed, approved)) return refuse(GuidanceRefusal.NOT_VERIFIED)
        approved += placed
        if (shape.mark(pose, NO_SLIDE, widths) == null) return refuse(GuidanceRefusal.GEOMETRY)
        slides += SLIDES.map { slide -> lazy { shape.mark(pose, slide, widths)?.takeIf { site.holds(it.cut) } } }
    }
    val pieces = site.choose(slides) ?: return refuse(GuidanceRefusal.NOT_VERIFIED)

    val steps = mutableListOf<MarkingStep>()
    val marks = mutableListOf<TapeMark>()
    // Left to right along the cloth, so the tape and the tailor move one way.
    for (piece in pieces.sortedWith(compareBy({ it.marks.first().along }, { it.axis }))) {
        for ((index, mark) in piece.marks.withIndex()) {
            marks += TapeMark(steps.size, mark.approved, mark.exact, mark.marked)
            steps += piece.markStep(steps.size, index + 1, mark)
        }
        for ((kind, text) in piece.lines(widths)) {
            steps += MarkingStep(steps.size, piece.id, kind, emptyList(), emptyList(), text)
        }
    }
    return TapeGuideResult.Ready(MarkingPlan(null, steps), marks, pieces.associate { it.id to it.cut })
}

/** Exact checks against one cloth, with the guard and the gap in full. */
private class Site(private val problem: Problem, private val guard: Um) {
    private val cloth = PolygonRegionUm(problem.cloth)
    private val flaws = problem.flaws.map { PolygonRegionUm(it) }
    private var tries = 0

    fun holds(cut: PolygonUm): Boolean {
        // The cloth is a rectangle at the origin, so a cut whose box is too near an edge needs no exact check.
        if (cut.vertices.any { minOf(it.x.value, it.y.value) < guard.value }) return false
        val region = PolygonRegionUm(cut)
        return cloth.coversWithClearance(region, guard) && flaws.all { it.isSeparatedFrom(region) }
    }

    private fun apart(a: PolygonUm, b: PolygonUm): Boolean {
        // Boxes a gap apart already prove it; the exact polygon check is slow on a phone.
        fun List<Long>.clearOf(other: List<Long>) = min() - other.max() >= problem.pieceGap.value
        val (ax, ay) = a.vertices.map { it.x.value } to a.vertices.map { it.y.value }
        val (bx, by) = b.vertices.map { it.x.value } to b.vertices.map { it.y.value }
        return ax.clearOf(bx) || bx.clearOf(ax) || ay.clearOf(by) || by.clearOf(ay) ||
            PolygonRegionUm(a).isSeparatedFrom(PolygonRegionUm(b), problem.pieceGap)
    }

    fun clears(cut: PolygonUm, others: List<PolygonUm>) = holds(cut) && others.all { apart(it, cut) }

    /** The first slide of each piece, nearest first, whose marked cuts all keep the gap. Running out is a refusal. */
    fun choose(slides: List<List<Lazy<MarkedPiece?>>>, chosen: List<MarkedPiece> = emptyList()): List<MarkedPiece>? {
        val options = slides.getOrNull(chosen.size) ?: return chosen
        for (option in options) {
            if (tries++ >= MAX_TRIES) return null
            val piece = option.value ?: continue
            if (chosen.all { apart(it.cut, piece.cut) }) choose(slides, chosen + piece)?.let { return it }
        }
        return null
    }
}

private fun Placement.moveBy(slide: VecUm) =
    TransformUm(turn, VecUm(Um(at.x.value + slide.dx.value), Um(at.y.value + slide.dy.value)))

/** The layout must place this very draft: the same cut, or the same half opened about its fold. */
private fun TapeShape.matches(solve: SolvePiece): Boolean {
    if (piece.grain != Axis.Y || solve.fold != null || solve.borderEdges.isNotEmpty()) return false
    val cut = piece.cutLine.vertices.map { it.exactUm()?.map(SEAM_TO_SOLVER) ?: return false }
    val packed = solve.cutLine.vertices
    if (fold == null) return packed.sameCycle(cut)
    val whole = (cut + cut.map { PointUm(it.x, Um(-it.y.value)) }).toSet()
    return whole.containsAll(packed) && (whole - packed.toSet()).all { it.y.value == 0L }
}

private fun PointUm.acrossFold() = PointUm(Um(-x.value), y)

private fun TapeShape.mark(pose: Placement, slide: VecUm, widths: Map<AllowanceClass, Um>): MarkedPiece? {
    val move = (SEAM_TO_SOLVER.then(pose.moveBy(slide)) as? TransformResult.Success)?.value ?: return null
    val ring = seamRing() ?: return null
    val placed = ring.points.map { it.at.map(move) ?: return null }
    val centre = if (fold == null) ring.points.firstOrNull { it.id == "CT" }?.at else PointUm(Um(0), Um(0))
    val axis = centre?.map(move)?.y?.value ?: return null

    fun marked(id: String, at: PointUm): Mark? = POINT_TERMS[id]?.let { term ->
        Mark(term, at, slide, nearestEighth(at.x) ?: return null, nearestEighth(at.y) ?: return null)
    }
    val onRing = (ring.keyIndices() ?: return null).map { (index, id) ->
        index to (marked(id, placed[index]) ?: return null)
    }
    // The centre of an open dart is midway between its two marks, so it is not a step of its own.
    val darts = piece.draftPoints.filter { it.isDart() && it.textKey != "mark.dart_centre" }.flatMap { dart ->
        val at = dart.at.exactUm() ?: return null
        val both = if (fold == null) listOf(at) else listOf(at, at.acrossFold())
        both.map { marked(dart.id, it.map(move) ?: return null) ?: return null }
    }

    val seam = PolygonRegionUm(PolygonUm(displaced(placed, onRing)))
    val offset = seam.offsetEdges(ring.edges.map { widths.getValue(edgeClasses.getValue(it)) }) as? OffsetResult.Offset
        ?: return null
    val cut = offset.regions.singleOrNull()?.takeIf { it.holes.isEmpty() }?.outer ?: return null
    val ordered = (onRing.map { it.second } + darts).sortedWith(compareBy({ it.along }, { it.across }))
    val name = if (piece.name == "sleeve") SLEEVE_TERMS[piece.id.value] ?: return null else piece.name
    return MarkedPiece(this, piece.id, name, axis, ordered, cut)
}

/** The whole stitching line in the seam frame. A half is opened about its fold. */
private fun TapeShape.seamRing(): SeamRing? {
    val half = piece.draftPoints.filterNot { it.isDart() }.map {
        if (it.edges.isEmpty()) return null
        RingPoint(it.id, it.at.exactUm() ?: return null, it.edges)
    }
    fun edgeBetween(a: RingPoint, b: RingPoint) = (a.edges intersect b.edges).singleOrNull()
    if (fold == null) {
        val edges = half.indices.map { edgeBetween(half[it], half[(it + 1) % half.size]) ?: return null }
        return SeamRing(half, edges)
    }
    // The drafter starts the half at one end of the fold and finishes it at the other.
    if (half.size < 3 || fold !in half.first().edges || fold !in half.last().edges) return null
    val run = half.zipWithNext { a, b -> edgeBetween(a, b) ?: return null }
    val other = half.drop(1).dropLast(1).map { RingPoint(it.id, it.at.acrossFold(), it.edges) }
    return SeamRing(half + other.asReversed(), run + run.asReversed())
}

private fun DraftPoint.isDart() = textKey.startsWith("mark.dart_")

/** Named corners, plus the deepest point of each curved stretch between two of them. */
private fun SeamRing.keyIndices(): List<Pair<Int, String>>? {
    val named = points.indices.filter { ':' !in points[it].id }
    if (named.size < 3) return null
    return named.flatMapIndexed { i, start ->
        val end = named[(i + 1) % named.size]
        val between = generateSequence((start + 1) % points.size) { (it + 1) % points.size }.takeWhile { it != end }
        val a = points[start].at
        val b = points[end].at
        val guide = between.maxByOrNull { index ->
            val at = points[index].at
            abs((b.x.value - a.x.value) * (at.y.value - a.y.value) - (b.y.value - a.y.value) * (at.x.value - a.x.value))
        }
        listOfNotNull(start to points[start].id, guide?.let { it to "guide:${edges[start]}" })
    }
}

/**
 * The line a tailor draws through rounded marks. Between two marks the curve keeps its drafted shape and takes up
 * their two rounding errors in proportion, so no point of it moves further than [TAPE_ROUNDING_LIMIT_UM] on either axis.
 */
private fun displaced(placed: List<PointUm>, marks: List<Pair<Int, Mark>>): List<PointUm> {
    val result = placed.toMutableList()
    for ((i, start) in marks.withIndex()) {
        val end = marks[(i + 1) % marks.size]
        val span = (end.first - start.first + placed.size) % placed.size
        val from = start.second
        val to = end.second
        for (offset in 0 until span) {
            fun shift(a: Long, b: Long) = (a * (span - offset) + b * offset) / span
            val index = (start.first + offset) % placed.size
            val at = placed[index]
            result[index] = PointUm(
                Um(at.x.value + shift(from.marked.x.value - from.exact.x.value, to.marked.x.value - to.exact.x.value)),
                Um(at.y.value + shift(from.marked.y.value - from.exact.y.value, to.marked.y.value - to.exact.y.value)),
            )
        }
    }
    return result
}

private fun MarkedPiece.markStep(index: Int, number: Int, mark: Mark): MarkingStep {
    val along = TapeDistance(mark.along, TapeUnit.EIGHTH_INCH)
    val across = TapeDistance(mark.across, TapeUnit.EIGHTH_INCH)
    val key = when {
        mark.exact.y.value < axis -> "tape.mark.upper"
        mark.exact.y.value > axis -> "tape.mark.lower"
        else -> "tape.mark.centre"
    }
    val args = mapOf(
        "name" to SpokenArg.Term(name), "mark" to SpokenArg.Term(mark.term), "point" to SpokenArg.Count(number),
        "along" to SpokenArg.Distance(along), "across" to SpokenArg.Distance(across),
    )
    val kind = if (mark.term.startsWith("point.dart")) StepKind.DART else StepKind.POINT
    // The model has no word for a plain cut end: Border is the cross edge here, Selvedge the edge along the grain.
    return MarkingStep(
        index, id, kind, listOf(Reference.Border, Reference.Selvedge), listOf(along, across), SpokenText(key, args),
    )
}

private fun MarkedPiece.lines(widths: Map<AllowanceClass, Um>): List<Pair<StepKind, SpokenText>> = buildList {
    val named = mapOf<String, SpokenArg>("name" to SpokenArg.Term(name))
    val terms = marks.map { it.term }.toSet()
    for (curve in listOf("neck", "armhole", "cap")) {
        if ("point.${curve}_guide" in terms) add(StepKind.CURVE to SpokenText("tape.join.$curve", named))
    }
    if ("point.dart_tip" in terms) {
        add(StepKind.DART to SpokenText("tape.join.dart", named))
    } else if ("point.dart_inner" in terms) {
        add(StepKind.DART to SpokenText("tape.join.dart_open", named))
    }
    add(StepKind.REFERENCE to SpokenText("tape.join.straight", named))
    val classes = shape.edgeClasses.values.distinct().filter { widths.getValue(it).value > 0 }
    for ((width, group) in classes.groupBy { widths.getValue(it).value }.toSortedMap()) {
        val edges = group.mapIndexed { i, it -> "edge${i + 1}" to SpokenArg.Term("edge.${it.name.lowercase()}") }
        val offset = SpokenArg.Distance(TapeDistance((width / TAPE_EIGHTH_UM).toInt(), TapeUnit.EIGHTH_INCH))
        add(StepKind.ALLOWANCE to SpokenText("tape.allowance", named + edges + ("offset" to offset)))
    }
}

private fun nearestEighth(value: Um): Int? =
    if (value.value < 0) null else ((value.value + TAPE_EIGHTH_UM / 2) / TAPE_EIGHTH_UM).toInt()

private fun PolygonUm.isSquareAtOrigin(): Boolean {
    val right = vertices.maxOfOrNull { it.x.value } ?: return false
    val bottom = vertices.maxOf { it.y.value }
    fun at(x: Long, y: Long) = PointUm(Um(x), Um(y))
    val expected = listOf(at(0, 0), at(right, 0), at(right, bottom), at(0, bottom))
    return right > 0 && bottom > 0 && vertices.sameCycle(expected)
}

private val NO_SLIDE = VecUm(Um(0), Um(0))
private const val SLIDE_STEP_UM = 250L
private const val MAX_TRIES = 2_000

/** No slide first, then every half millimetre, then the steps between, shortest first. */
private val SLIDES: List<VecUm> = run {
    val reach = TAPE_SLIDE_LIMIT_UM / SLIDE_STEP_UM
    val steps = (-reach..reach).flatMap { x -> (-reach..reach).map { y -> x to y } }
    steps.filter { (x, y) -> x * x + y * y <= reach * reach }
        .sortedWith(
            compareBy({ (x, y) ->
                x % 2 != 0L || y % 2 != 0L
            }, { (x, y) -> x * x + y * y }, { it.first }, { it.second }),
        )
        .map { (x, y) -> VecUm(Um(x * SLIDE_STEP_UM), Um(y * SLIDE_STEP_UM)) }
}

private val SEAM_TO_SOLVER = TransformUm(Turn.DEG_270)

private val SLEEVE_TERMS = mapOf("sleeve" to "sleeve_left", "sleeve_r" to "sleeve_right")

/** The bundled blouse's own point ids. An id missing here refuses the guide rather than naming a point wrongly. */
private val POINT_TERMS = mapOf(
    "CBN" to "point.centre_neck", "CFN" to "point.centre_neck", "NP" to "point.neck", "SP" to "point.shoulder",
    "CP" to "point.underarm", "WP" to "point.waist_side", "CBW" to "point.centre_waist", "CFW" to "point.centre_waist",
    "UL" to "point.underarm", "UR" to "point.underarm", "CT" to "point.cap_top",
    "HL" to "point.hem_corner", "HR" to "point.hem_corner",
    "dart_0_l" to "point.dart_inner", "dart_0_r" to "point.dart_outer", "dart_0_apex" to "point.dart_tip",
    "dart:waist:left" to "point.dart_inner", "dart:waist:right" to "point.dart_outer",
    "guide:neck" to "point.neck_guide", "guide:armhole" to "point.armhole_guide", "guide:cap" to "point.cap_guide",
)
