package com.onelastcut.core.drafting

import com.onelastcut.core.geometry.OffsetResult
import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.TransformResult
import com.onelastcut.core.geometry.TransformUm
import com.onelastcut.core.geometry.coversWithClearance
import com.onelastcut.core.geometry.isSeparatedFrom
import com.onelastcut.core.geometry.offset
import com.onelastcut.core.model.Axis
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.Layout
import com.onelastcut.core.model.LineUm
import com.onelastcut.core.model.MarkingPlan
import com.onelastcut.core.model.MarkingStep
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Piece
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Polygon
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.Reference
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
import kotlin.math.roundToLong

/** Caller-supplied approval of the physical references used to establish this problem's cloth frame. */
internal data class ApprovedFlatReferences(val selvedge: LineUm, val crossBorder: LineUm)

internal enum class FlatMarkingRefusal { NOT_VERIFIED, UNSUPPORTED, REFERENCES, GEOMETRY, OFF_TAPE }

internal sealed interface FlatMarkingResult {
    data class Ready(val plan: MarkingPlan) : FlatMarkingResult
    data class Refused(val reason: FlatMarkingRefusal) : FlatMarkingResult
}

private enum class FlatReplay { EXACT_RECTANGLE, SNAP_RECTANGLE, STRAIGHT_DRAFT }

/**
 * Renders an unchanged rectangle witness, not a solver or a replacement for GuidanceBuilder.
 * The caller supplies the original problem, its exact verified verdict, the corresponding drafts and the
 * approved physical pair of edges. This check cannot authenticate the source of those records.
 */
internal fun buildVerifiedFlatMarking(
    problem: Problem,
    verdict: Verdict,
    pieces: List<Piece>,
    references: ApprovedFlatReferences?,
): FlatMarkingResult = renderVerifiedFlatMarking(problem, verdict, pieces, references, FlatReplay.EXACT_RECTANGLE)

/** Re-checks supplied flat rectangle placements, including the exact clearance from raw flaws. */
internal fun replayFlatRectangles(
    problem: Problem,
    layout: Layout,
    pieces: List<Piece>,
    references: ApprovedFlatReferences,
    rawFlaws: List<PolygonUm>,
    flawClearance: Um,
): FlatMarkingResult = replayFlatMarking(
    problem, layout, pieces, references, FlatReplay.SNAP_RECTANGLE, pieces.flatMap { it.turns }.toSet(),
    rawFlaws, flawClearance,
)

internal fun renderVerifiedStraightMarking(
    problem: Problem,
    verdict: Verdict,
    draft: TemplateDrafter.StraightMarkingDraft,
    references: ApprovedFlatReferences?,
): FlatMarkingResult =
    renderVerifiedFlatMarking(problem, verdict, draft.pieces, references, FlatReplay.STRAIGHT_DRAFT)

private fun renderVerifiedFlatMarking(
    problem: Problem,
    verdict: Verdict,
    pieces: List<Piece>,
    references: ApprovedFlatReferences?,
    replay: FlatReplay,
): FlatMarkingResult {
    fun refuse(reason: FlatMarkingRefusal) = FlatMarkingResult.Refused(reason)
    if (verdict is Verdict.FitsWithJoin) return refuse(FlatMarkingRefusal.UNSUPPORTED)
    if (verdict !is Verdict.Fits || verdict.basis.proof != Proof.SAFE_LAYOUT || verdict.minClearance.value < 0) {
        return refuse(FlatMarkingRefusal.NOT_VERIFIED)
    }
    if (verdict.scheme != FoldScheme.FLAT) return refuse(FlatMarkingRefusal.UNSUPPORTED)
    if (problem.edgeGuard.maxByOrNull { it.value } != verdict.basis.guard ||
        problem.pieceGap != verdict.basis.pieceGap || problem.grid != verdict.basis.grid
    ) {
        return refuse(FlatMarkingRefusal.NOT_VERIFIED)
    }
    // Problem flaws have already been grown. A positive gap also forbids boundary-only contact.
    val flawGap = Um(if (replay == FlatReplay.STRAIGHT_DRAFT) 1 else 0)
    return replayFlatMarking(
        problem, verdict.layout, pieces, references, replay, verdict.basis.turns, problem.flaws, flawGap,
    )
}

