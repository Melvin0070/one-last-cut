package com.onelastcut.app

import com.onelastcut.core.drafting.TemplateDrafter
import com.onelastcut.core.geometry.ClearanceResult
import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.TransformResult
import com.onelastcut.core.geometry.TransformUm
import com.onelastcut.core.geometry.coversWithClearance
import com.onelastcut.core.geometry.isSeparatedFrom
import com.onelastcut.core.geometry.minimumLayoutClearance
import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.CurveMode
import com.onelastcut.core.model.DraftResult
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.Layout
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.SearchBasis
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VecUm
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.planning.FoldInput
import com.onelastcut.core.planning.draftFoldHalf
import com.onelastcut.core.planning.draftFoldPair
import com.onelastcut.core.planning.unfoldFlatFoldPieces
import com.onelastcut.core.solver.BitLayoutSolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
internal data class FlawBox(
    val left: String = "",
    val right: String = "",
    val top: String = "",
    val bottom: String = "",
) {
    fun buffered(length: String, width: String): PolygonUm? {
        val coordinates = listOf(left, right, top, bottom, length, width)
            .map { it.toIntOrNull()?.takeIf { n -> n in 0..5000 } ?: return null }
        val (x0, x1, y0, y1) = coordinates
        val along = coordinates[4]
        val across = coordinates[5]
        if (x0 >= x1 || y0 >= y1 || x1 > along || y1 > across) return null
        fun point(x: Int, y: Int) = PointUm(Um(x.coerceIn(0, along) * 1000L), Um(y.coerceIn(0, across) * 1000L))
        return PolygonUm(
            listOf(
                point(x0 - 10, y0 - 10), point(x1 + 10, y0 - 10),
                point(x1 + 10, y1 + 10), point(x0 - 10, y1 + 10),
            ),
        )
    }
}

@Serializable
internal data class TapeInput(
    val length: String = "",
    val width: String = "",
    val values: Map<OrderField, String> = emptyMap(),
    val alternate: String = "",
    val flaw: FlawBox? = null,
) {
    val measured get() = listOf(length, width).all { (it.toIntOrNull() ?: 0) in 1..5000 } &&
        (flaw == null || flaw.buffered(length, width) != null)
    val validSleeves get() = alternate.isBlank() || (
        quarterInput(alternate)?.um?.value ?: Long.MAX_VALUE
        ) in 1L until (quarterInput(values[OrderField.SLEEVE_LENGTH].orEmpty())?.um?.value ?: 0L)

    fun order(shorter: Boolean): Order? {
        if (!measured || !validSleeves || (shorter && alternate.isBlank())) return null
        val sizes = if (shorter) values + (OrderField.SLEEVE_LENGTH to alternate) else values
        val order = OrderEntryState(values = sizes, folds = setOf(FoldScheme.FLAT)).checked().order ?: return null
        return order.copy(
            options = order.options.copy(
                curveMode = CurveMode.DRAWN, borderEdges = emptySet(), acceptableSleeveLengths = emptyList(),
            ),
        )
    }
}

@Serializable
internal data class LiveOption(
    val shorter: Boolean,
    val sleeve: String,
    val fit: Verdict.Fits?,
    val message: String,
    val decision: LiveDecision = if (fit != null) LiveDecision.GRID else LiveDecision.UNKNOWN,
    val minimumMm: Long = 0,
    val remainingMm: Long = -1,
)

internal data class Outline(val id: String, val outline: PolygonUm)

internal object LivePlanning {
    private val drafter by lazy { TemplateDrafter.bundledPlainDartedBlouse() }
    private val gap = Um(3_000)
    private val guard = Um(10_000)
    private val grid = Um(10_000)

    suspend fun solve(input: TapeInput): List<LiveOption> = withContext(Dispatchers.Default) {
        if (input.order(false) == null) return@withContext emptyList()
        val choices = if (input.alternate.isBlank()) listOf(false) else listOf(false, true)
        choices.map { shorter -> async { solveChoice(input, shorter) } }.awaitAll()
    }

    private suspend fun solveChoice(input: TapeInput, shorter: Boolean): LiveOption {
        val size = if (shorter) input.alternate else input.values.getValue(OrderField.SLEEVE_LENGTH)
        val sleeve = checkNotNull(quarterInput(size)).text
        fun refusal(reason: LiveDecision, minimum: Long = 0) =
            LiveOption(shorter, sleeve, null, reason.name, reason, minimum)

        val problem = problem(input, shorter) ?: return refusal(LiveDecision.DRAFT)
        val start = System.nanoTime()
        val rectangle = LiveRectangle(problem)
        rectangle.shortfall()?.let { return refusal(it.first, it.second) }
        val candidate = rectangle.columns()
        if (candidate != null) {
            val outlines = checkLayout(problem, candidate.layout) ?: return refusal(LiveDecision.UNKNOWN)
            val regions = outlines.map { PolygonRegionUm(it.outline) }
            val flaws = problem.flaws.map { PolygonRegionUm(it) }
            val clearance = minimumLayoutClearance(regions, PolygonRegionUm(problem.cloth), flaws)
                as? ClearanceResult.Measured ?: return refusal(LiveDecision.UNKNOWN)
            val basis = SearchBasis(
                grid, setOf(Turn.DEG_0), guard, gap, Proof.SAFE_LAYOUT, 0,
                candidate.nodes, (System.nanoTime() - start) / 1_000_000L,
            )
            val slack = Um((clearance.distance.value - guard.value).coerceAtLeast(0))
            val fit = Verdict.Fits(candidate.layout, FoldScheme.FLAT, slack, null, basis)
            return success(input, shorter, sleeve, fit, outlines, LiveDecision.ROWS)
        }
        val result = BitLayoutSolver().decide(problem, Budget(8000, 200_000))
        if (result !is Verdict.Fits) return refusal(gridDecision(result))
        val outlines = verified(problem, result) ?: return refusal(LiveDecision.UNKNOWN)
        return success(input, shorter, sleeve, result, outlines, LiveDecision.GRID)
    }

