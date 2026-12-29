package com.onelastcut.core.drafting

import com.onelastcut.core.geometry.OffsetResult
import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.coversWithClearance
import com.onelastcut.core.geometry.offsetEdges
import com.onelastcut.core.model.AllowanceClass
import com.onelastcut.core.model.Axis
import com.onelastcut.core.model.CurveMode
import com.onelastcut.core.model.DraftPoint
import com.onelastcut.core.model.DraftResult
import com.onelastcut.core.model.DraftWarning
import com.onelastcut.core.model.Drafter
import com.onelastcut.core.model.EdgeRef
import com.onelastcut.core.model.FieldError
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Nudge
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.Piece
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Polygon
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.SpokenText
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VecUm
import com.onelastcut.core.model.Verdict
import kotlin.math.abs
import kotlin.math.roundToLong

/** Evaluates one loaded v1 template, without applying implicit allowances or planning placements. */
class TemplateDrafter private constructor(
    private val template: Template,
    private val bundledBlouse: Boolean,
) : Drafter {
    constructor(template: Template) : this(template, false)

    /** Re-draft rather than inferring from Piece whether an envelope is a real cutting outline. */
    internal fun buildVerifiedFlatMarking(
        order: Order,
        problem: Problem,
        verdict: Verdict,
        references: ApprovedFlatReferences?,
    ): FlatMarkingResult {
        val draft = StraightMarkingDraft.from(this, order)
            ?: return FlatMarkingResult.Refused(FlatMarkingRefusal.UNSUPPORTED)
        return renderVerifiedStraightMarking(problem, verdict, draft, references)
    }

    /**
     * The short list of tape steps for a flat layout of the bundled blouse. It re-drafts [order], so the marks, the
     * allowances and the placed outlines cannot come from different orders. See [TapeGuideResult].
     */
    fun tapeGuide(
        order: Order,
        problem: Problem,
        fit: Verdict.Fits,
        cut: Set<PieceId> = emptySet(),
    ): TapeGuideResult {
        val options = order.options
        if (!bundledBlouse || options.boxMode || options.optionalPieces.isNotEmpty() || order.done.isNotEmpty() ||
            options.borderEdges.any { it.value != "none" }
        ) {
            return TapeGuideResult.Refused(GuidanceRefusal.UNSUPPORTED)
        }
        val draft = draft(order) as? DraftResult.Drafted ?: return TapeGuideResult.Refused(GuidanceRefusal.GEOMETRY)
        val widths = AllowanceClass.entries.associateWith {
            if (it in zeroAllowances) Um(0) else Um(((order.allowances.byClass[it]?.value ?: 0.0) * 1000).roundToLong())
        }
        val shapes = draft.pieces.filter { it.id !in cut }.map { piece ->
            val spec = template.pieces.getValue((piece.mirrorOf ?: piece.id).value)
            TapeShape(piece, spec.fold, spec.edges.associate { it.id to it.allowanceClass })
        }
        return buildTapeGuide(shapes, widths, problem, fit)
    }

    internal class StraightMarkingDraft private constructor(val pieces: List<Piece>) {
        companion object {
            fun from(drafter: TemplateDrafter, order: Order): StraightMarkingDraft? {
                val options = order.options
                if (order.done.isNotEmpty() || options.boxMode || FoldScheme.FLAT !in options.foldSchemes ||
                    options.borderEdges.any { it.value != "none" }
                ) {
                    return null
                }
                val active = drafter.template.pieces.filter { (id, spec) ->
                    !spec.optional || id in order.options.optionalPieces
                }
                if (active.values.any { spec ->
                        spec.edges.any { it.shape != EdgeShape.Line } || spec.marks.isNotEmpty()
                    }
                ) {
                    return null
                }
                val result = drafter.draft(order) as? DraftResult.Drafted ?: return null
                return StraightMarkingDraft(result.pieces)
            }
        }
    }

    companion object {
        fun bundledPlainDartedBlouse(): TemplateDrafter {
            val source = checkNotNull(TemplateDrafter::class.java.getResource("/templates/blouse.plain_darted.v1.json"))
            val loaded = TemplateLoader.load(source.readText())
            check(loaded is TemplateLoadResult.Loaded) { "Invalid bundled blouse template: $loaded" }
            return TemplateDrafter(loaded.template, true)
        }
    }

    override fun draft(order: Order): DraftResult {
        if (order.templateId != template.id) return DraftResult.Invalid(listOf(error("templateId", "unknown")))
        val options = order.options
        val measurements = if (template.variants.sleeveLengthFromOrder) {
            order.measurements + ("SL" to options.sleeveLength)
        } else {
            order.measurements
        }
        val validation = MeasurementValidator.validate(template, measurements)
        val errors = validation.errors.toMutableList()
        val warnings = validation.warnings.toMutableList()
        if (options.optionalPieces.any { template.pieces[it]?.optional != true && !(bundledBlouse && it == BINDING) }) {
            errors += error("optionalPieces", "unsupported")
        }
        if (options.borderEdges.any { it !in template.variants.borders }) errors += error("borderEdges", "unsupported")
        if (options.foldSchemes.any { it !in template.variants.foldSchemes }) {
            errors +=
                error("foldSchemes", "unsupported")
        }
        // A template can declare its preferred mode, but only an explicit order opts into DRAWN.
        if (options.curveMode == CurveMode.ENVELOPE && template.variants.curveMode != CurveMode.ENVELOPE) {
            errors += error("curveMode", "unsupported")
        }
        val nudges = checkNudges(options.nudges, errors, warnings)
        if (options.boxMode && options.allowedJoins.isNotEmpty()) {
            errors += error("allowedJoins", "box_join_unsupported")
        } else if (options.allowedJoins.any { it.value !in template.joins }) {
            errors += error("allowedJoins", "unsupported")
        }
        if (order.allowances.byClass.any { (key, value) ->
                !value.value.isFinite() || value.value !in 0.0..LIMIT_MM ||
                    (key in zeroAllowances && value.value != 0.0)
            }
        ) {
            errors += error("allowances", "range")
        }
        val activePieces = template.pieces.filter { (id, spec) -> !spec.optional || id in options.optionalPieces }
        val selectedBoxBorders = if (options.boxMode) {
            options.borderEdges.map {
                it.value
            }.toSet() - "none"
        } else {
            emptySet()
        }
        if (selectedBoxBorders.isNotEmpty() && !unambiguousBoxBorders(selectedBoxBorders, activePieces)) {
            errors += error("borderEdges", "box_border_unsupported")
        }
        val requiredAllowances = activePieces.values.flatMap { spec -> spec.edges.map { it.allowanceClass } }.toSet()
        for (missing in requiredAllowances - zeroAllowances - order.allowances.byClass.keys) {
            errors += error("allowances.${missing.name}", "allowance_required")
        }
        if (errors.isNotEmpty()) return DraftResult.Invalid(errors)
        val values = template.measurements.keys.associateWith<String, Evaluation> {
            measurements[it]?.let { mm -> Evaluation.Number(mm.value / MM_PER_INCH) } ?: Evaluation.Unavailable
        }.toMutableMap()
        val evaluator = Evaluator(template.derived, values)
        val pieces = mutableListOf<Piece>()
        for ((id, spec) in activePieces) {
            val geometry = construct(spec, evaluator, order, bundledBlouse && id == "front", nudges[id].orEmpty())
            if (geometry == null) {
                errors += error(id, "geometry")
                continue
            }
            val mirrored = spec.pairOf?.let { geometry.mirror() }
            val box = geometry.takeIf { options.boxMode }?.box(spec)
            val mirrorBox = mirrored?.takeIf { options.boxMode }?.box(spec)
            if (box != null) {
                val kept = mirrorBox?.let { box.borders intersect it.borders } ?: box.borders
                val missing = spec.borderCapable - kept
                if (missing.any { "${id}_$it" in selectedBoxBorders }) {
                    val refusal = error("borderEdges", "box_border_unsupported")
                    if (refusal !in errors) errors += refusal
                    continue
                } else if (missing.isNotEmpty()) {
                    warnings += DraftWarning(id, SpokenText("draft.box_border_unavailable"))
                }
            }
            val crossGrain = options.borderEdges.any { it.value == "${id}_hem" } && spec.pairOf != null
            val turns = if (crossGrain) Turn.entries.toSet() else spec.turns
            for (copy in 1..spec.copies) {
                val pieceId = copyId(id, spec.copies, copy)
                pieces += geometry.piece(pieceId, spec, turns, box)
                if (spec.pairOf != null && mirrored != null) {
                    pieces += mirrored.piece(copyId(spec.pairOf, spec.copies, copy), spec, turns, mirrorBox, pieceId)
                }
            }
        }
        if (bundledBlouse && BINDING in options.optionalPieces && errors.isEmpty()) {
            val binding = binding(evaluator, options.boxMode)
            if (binding == null) errors += error(BINDING, "geometry") else pieces += binding
        }
        if (pieces.map { it.id }.toSet().size != pieces.size) errors += error("pieces", "duplicate_id")
        return if (errors.isEmpty()) DraftResult.Drafted(pieces, warnings) else DraftResult.Invalid(errors)
    }

    /**
     * A nudge moves one outline point of a template piece by whole eighths of an inch. Copies and the mirrored
     * partner follow, because they are the same drafted shape.
     */
    private fun checkNudges(
        nudges: List<Nudge>,
        errors: MutableList<FieldError>,
        warnings: MutableList<DraftWarning>,
    ): Map<String, Map<String, VecUm>> {
        val accepted = mutableMapOf<String, MutableMap<String, VecUm>>()
        for ((index, nudge) in nudges.withIndex()) {
            val field = "nudges.$index"
            val spec = template.pieces[nudge.pieceId.value]
            val outline = spec?.edges?.flatMap { listOf(it.from, it.to) }?.toSet().orEmpty()
            val dx = nudge.by.dx.eighthsUm()
            val dy = nudge.by.dy.eighthsUm()
            when {
                spec == null || nudge.pointId !in spec.points -> errors += error(field, "nudge.unknown_point")
                // Curve controls and dart marks are evaluated separately, so moving them would not move the line.
                nudge.pointId !in outline -> errors += error(field, "nudge.unsupported_point")
                dx == null || dy == null -> errors += error(field, "nudge.step")
                nudge.pointId in accepted[nudge.pieceId.value].orEmpty() -> errors += error(field, "nudge.duplicate")
                else -> {
                    accepted.getOrPut(nudge.pieceId.value) { mutableMapOf() }[nudge.pointId] = VecUm(dx, dy)
                    if (dx.value * dx.value + dy.value * dy.value > NUDGE_WARN_UM * NUDGE_WARN_UM) {
                        warnings += DraftWarning(field, SpokenText("draft.nudge.large"))
                    }
                }
            }
        }
        return accepted
    }

    private fun unambiguousBoxBorders(selected: Set<String>, activePieces: Map<String, PieceSpec>): Boolean {
        // Variant choice IDs have no structured target in v1. Accept only a unique piece_edge match.
        fun choices(pieces: Map<String, PieceSpec>) = pieces.flatMap { (id, spec) ->
            spec.borderCapable.map { edge -> "${id}_$edge" }
        }
        val active = choices(activePieces).toSet()
        val counts = choices(template.pieces).groupingBy { it }.eachCount()
        return selected.all { it in active && counts[it] == 1 }
    }

    private fun binding(evaluator: Evaluator, boxMode: Boolean): Piece? {
        val front = nominalHalfNeckBound("front", evaluator) ?: return null
        val back = nominalHalfNeckBound("back", evaluator) ?: return null
        val length = Um(2 * (front.value + back.value) + ONE_INCH_UM)
        val width = Um(3 * ONE_INCH_UM / 2)
        if (length.value > LIMIT_UM || width.value > LIMIT_UM) return null
        val zero = Um(0)
        val vertices = listOf(PointUm(zero, zero), PointUm(width, zero), PointUm(width, length), PointUm(zero, length))
        val outline = Polygon(vertices.map { it.mm() })
        val edges = listOf("top", "right", "bottom", "left")
        val marks = if (boxMode) {
            cutBox(vertices, null, emptyMap()).marks()
        } else {
            listOf("TL", "TR", "BR", "BL").mapIndexed { index, corner ->
                DraftPoint(corner, outline.vertices[index], setOf(edges[(index + 3) % 4], edges[index]), "mark.corner")
            }
        }
        return Piece(
            PieceId(BINDING), BINDING, outline, outline, null, null, Axis.Y, Turn.entries.toSet(),
            emptySet(), null, marks,
        )
    }

    private fun nominalHalfNeckBound(id: String, evaluator: Evaluator): Um? {
        val body = template.pieces[id] ?: return null
        val neck = body.edges.singleOrNull { it.id == "neck" } ?: return null
        val shape = neck.shape as? EdgeShape.Concave ?: return null
        val start = body.points[neck.from]?.let(evaluator::point) ?: return null
        val end = body.points[neck.to]?.let(evaluator::point) ?: return null
        val control = evaluator.point(shape.control) ?: return null
        if (control.x != end.x || control.y != start.y) return null
        if (start.x.value >= end.x.value || start.y.value <= end.y.value) return null
        // Architecture 05 §3.3 marks the nominal quadratic even when ENVELOPE packs a chord.
        // Integrating the triangle inequality for its derivative bounds arc length by the
        // two control legs. These legs are orthogonal axis segments, exact in draft Um,
        // so neither floating-point arc estimation nor rounded chords can shorten the strip.
        return Um(end.x.value - start.x.value + start.y.value - end.y.value)
    }

    private fun construct(
        spec: PieceSpec,
        evaluator: Evaluator,
        order: Order,
        frontWaistDart: Boolean,
        nudges: Map<String, VecUm>,
    ): DraftGeometry? {
        val points = spec.points.mapValues { (id, expr) ->
            val at = evaluator.point(expr) ?: return null
            nudges[id]?.let { PointUm(Um(at.x.value + it.dx.value), Um(at.y.value + it.dy.value)) } ?: at
        }
        val fold = spec.edges.singleOrNull { it.id == spec.fold }
        if (fold != null && (
                points.getValue(fold.from).x != Um(0) || points.getValue(fold.to).x != Um(0) ||
                    points.values.any { it.x.value < 0 }
                )
        ) {
            return null
        }
        val ring = mutableListOf<PointUm>()
        val widths = mutableListOf<Um>()
        val straightBorders = mutableMapOf<String, StraightCutEdge>()
        val namedMarks = points.mapValues { (id, at) ->
            val edges = spec.edges.filter { it.from == id || it.to == id }.map { it.id }.toSet()
            DraftPoint(id, at.mm(), edges, if (edges.size == 2) "mark.corner" else "mark.curve_point")
        }.toMutableMap()
        val marks = mutableListOf<DraftPoint>()
        val drawn = order.options.curveMode == CurveMode.DRAWN
        // Both bundled modes describe the same chalked outline, regardless of what is packed.
        val markCurves = drawn || bundledBlouse
        for (edge in spec.edges) {
            val start = points.getValue(edge.from)
            val end = points.getValue(edge.to)
            var drawnRun: DrawnRun? = null
            var peakMark: DraftPoint? = null
            val run = when (val shape = edge.shape) {
                EdgeShape.Line -> listOf(start)
                is EdgeShape.Concave -> {
                    val control = evaluator.point(shape.control) ?: return null
                    // The bundled right-angle armhole collapses to a line if SP and CP round to the same x.
                    val straightArmhole = bundledBlouse && edge.id == "armhole" && start.x == end.x && control == end
                    if (markCurves && !straightArmhole) drawnRun = drawnConcave(start, control, end) ?: return null
                    if (drawn) drawnRun?.solver ?: listOf(start) else listOf(start)
                }
                is EdgeShape.Convex -> {
                    val peak = evaluator.point(shape.controls.singleOrNull() ?: return null) ?: return null
                    if (start.y != end.y || peak.y.value >= start.y.value || peak.x.value <= start.x.value ||
                        peak.x.value >= end.x.value
                    ) {
                        return null
                    }
                    if (markCurves) {
                        val namedPeak = namedMarks.values.firstOrNull { it.at == peak.mm() && it.edges.isEmpty() }
                        if (namedPeak != null) namedMarks.remove(namedPeak.id)
                        peakMark = DraftPoint(
                            namedPeak?.id ?: "curve:${edge.id}:peak", peak.mm(), setOf(edge.id), "mark.curve_point",
                        )
                        drawnRun = drawnCap(start, peak, end) ?: return null
                    } else {
                        points.entries.firstOrNull { it.value == peak }?.let { (id, _) ->
                            namedMarks[id] = namedMarks.getValue(id).copy(edges = setOf(edge.id))
                        }
                    }
                    if (drawn) {
                        checkNotNull(drawnRun).solver
                    } else {
                        listOf(start, PointUm(start.x, peak.y), PointUm(end.x, peak.y))
                    }
                }
            }
            val distance = if (edge.allowanceClass in zeroAllowances) {
                0.0
            } else {
                order.allowances.byClass.getValue(edge.allowanceClass).value
            }
            if (markCurves) {
                marks += namedMarks.remove(edge.from) ?: return null
                // The template identifier grammar excludes ':', so generated IDs cannot shadow named points.
                drawnRun?.nominalInterior?.filter {
                    it != start && it != end
                }?.distinct()?.forEachIndexed { index, at ->
                    marks += peakMark?.takeIf { it.at == at.mm() }
                        ?: DraftPoint("curve:${edge.id}:$index", at.mm(), setOf(edge.id), "mark.curve_point")
                }
            }
            val width = Um((distance * 1000).roundToLong())
            if (order.options.boxMode && edge.id in spec.borderCapable && edge.shape == EdgeShape.Line) {
                straightBorders[edge.id] = StraightCutEdge(start, end, width)
            }
            ring += run
            widths += List(run.size) { width }
        }
        marks += namedMarks.values
        if (drawn && ring.any {
                abs(it.x.value) > LIMIT_UM || abs(it.y.value) > LIMIT_UM || (fold != null && it.x.value < 0)
            }
        ) {
            return null
        }
        if (ring.toSet().size != ring.size || ring.area() <= 0) return null
        val seam = PolygonRegionUm(PolygonUm(ring))
        val offset = seam.offsetEdges(widths) as? OffsetResult.Offset ?: return null
        val expanded = offset.regions.singleOrNull()?.takeIf { it.holes.isEmpty() } ?: return null
        val cut = if (fold == null) expanded else expanded.atFold() ?: return null
        if (cut.outer.vertices.any { abs(it.x.value) > LIMIT_UM || abs(it.y.value) > LIMIT_UM }) return null
        if (fold != null && cut.outer.vertices.minOf { it.x.value } != 0L) return null
        if (!cut.coversWithClearance(seam)) return null
        for ((index, dart) in spec.marks.withIndex()) {
            val y = evaluator.length(dart.centre.y) ?: return null
            val x = when (val value = evaluator.evaluate(dart.centre.x)) {
                Evaluation.Unavailable -> continue
                else -> value.um() ?: return null
            }
            val intake = evaluator.length(dart.intake)?.value?.takeIf { it > 0 } ?: return null
            val edge = spec.edges.singleOrNull { it.allowanceClass == AllowanceClass.HEM }?.id ?: return null
            for ((suffix, at) in listOf("l" to x.value - intake / 2, "r" to x.value + intake / 2)) {
                marks += DraftPoint("dart_${index}_$suffix", PointUm(Um(at), y).mm(), setOf(edge), "mark.dart_intake")
            }
            if (dart.length != null) {
                val length = evaluator.length(dart.length)?.value?.takeIf { it > 0 } ?: return null
                val apex = PointUm(x, Um(y.value - length)).mm()
                marks += DraftPoint("dart_${index}_apex", apex, emptySet(), "mark.dart_apex")
            }
        }
        if (frontWaistDart) marks += frontWaistDartMarks(spec, points, order.measurements) ?: return null
        val cutVertices = cut.outer.vertices
        return DraftGeometry(
            ring,
            if (cutVertices.area() >
                0
            ) {
                cutVertices
            } else {
                cutVertices.reversed()
            },
            marks, straightBorders,
        )
    }
}