private fun replayFlatMarking(
    problem: Problem,
    layout: Layout,
    pieces: List<Piece>,
    references: ApprovedFlatReferences?,
    replay: FlatReplay,
    allowedTurns: Set<Turn>,
    flawRings: List<PolygonUm>,
    flawGap: Um,
): FlatMarkingResult {
    fun refuse(reason: FlatMarkingRefusal) = FlatMarkingResult.Refused(reason)
    val straightDraft = replay == FlatReplay.STRAIGHT_DRAFT
    if (layout.foldLines.isNotEmpty() || layout.stripDepth != null ||
        layout.placements.any { it.layers != 1 || it.mirrored } ||
        pieces.any {
            it.foldEdge != null || it.mirrorOf != null || it.grain != Axis.Y || it.borderEdges.isNotEmpty() ||
                it.matchGroup != null
        } ||
        problem.pieces.any { it.fold != null || it.pairOf != null || it.borderEdges.isNotEmpty() } ||
        problem.links.isNotEmpty() || problem.bands.isNotEmpty() || problem.repeat != PrintRepeat.None
    ) {
        return refuse(FlatMarkingRefusal.UNSUPPORTED)
    }

    val drafted = pieces.associateBy { it.id }
    val solved = problem.pieces.associateBy { it.id }
    val placements = layout.placements
    if (placements.size !in 1..32 || placements.size != drafted.size || drafted.size != pieces.size ||
        solved.size != problem.pieces.size || solved.keys != drafted.keys ||
        placements.map { it.pieceId }.toSet() != drafted.keys
    ) {
        return refuse(FlatMarkingRefusal.GEOMETRY)
    }
    val cloth = PolygonRegionUm(problem.cloth, problem.holes)
    val flaws = flawRings.map { PolygonRegionUm(it) }
    if (problem.holes.size + flaws.size > 64 || (listOf(cloth) + flaws).any { !it.validMarkingRegion() }) {
        return refuse(FlatMarkingRefusal.GEOMETRY)
    }
    val referenceBounds = references?.extentOn(problem.cloth) ?: return refuse(FlatMarkingRefusal.REFERENCES)

    // The maximum edge guard gives a conservative check even when the original guards vary by segment.
    val guard = problem.edgeGuard.maxByOrNull { it.value }
    if (guard == null || problem.edgeGuard.any { it.value !in 0..COORDINATE_LIMIT } ||
        problem.edgeGuard.size != problem.cloth.vertices.size + problem.holes.sumOf { it.vertices.size } ||
        problem.pieceGap.value !in 0..COORDINATE_LIMIT || problem.grid.value !in 1..COORDINATE_LIMIT ||
        flawGap.value !in 0..COORDINATE_LIMIT
    ) {
        return refuse(FlatMarkingRefusal.NOT_VERIFIED)
    }
    if (replay != FlatReplay.EXACT_RECTANGLE &&
        (problem.pieceGap.value == 0L || problem.edgeGuard.any { it.value == 0L })
    ) {
        return refuse(FlatMarkingRefusal.UNSUPPORTED)
    }

    // The planning contract maps drafted +y to cloth +x before applying the solver's turn.
    val seamToSolver = TransformUm(Turn.DEG_270)
    val steps = MarkingSteps()
    steps.add(null, StepKind.REFERENCE, "mark.reference.flat_square", listOf(Reference.Border, Reference.Selvedge))
    val regions = mutableListOf<PolygonRegionUm>()
    val markedRegions = mutableListOf<PolygonRegionUm>()
    fun PolygonRegionUm.isSafeAgainst(others: List<PolygonRegionUm>): Boolean =
        cloth.coversWithClearance(this, guard) && flaws.all { it.isSeparatedFrom(this, flawGap) } &&
            others.all { it.isSeparatedFrom(this, problem.pieceGap) }

    for ((index, pose) in placements.withIndex()) {
        val draft = drafted.getValue(pose.pieceId)
        val packed = solved.getValue(pose.pieceId)
        val seam = draft.seamLine.exactRing() ?: return refuse(FlatMarkingRefusal.GEOMETRY)
        val cut = draft.cutLine.exactRing() ?: return refuse(FlatMarkingRefusal.GEOMETRY)
        if (!straightDraft && (!seam.isRectangle() || !cut.isRectangle())) return refuse(FlatMarkingRefusal.GEOMETRY)
        val expectedCut = cut.mapRing(seamToSolver) ?: return refuse(FlatMarkingRefusal.GEOMETRY)
        if (!packed.cutLine.vertices.sameCycle(expectedCut)) return refuse(FlatMarkingRefusal.GEOMETRY)
        val points = draft.draftPoints
        val byCoordinate = points.associateBy { it.at.exactUm() }
        if (points.size != seam.size || byCoordinate.keys != seam.toSet() ||
            points.map { it.id }.toSet().size != points.size ||
            points.any { it.id.isBlank() || it.textKey != "mark.corner" || it.edges.size != 2 }
        ) {
            return refuse(FlatMarkingRefusal.GEOMETRY)
        }
        if (pose.turn !in draft.turns || pose.turn !in packed.turns || pose.turn !in allowedTurns ||
            !pose.at.inRange()
        ) {
            return refuse(FlatMarkingRefusal.NOT_VERIFIED)
        }
        val transform = (
            seamToSolver.then(TransformUm(pose.turn, VecUm(pose.at.x, pose.at.y)))
                as? TransformResult.Success
            )?.value ?: return refuse(FlatMarkingRefusal.GEOMETRY)
        val cutRing = cut.mapRing(transform) ?: return refuse(FlatMarkingRefusal.GEOMETRY)
        val seamRing = seam.mapRing(transform) ?: return refuse(FlatMarkingRefusal.GEOMETRY)
        val region = PolygonRegionUm(PolygonUm(cutRing))
        if (!region.coversWithClearance(PolygonRegionUm(PolygonUm(seamRing)))) {
            return refuse(FlatMarkingRefusal.GEOMETRY)
        }
        if (!region.isSafeAgainst(regions)) return refuse(FlatMarkingRefusal.NOT_VERIFIED)
        regions += region

        val args = mapOf("piece" to SpokenArg.Count(index + 1), "name" to SpokenArg.Term(draft.name))
        val placedCut = cutRing.bounds()
        // Flaws block the cut but are not missing material along a tape path. Holes are.
        if (!cloth.coversWorkArea(placedCut, referenceBounds)) return refuse(FlatMarkingRefusal.REFERENCES)
        val anchor = placedCut.corners.first()
        val tapeReplay = FlatTape.from(anchor, seamRing, cutRing, replay) ?: return refuse(FlatMarkingRefusal.OFF_TAPE)
        val markedCut = tapeReplay.replay(tapeReplay.cut) ?: return refuse(FlatMarkingRefusal.GEOMETRY)
        val markedSeam = tapeReplay.replay(tapeReplay.seam) ?: return refuse(FlatMarkingRefusal.GEOMETRY)
        if (!cloth.coversWorkArea(markedCut.bounds(), referenceBounds)) return refuse(FlatMarkingRefusal.REFERENCES)
        val markedRegion = PolygonRegionUm(PolygonUm(markedCut))
        if (!markedRegion.coversWithClearance(PolygonRegionUm(PolygonUm(markedSeam)))) {
            return refuse(FlatMarkingRefusal.GEOMETRY)
        }
        if (!markedRegion.isSafeAgainst(markedRegions)) return refuse(FlatMarkingRefusal.NOT_VERIFIED)
        markedRegions += markedRegion
        if (straightDraft) {
            steps.polygon(draft.id, tapeReplay, args)
            continue
        }

        val placedSeam = seamRing.bounds()
        val allowance = listOf(
            placedSeam.left - placedCut.left, placedSeam.top - placedCut.top,
            placedCut.right - placedSeam.right, placedCut.bottom - placedSeam.bottom,
        )
        if (allowance.any { it < 0 }) return refuse(FlatMarkingRefusal.GEOMETRY)
        val transformedMarks = byCoordinate.mapKeys { (at, _) -> at?.map(transform) }
        val anchorTape = tapeReplay.anchor
        val pointTapes = placedSeam.corners.map { at ->
            tape(at.x.value - anchor.x.value, at.y.value - anchor.y.value) ?: return refuse(FlatMarkingRefusal.OFF_TAPE)
        }
        val allowanceTapes = tape(*allowance.toLongArray()) ?: return refuse(FlatMarkingRefusal.OFF_TAPE)
        steps.add(
            draft.id, StepKind.ANCHOR, "anchor.flat_border_selvedge", listOf(Reference.Border, Reference.Selvedge),
            anchorTape, args + axes(anchorTape),
        )
        val corners = placedSeam.corners.mapIndexed { i, at ->
            val mark = transformedMarks.getValue(at)
            steps.add(
                draft.id, StepKind.POINT, mark.textKey, List(2) { Reference.PieceCorner }, pointTapes[i],
                args + axes(pointTapes[i]) + ("point" to SpokenArg.Count(i + 1)),
            )
            Reference.Point(mark.id)
        }
        val sides = listOf(0 to 3, 0 to 1, 1 to 2, 3 to 2)
        for ((i, endpoints) in sides.withIndex()) {
            val (a, b) = endpoints
            val side = SIDES[i]
            steps.add(
                draft.id, StepKind.ALLOWANCE, "allowance.flat_rectangle.$side", listOf(corners[a]),
                listOf(allowanceTapes[i]),
                args + mapOf(
                    "fromPoint" to SpokenArg.Count(a + 1),
                    "toPoint" to SpokenArg.Count(b + 1), "offset" to SpokenArg.Distance(allowanceTapes[i]),
                ),
            )
        }
        steps.add(draft.id, StepKind.CUT, "cut.flat_rectangle", corners, args = args)
    }
    return FlatMarkingResult.Ready(MarkingPlan(null, steps.finish()))
}

