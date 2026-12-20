package com.onelastcut.app

import com.onelastcut.core.drafting.TemplateDrafter
import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.TransformResult
import com.onelastcut.core.geometry.TransformUm
import com.onelastcut.core.geometry.coversWithClearance
import com.onelastcut.core.geometry.isSeparatedFrom
import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.CurveMode
import com.onelastcut.core.model.DraftResult
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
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
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
internal data class TapeInput(
    val length: String = "",
    val width: String = "",
    val values: Map<OrderField, String> = emptyMap(),
    val alternate: String = "",
) {
    val measured get() = listOf(length, width).all { (it.toIntOrNull() ?: 0) in 1..5000 }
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
internal data class LiveOption(val shorter: Boolean, val sleeve: String, val fit: Verdict.Fits?, val message: String)

internal data class Outline(val id: String, val outline: PolygonUm)

internal object LivePlanning {
    private val drafter by lazy { TemplateDrafter.bundledPlainDartedBlouse() }
    private val gap = Um(3_000)
    private val guard = Um(10_000)
    private val grid = Um(10_000)

    suspend fun solve(input: TapeInput): List<LiveOption> = withContext(Dispatchers.Default) {
        if (input.order(false) == null) return@withContext emptyList()
        val choices = if (input.alternate.isBlank()) listOf(false) else listOf(false, true)
        choices.map { shorter ->
            val size = if (shorter) input.alternate else input.values.getValue(OrderField.SLEEVE_LENGTH)
            val sleeve = checkNotNull(quarterInput(size)).text
            val problem = problem(input, shorter)
                ?: return@map LiveOption(shorter, sleeve, null, "Check these measurements")
            val result = BitLayoutSolver().decide(problem, Budget(8000, 200_000))
            val fit = (result as? Verdict.Fits)?.takeIf { verified(problem, it) != null }
            LiveOption(shorter, sleeve, fit, if (fit != null) "Fits" else "Undecided")
        }
    }

    fun replay(input: TapeInput, option: LiveOption): List<Outline>? {
        val problem = problem(input, option.shorter) ?: return null
        val size = if (option.shorter) input.alternate else input.values[OrderField.SLEEVE_LENGTH] ?: return null
        if (quarterInput(size)?.text != option.sleeve) return null
        return verified(problem, option.fit ?: return null)
    }

    private fun problem(input: TapeInput, shorter: Boolean): Problem? {
        val order = input.order(shorter) ?: return null
        val draft = drafter.draft(order) as? DraftResult.Drafted ?: return null
        val pieces = draft.pieces.associateBy { it.id.value }
        if (pieces.size != 4 || draft.pieces.size != 4) return null
        val halves = listOf("front", "back").map { id ->
            val piece = pieces[id] ?: return null
            val turns = piece.turns intersect setOf(Turn.DEG_0, Turn.DEG_180)
            (draftFoldHalf(piece, emptyList(), turns, emptyList()) as? FoldInput.Ready)?.value ?: return null
        }
        // A single layer needs both sleeves, with a common turn. The bodices must be unfolded before solving.
        val turns = setOf(Turn.DEG_0)
        val pair = draftFoldPair(
            pieces["sleeve_r"] ?: return null, pieces["sleeve"] ?: return null,
            turns, turns, emptyList(), emptyList(),
        ) as? FoldInput.Ready ?: return null
        val x = Um(input.length.toLong() * 1000)
        val y = Um(input.width.toLong() * 1000)
        val zero = Um(0)
        val cloth = PolygonUm(listOf(PointUm(zero, zero), PointUm(x, zero), PointUm(x, y), PointUm(zero, y)))
        val stock = Problem(
            cloth, emptyList(), List(4) { guard }, emptyList(), emptyList(), PrintRepeat.None,
            halves + pair.value.map { it.copy(pairOf = null) }, gap, grid, emptyList(),
        )
        return (unfoldFlatFoldPieces(stock) as? FoldInput.Ready)?.value
    }

    private fun verified(problem: Problem, fit: Verdict.Fits): List<Outline>? {
        val layout = fit.layout
        if (fit.basis.proof != Proof.SAFE_LAYOUT || fit.scheme != FoldScheme.FLAT ||
            layout.foldLines.isNotEmpty() || layout.stripDepth != null || layout.placements.size != 4 ||
            fit.basis.guard != guard || fit.basis.pieceGap != gap || fit.basis.grid != grid
        ) {
            return null
        }
        val stock = PolygonRegionUm(problem.cloth)
        val placed = mutableListOf<PolygonRegionUm>()
        return problem.pieces.map { piece ->
            val pose = layout.placements.singleOrNull { it.pieceId == piece.id } ?: return null
            if (pose.mirrored || pose.layers != 1 || pose.turn !in piece.turns) return null
            val transform = TransformUm(pose.turn, VecUm(pose.at.x, pose.at.y))
            val ring = (transform.apply(piece.cutLine) as? TransformResult.Success)?.value ?: return null
            val region = PolygonRegionUm(ring)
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