private val zeroAllowances = setOf(AllowanceClass.NONE, AllowanceClass.FOLD)
private const val BINDING = "binding"
private const val ONE_INCH_UM = 25_400L
private const val EIGHTH_UM = 3_175L
private const val NUDGE_WARN_UM = 2 * ONE_INCH_UM
private const val NUDGE_LIMIT_UM = 12 * ONE_INCH_UM

/** Whole eighths only: a tailor's step on the tape, not a free value. */
private fun Mm.eighthsUm(): Um? {
    if (!value.isFinite()) return null
    val um = value * 1000
    val steps = Math.round(um / EIGHTH_UM)
    if (abs(um - steps * EIGHTH_UM) > 1.0) return null
    return Um(steps * EIGHTH_UM).takeIf { abs(it.value) <= NUDGE_LIMIT_UM }
}
private const val LIMIT_MM = 60 * MM_PER_INCH
private const val LIMIT_UM = 1_524_000L

private fun error(field: String, reason: String) = FieldError(field, SpokenText("draft.$reason"))

private fun copyId(id: String, total: Int, index: Int) = PieceId(if (total == 1) id else "${id}_$index")

private fun Evaluator.point(point: PointExpr): PointUm? {
    return PointUm(length(point.x) ?: return null, length(point.y) ?: return null)
}