private class FlatTape private constructor(
    val anchor: List<TapeDistance>,
    val seam: List<List<TapeDistance>>,
    val cut: List<List<TapeDistance>>,
) {
    fun replay(ring: List<List<TapeDistance>>): List<PointUm>? = ring.map { distances ->
        point(
            (anchor[0].count.toLong() + distances[0].count) * TAPE_EIGHTH_UM,
            (anchor[1].count.toLong() + distances[1].count) * TAPE_EIGHTH_UM,
        ).takeIf(PointUm::inRange) ?: return null
    }

    companion object {
        fun from(anchor: PointUm, seam: List<PointUm>, cut: List<PointUm>, replay: FlatReplay): FlatTape? {
            // Integer eighths have no exact half tie; relative offsets must never be rounded.
            fun nearest(value: Long) = (value + TAPE_EIGHTH_UM / 2) / TAPE_EIGHTH_UM * TAPE_EIGHTH_UM
            val x = anchor.x.value
            val y = anchor.y.value
            val (along, across) = if (replay == FlatReplay.EXACT_RECTANGLE) x to y else nearest(x) to nearest(y)
            val dx = along - x
            val dy = across - y
            if (replay == FlatReplay.SNAP_RECTANGLE && dx * dx + dy * dy > MAX_SHIFT_UM * MAX_SHIFT_UM) return null
            val anchorTape = tape(along, across) ?: return null
            fun offsets(ring: List<PointUm>): List<List<TapeDistance>>? = ring.map { at ->
                tape(at.x.value - x, at.y.value - y) ?: return null
            }
            return FlatTape(anchorTape, offsets(seam) ?: return null, offsets(cut) ?: return null)
        }
    }
}

