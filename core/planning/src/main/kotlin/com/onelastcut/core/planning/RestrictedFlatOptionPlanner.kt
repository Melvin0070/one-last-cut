package com.onelastcut.core.planning

import com.onelastcut.core.drafting.EdgeShape
import com.onelastcut.core.drafting.Template
import com.onelastcut.core.drafting.TemplateDrafter
import com.onelastcut.core.drafting.TemplateLoadResult
import com.onelastcut.core.drafting.TemplateLoader
import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.TransformUm
import com.onelastcut.core.geometry.coversWithClearance
import com.onelastcut.core.geometry.isSeparatedFrom
import com.onelastcut.core.model.Axis
import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.CurveMode
import com.onelastcut.core.model.DraftResult
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.OptionBoard
import com.onelastcut.core.model.OptionPlanner
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.SearchBasis
import com.onelastcut.core.model.SolvePiece
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Variant
import com.onelastcut.core.model.VariantId
import com.onelastcut.core.model.VariantResult
import com.onelastcut.core.model.VecUm
import com.onelastcut.core.model.Verdict
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext

/**
 * Flat positive witnesses only. The caller provides confirmed cloth and actual shop grid, piece gap and
 * base guard. Every accepted row is freshly drafted. Neither a supplied draft nor a supplied fit can
 * establish provenance. Do not mutate inputs during collection. No approval or marking plan is issued.
 * [OptionBoard] carries verdicts, not the exact draft, solve problem or physical references needed by guidance.
 */