private fun Evaluator.length(expression: Expr): Um? = evaluate(expression).um()

private fun Evaluation.um(): Um? = (this as? Evaluation.Number)?.value?.takeIf { abs(it) <= 60.0 }
    ?.let { Um((it * MM_PER_INCH * 1000).roundToLong()) }

internal fun PointUm.mm() = PointMm(Mm(x.value / 1000.0), Mm(y.value / 1000.0))

private fun List<PointUm>.area(): Long = indices.sumOf { index ->
    val a = this[index]
    val b = this[(index + 1) % size]
    a.x.value * b.y.value - a.y.value * b.x.value
}

private data class DraftGeometry(
    val seam: List<PointUm>,
    val cut: List<PointUm>,
    val marks: List<DraftPoint>,
    val straightBorders: Map<String, StraightCutEdge>,
) {
    fun box(spec: PieceSpec) = cutBox(cut, spec.fold, straightBorders)

    fun piece(id: PieceId, spec: PieceSpec, turns: Set<Turn>, box: CutBox?, mirrorOf: PieceId? = null): Piece {
        val cutLine = Polygon((box?.corners ?: cut).map { it.mm() })
        return Piece(
            id, spec.name, if (box == null) Polygon(seam.map { it.mm() }) else cutLine, cutLine,
            spec.fold?.let { EdgeRef(id, it) }, mirrorOf, spec.grain, turns,
            (box?.borders ?: spec.borderCapable).map {
                EdgeRef(id, it)
            }.toSet(),
            spec.matchGroup, box?.marks() ?: marks,
        )
    }

    fun mirror(): DraftGeometry {
        val axisTwice = seam.minOf { it.x.value } + seam.maxOf { it.x.value }
        fun reflect(point: PointUm) = PointUm(Um(axisTwice - point.x.value), point.y)
        fun mirrorRing(vertices: List<PointUm>) = vertices.asReversed().map(::reflect)
        return DraftGeometry(
            mirrorRing(seam), mirrorRing(cut),
            marks.map {
                it.copy(at = PointMm(Mm((axisTwice - (it.at.x.value * 1000).roundToLong()) / 1000.0), it.at.y))
            },
            straightBorders.mapValues { (_, edge) ->
                StraightCutEdge(reflect(edge.end), reflect(edge.start), edge.width)
            },
        )
    }
}

/** An allowance beside a fold may reach the crease, but never crosses into the other half. */
private fun PolygonRegionUm.atFold(): PolygonRegionUm? {
    val vertices = outer.vertices
    val clipped = buildList {
        for (index in vertices.indices) {
            val a = vertices[index]
            val b = vertices[(index + 1) % vertices.size]
            val aInside = a.x.value >= 0
            val bInside = b.x.value >= 0
            if (aInside) add(a)
            if (aInside != bInside && a.x.value != 0L && b.x.value != 0L) {
                val t = -a.x.value.toDouble() / (b.x.value - a.x.value)
                val y = a.y.value + (b.y.value - a.y.value) * t
                add(PointUm(Um(0), Um(y.roundToLong())))
            }
        }
    }
    if (clipped.size < 3 || clipped.toSet().size != clipped.size) return null
    val region = PolygonRegionUm(PolygonUm(clipped))
    return region.takeIf { it.offsetEdges(List(clipped.size) { Um(0) }) is OffsetResult.Offset }
}