private fun MarkingSteps.polygon(id: PieceId, tape: FlatTape, args: Map<String, SpokenArg>) {
    add(
        id, StepKind.ANCHOR, "anchor.flat_polygon_square", listOf(Reference.Border, Reference.Selvedge),
        tape.anchor, args + axes(tape.anchor),
    )
    val refs = (tape.seam + tape.cut).mapIndexed { index, distances ->
        val number = takePointNumber()
        val key = if (index < tape.seam.size) "mark.flat_polygon.seam_vertex" else "mark.flat_polygon.cut_vertex"
        add(
            id, StepKind.POINT, key, List(2) { Reference.PieceCorner }, distances,
            args + axes(distances) + ("point" to SpokenArg.Count(number)),
        )
        Reference.Point(number.toString())
    }
    val cutRefs = refs.drop(tape.seam.size)
    add(id, StepKind.REFERENCE, "mark.flat_polygon.close_seam", refs.take(tape.seam.size), args = args)
    add(id, StepKind.REFERENCE, "mark.flat_polygon.close_cut", cutRefs, args = args)
    add(id, StepKind.CUT, "cut.flat_polygon", cutRefs, args = args)
}

private fun PolygonRegionUm.coversWorkArea(cutBounds: Rectangle, referenceBounds: PointUm): Boolean {
    if (cutBounds.left < 0 || cutBounds.top < 0 || cutBounds.right > referenceBounds.x.value ||
        cutBounds.bottom > referenceBounds.y.value
    ) {
        return false
    }
    val workArea = PolygonRegionUm(PolygonUm(Rectangle(0, 0, cutBounds.right, cutBounds.bottom).corners))
    return coversWithClearance(workArea) && holes.all { PolygonRegionUm(it).isSeparatedFrom(workArea, Um(1)) }
}

private val SIDES = listOf("minus_along", "minus_across", "plus_along", "plus_across")
private const val COORDINATE_LIMIT = 100_000_000L
internal const val TAPE_EIGHTH_UM = 3175L
private const val MAX_SHIFT_UM = 2000L

private fun axes(distances: List<TapeDistance>) = mapOf(
    "along" to SpokenArg.Distance(distances[0]), "across" to SpokenArg.Distance(distances[1]),
)