class RestrictedFlatOptionPlanner private constructor(
    private val template: Template?,
    private val grid: Um,
    private val pieceGap: Um,
    private val budget: PreparedFlatBoardBudget,
) : OptionPlanner {
    /** Caller-selected v1 template, restricted to independent straight pieces. */
    constructor(
        templateSource: String,
        grid: Um,
        pieceGap: Um,
        budget: PreparedFlatBoardBudget = DEFAULT_BUDGET,
    ) : this(
        (TemplateLoader.load(templateSource) as? TemplateLoadResult.Loaded)?.template
            ?: throw IllegalArgumentException("Expected a validated v1 drafting template"),
        grid, pieceGap, budget,
    )

    private val drafter = if (template ==
        null
    ) {
        TemplateDrafter.bundledPlainDartedBlouse()
    } else {
        TemplateDrafter(template)
    }

    companion object {
        private val DEFAULT_BUDGET = PreparedFlatBoardBudget(8_000, Budget(3_000, 200_000), 4)

        /** Bundled DRAWN blouse only: whole front/back and matched sleeves on one layer. */
        fun bundledPlainDartedBlouse(
            grid: Um,
            pieceGap: Um,
            budget: PreparedFlatBoardBudget = DEFAULT_BUDGET,
        ): RestrictedFlatOptionPlanner = RestrictedFlatOptionPlanner(null, grid, pieceGap, budget)
    }

    override fun board(cloth: ClothRecord, order: Order, guard: Mm): Flow<OptionBoard> = flow {
        val started = TimeSource.Monotonic.markNow()
        val baseGuard = guard.restrictedMarginUm()
        val basis = SearchBasis(grid, emptySet(), baseGuard ?: Um(0), pieceGap, Proof.INCOMPLETE, 0, 0, 0)
        val lengths = order.options.acceptableSleeveLengths
        // Do not mislabel unrepresentable descriptors by rounding or coercing them into a different choice.
        val variants = lengths.take(32).mapNotNull { length ->
            length.restrictedExactUm()?.takeIf { it.value > 0 }?.let {
                Variant(VariantId("sleeve_${it.value}"), it, border = null, join = null) to length
            }
        }.distinctBy { it.first.id }
        fun refused(reason: String) = OptionBoard(
            Verdict.Unresolved(basis, reason),
            variants.map { VariantResult(it.first, Verdict.Unresolved(basis, reason)) }.frozenList(), emptyList(),
        )
        fun remainingMillis() = budget.boardMillis - started.elapsedNow().inWholeMilliseconds
        val refusal = when {
            baseGuard == null || baseGuard.value <= 0 || grid.value !in 1..GEOMETRY_LIMIT ||
                pieceGap.value !in 1..GEOMETRY_LIMIT -> "Expected a positive base guard, piece gap and grid"
            budget.boardMillis <= 0 || budget.boardMillis.milliseconds.isInfinite() || budget.perSolve.millis <= 0 ||
                budget.perSolve.millis.milliseconds.isInfinite() || budget.perSolve.nodes <= 0 ||
                budget.workers !in 1..4 -> "Invalid flat board budget"
            lengths.size != variants.size -> "Unrepresentable, duplicate or excessive sleeve alternatives"
            else -> orderRefusal(order)
        }
        if (refusal != null || baseGuard == null) {
            emit(refused(refusal ?: "Invalid base guard"))
            return@flow
        }
        val prepared = withContext(Dispatchers.Default) {
            prepareRestrictedFlatStock(cloth, baseGuard, grid, pieceGap)
        }
        if (prepared !is RestrictedFlatStock.Ready) {
            emit(refused((prepared as RestrictedFlatStock.Refused).reason))
            return@flow
        }
        val baseline = withContext(Dispatchers.Default) { project(order, prepared) }
        if (baseline == null) {
            emit(refused("Order does not produce supported flat cut pieces"))
            return@flow
        }
        val drawsSleeveFromOrder = template?.variants?.sleeveLengthFromOrder ?: true
        val alternatives = withContext(Dispatchers.Default) {
            variants.map { (variant, length) ->
                checkFlatCancellation()
                val edited = if (remainingMillis() > 0 && drawsSleeveFromOrder &&
                    length.value < order.options.sleeveLength.value
                ) {
                    project(order.copy(options = order.options.copy(sleeveLength = length)), prepared)
                } else {
                    null
                }
                edited?.takeIf { it != baseline }?.let { ApprovedFlatVariant(variant, it) }
            }.filterNotNull()
        }
        val remaining = remainingMillis()
        if (remaining <= 0) {
            emit(refused("Flat board deadline elapsed during preparation"))
            return@flow
        }
        val decided = mutableMapOf<FlatBoardRow, Verdict>()
        suspend fun verdictFor(row: FlatBoardRow): Verdict {
            if (row.state == FlatRowState.Pending) return row.witnessVerdict(prepared.rawFlaws, baseGuard)
            decided[row]?.let { return it }
            val verdict = withContext(Dispatchers.Default) {
                row.witnessVerdict(prepared.rawFlaws, baseGuard)
            }
            val published = if (verdict is Verdict.Fits && remainingMillis() <= 0) {
                Verdict.Unresolved(verdict.basis.copy(proof = Proof.INCOMPLETE), "Flat board deadline elapsed")
            } else {
                verdict
            }
            decided[row] = published
            return published
        }
        preparedFlatBoard(baseline, alternatives, budget.copy(boardMillis = remaining)).collect { update ->
            when (update) {
                is PreparedFlatBoard.InvalidBudget -> emit(refused("Invalid flat board budget"))
                is PreparedFlatBoard.Unsupported -> emit(refused(update.reason))
                is PreparedFlatBoard.Snapshot -> {
                    val rows = update.variants.associateBy { it.variant.id }
                    emit(
                        OptionBoard(
                            verdictFor(update.asOrdered),
                            variants.map { (variant, _) ->
                                val verdict = rows[variant.id]?.row?.let { verdictFor(it) }
                                    ?: Verdict.Unresolved(basis, "No supported sleeve redraft")
                                VariantResult(variant, verdict)
                            }.frozenList(),
                            emptyList(),
                        ),
                    )
                }
            }
        }
    }

    private fun orderRefusal(order: Order): String? {
        val options = order.options
        return when {
            order.templateId != (template?.id ?: "blouse.plain_darted") ->
                "Order does not match the configured template"
            order.done.isNotEmpty() -> "Previously cut pieces are outside flat board scope"
            options.foldSchemes != setOf(FoldScheme.FLAT) -> "Only explicitly flat orders are supported"
            options.allowedJoins.isNotEmpty() -> "Joined orders are outside flat board scope"
            options.borderEdges.any { it.value != "none" } -> "Selected border placement is outside flat board scope"
            options.boxMode -> "Box cut geometry is outside flat board scope"
            template == null && options.curveMode != CurveMode.DRAWN -> "Flat blouse planning requires DRAWN curves"
            template == null && options.optionalPieces.isNotEmpty() ->
                "Optional blouse pieces are outside flat board scope"
            template == null && options.nudges.isNotEmpty() ->
                "Nudged blouse pieces are outside flat board scope"
            else -> null
        }
    }

    private fun project(order: Order, stock: RestrictedFlatStock.Ready): Problem? {
        val source = template ?: return projectFlatBlouse(drafter, order, stock)
        val active = source.pieces.filter { (id, spec) -> !spec.optional || id in order.options.optionalPieces }
        if (active.size !in 1..32 || active.values.sumOf { it.copies } !in 1..32 || active.values.any {
                it.fold != null || it.pairOf != null || it.matchGroup != null || it.grain != Axis.Y ||
                    it.marks.isNotEmpty() || it.edges.any { edge -> edge.shape != EdgeShape.Line }
            }
        ) {
            return null
        }
        val drafted = drafter.draft(order) as? DraftResult.Drafted ?: return null
        val transform = TransformUm(Turn.DEG_270)
        val pieces = drafted.pieces.map { piece ->
            val turns = if (stock.oneWay) piece.turns intersect setOf(Turn.DEG_0) else piece.turns
            if (turns.isEmpty() || piece.foldEdge != null || piece.mirrorOf != null || piece.matchGroup != null) {
                return null
            }
            val cut = piece.cutLine.vertices.restrictedRing(transform) ?: return null
            val seam = piece.seamLine.vertices.restrictedRing(transform) ?: return null
            val cutRegion = PolygonRegionUm(cut)
            if (!cutRegion.isSupportedRegion() || !cutRegion.coversWithClearance(PolygonRegionUm(seam))) return null
            // Border-capable edges are not active constraints on a borderless cloth with no border requested.
            SolvePiece(piece.id, cut, turns, emptyList(), null, null)
        }
        return stock.problem.copy(pieces = pieces)
    }
}