    private fun success(
        input: TapeInput,
        shorter: Boolean,
        sleeve: String,
        fit: Verdict.Fits,
        shapes: List<Outline>,
        decision: LiveDecision,
    ): LiveOption {
        val right = shapes.maxOf { shape -> shape.outline.vertices.maxOf { it.x.value } }
        val remaining = (input.length.toLong() * 1000 - right - guard.value) / 1000
        return LiveOption(shorter, sleeve, fit, "Fits", decision, remainingMm = remaining)
    }

    fun replay(input: TapeInput, option: LiveOption): List<Outline>? {
        val problem = problem(input, option.shorter) ?: return null
        val size = if (option.shorter) input.alternate else input.values[OrderField.SLEEVE_LENGTH] ?: return null
        if (quarterInput(size)?.text != option.sleeve) return null
        return verified(problem, option.fit ?: return null)
    }

    internal fun problem(input: TapeInput, shorter: Boolean): Problem? {
        val order = input.order(shorter) ?: return null
        val draft = drafter.draft(order) as? DraftResult.Drafted ?: return null
        val pieces = draft.pieces.associateBy { it.id.value }
        if (pieces.size != 4 || draft.pieces.size != 4) return null
        val halves = listOf("front", "back").map { id ->
            val piece = pieces[id] ?: return null
            (draftFoldHalf(piece, emptyList(), piece.turns, emptyList()) as? FoldInput.Ready)?.value ?: return null
        }
        val twin = pieces["sleeve_r"] ?: return null
        val sleeve = pieces["sleeve"] ?: return null
        val pair = draftFoldPair(twin, sleeve, twin.turns, sleeve.turns, emptyList(), emptyList())
            as? FoldInput.Ready ?: return null
        val x = Um(input.length.toLong() * 1000)
        val y = Um(input.width.toLong() * 1000)
        val zero = Um(0)
        val cloth = PolygonUm(listOf(PointUm(zero, zero), PointUm(x, zero), PointUm(x, y), PointUm(zero, y)))
        val stock = Problem(
            cloth, emptyList(),
            List(4) {
                guard
            },
            listOfNotNull(input.flaw?.buffered(input.length, input.width)), emptyList(), PrintRepeat.None,
            halves, gap, grid, emptyList(),
        )
        val bodices = (unfoldFlatFoldPieces(stock) as? FoldInput.Ready)?.value ?: return null
        // The pair marks stay, so the solver tries every sleeve turn but keeps the two sleeves on the same one.
        return bodices.copy(pieces = bodices.pieces + pair.value)
    }

    private fun verified(problem: Problem, fit: Verdict.Fits): List<Outline>? {
        if (fit.basis.proof != Proof.SAFE_LAYOUT || fit.scheme != FoldScheme.FLAT ||
            fit.basis.guard != guard || fit.basis.pieceGap != gap || fit.basis.grid != grid
        ) {
            return null
        }
        return checkLayout(problem, fit.layout)
    }

    private fun checkLayout(problem: Problem, layout: Layout): List<Outline>? {
        if (layout.foldLines.isNotEmpty() || layout.stripDepth != null || layout.placements.size != 4) return null
        val turns = layout.placements.associate { it.pieceId to it.turn }
        if (problem.pieces.any { it.pairOf != null && turns[it.id] != turns[it.pairOf] }) return null
        val stock = PolygonRegionUm(problem.cloth)
        val flaws = problem.flaws.map { PolygonRegionUm(it) }
        val placed = mutableListOf<PolygonRegionUm>()
        return problem.pieces.map { piece ->
            val pose = layout.placements.singleOrNull { it.pieceId == piece.id } ?: return null
            if (pose.mirrored || pose.layers != 1 || pose.turn !in piece.turns) return null
            if (pose.at.x.value % grid.value != 0L || pose.at.y.value % grid.value != 0L) return null
            val transform = TransformUm(pose.turn, VecUm(pose.at.x, pose.at.y))
            val ring = (transform.apply(piece.cutLine) as? TransformResult.Success)?.value ?: return null
            val region = PolygonRegionUm(ring)
            if (flaws.any { !it.isSeparatedFrom(region, Um(0)) }) return null
            if (!stock.coversWithClearance(region, guard) || placed.any {
                    !it.isSeparatedFrom(region, gap)
                }
            ) {
                return null
            }
            placed += region
            Outline(piece.id.value, ring)
        }
    }
}