private class MarkingSteps {
    private val all = mutableListOf<MarkingStep>()
    private var nextPoint = 1

    fun takePointNumber() = nextPoint++

    fun finish(): List<MarkingStep> {
        val (cuts, marks) = all.partition { it.kind == StepKind.CUT }
        return (marks + cuts).mapIndexed { index, step -> step.copy(index = index) }
    }

    fun add(
        id: PieceId?,
        kind: StepKind,
        key: String,
        from: List<Reference> = emptyList(),
        distances: List<TapeDistance> = emptyList(),
        args: Map<String, SpokenArg> = emptyMap(),
    ) {
        all += MarkingStep(all.size, id, kind, from, distances, SpokenText(key, args))
    }
}

private fun tape(vararg values: Long): List<TapeDistance>? = values.map { value ->
    if (value < 0 || value % TAPE_EIGHTH_UM != 0L || value / TAPE_EIGHTH_UM > Int.MAX_VALUE) return null
    TapeDistance((value / TAPE_EIGHTH_UM).toInt(), TapeUnit.EIGHTH_INCH)
}

private fun ApprovedFlatReferences.extentOn(cloth: PolygonUm): PointUm? {
    val origin = PointUm(Um(0), Um(0))
    fun LineUm.otherEnd() = when (origin) {
        from -> to
        to -> from
        else -> null
    }
    val along = selvedge.otherEnd() ?: return null
    val across = crossBorder.otherEnd() ?: return null
    if (along.x.value <= 0 || along.y.value != 0L || across.x.value != 0L || across.y.value <= 0) return null
    val vertices = cloth.vertices
    fun hasSide(end: PointUm) = vertices.indices.count { i ->
        val a = vertices[i]
        val b = vertices[(i + 1) % vertices.size]
        (a == origin && b == end) || (b == origin && a == end)
    } == 1
    return PointUm(along.x, across.y).takeIf { hasSide(along) && hasSide(across) }
}

private data class Rectangle(val left: Long, val top: Long, val right: Long, val bottom: Long) {
    val corners get() = listOf(point(left, top), point(right, top), point(right, bottom), point(left, bottom))
}

private fun Polygon.exactRing(): List<PointUm>? {
    if (vertices.size !in 3..128) return null
    val ring = vertices.map { it.exactUm() ?: return null }
    return ring.takeIf { it.toSet().size == it.size && PolygonRegionUm(PolygonUm(it)).validMarkingRegion() }
}

private fun List<PointUm>.mapRing(transform: TransformUm): List<PointUm>? =
    map { it.map(transform)?.takeIf(PointUm::inRange) ?: return null }

internal fun List<PointUm>.sameCycle(expected: List<PointUm>): Boolean {
    if (size != expected.size) return false
    val start = indexOf(expected.first())
    if (start < 0) return false
    return listOf(1, -1).any { direction ->
        expected.indices.all { this[(start + direction * it + size) % size] == expected[it] }
    }
}

private fun List<PointUm>.bounds() = Rectangle(
    minOf { it.x.value }, minOf { it.y.value }, maxOf { it.x.value }, maxOf { it.y.value },
)

private fun List<PointUm>.isRectangle(): Boolean {
    if (size != 4 || toSet() != bounds().corners.toSet()) return false
    return indices.all { i ->
        val a = this[i]
        val b = this[(i + 1) % size]
        a.x == b.x || a.y == b.y
    }
}

private fun PolygonRegionUm.validMarkingRegion() = (listOf(outer) + holes).all { ring ->
    ring.vertices.size in 3..128 && ring.vertices.all { it.inRange() }
} && offset(Um(0)) is OffsetResult.Offset

private fun point(x: Long, y: Long) = PointUm(Um(x), Um(y))

private fun PointUm.inRange() =
    x.value in -COORDINATE_LIMIT..COORDINATE_LIMIT && y.value in -COORDINATE_LIMIT..COORDINATE_LIMIT

internal fun PointUm.map(transform: TransformUm) = (transform.apply(this) as? TransformResult.Success)?.value

internal fun PointMm.exactUm(): PointUm? {
    fun Mm.component(): Long? {
        val um = value * 1000.0
        if (!um.isFinite() || um !in -COORDINATE_LIMIT.toDouble()..COORDINATE_LIMIT.toDouble()) return null
        val whole = um.roundToLong()
        // Accept only Double representation noise from converting an integer micrometre to Mm.
        return whole.takeIf { abs(um - it) <= Math.ulp(um) }
    }
    return point(x.component() ?: return null, y.component() ?: return null)
}