private suspend fun FlatBoardRow.witnessVerdict(rawFlaws: List<PolygonRegionUm>, baseGuard: Um): Verdict {
    val rowBasis = SearchBasis(
        problem.grid, problem.pieces.flatMap { it.turns }.frozenSet(), problem.edgeGuard.maxBy { it.value },
        problem.pieceGap, Proof.INCOMPLETE, 0, 0, 0,
    )
    return when (val row = state) {
        FlatRowState.Pending -> Verdict.Unresolved(rowBasis, "Flat solve pending")
        is FlatRowState.NotDecided -> Verdict.Unresolved(rowBasis, row.reason)
        is FlatRowState.Solved -> {
            val fit = row.evidence.verdict as? Verdict.Fits
            if (row.evidence.problem == problem && fit != null && fit.scheme == FoldScheme.FLAT &&
                fit.basis.proof == Proof.SAFE_LAYOUT &&
                fit.basis.copy(proof = Proof.INCOMPLETE, nodes = 0, millis = 0) == rowBasis
            ) {
                // BitLayoutSolver returns SAFE_LAYOUT only after its exact check on this exact Problem.
                if (fitsRawFlawGuard(fit, problem, rawFlaws, baseGuard)) {
                    fit.copy(
                        // The solver's slack is relative to its approximate grown flaw, not the raw one.
                        minClearance = if (rawFlaws.isEmpty()) fit.minClearance else Um(0),
                        basis = rowBasis.copy(proof = Proof.SAFE_LAYOUT),
                    )
                } else {
                    Verdict.Unresolved(rowBasis, "Witness violates exact flaw guard")
                }
            } else {
                Verdict.Unresolved(rowBasis, "No verified flat witness")
            }
        }
    }
}

private suspend fun fitsRawFlawGuard(
    fit: Verdict.Fits,
    problem: Problem,
    rawFlaws: List<PolygonRegionUm>,
    baseGuard: Um,
): Boolean {
    if (rawFlaws.isEmpty()) return true
    val pieces = problem.pieces.associateBy { it.id }
    return fit.layout.placements.all { pose ->
        checkFlatCancellation()
        val piece = pieces[pose.pieceId] ?: return false
        val transform = TransformUm(pose.turn, VecUm(pose.at.x, pose.at.y))
        val ring = transform.apply(piece.cutLine).valueOrNull() ?: return false
        // Rounded offsets are only search obstacles, not certificates of base-guard clearance.
        val region = PolygonRegionUm(ring)
        rawFlaws.all {
            checkFlatCancellation()
            it.isSeparatedFrom(region, baseGuard)
        }
    }
}
