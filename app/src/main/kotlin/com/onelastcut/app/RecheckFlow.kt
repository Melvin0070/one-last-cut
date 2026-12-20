package com.onelastcut.app

import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.Layout
import com.onelastcut.core.model.OptionBoard
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.ReadHints
import com.onelastcut.core.model.RectifiedPlan
import com.onelastcut.core.model.Refused
import com.onelastcut.core.model.StaleResult
import com.onelastcut.core.model.Still
import com.onelastcut.core.model.VariantId
import com.onelastcut.core.model.Verdict
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.flow.last

/** What the tailor was marking when the after-cut photo was taken. */
internal data class CuttingPlan(
    val before: ClothRecord,
    val order: Order,
    val variantId: VariantId,
    val layout: Layout,
    val done: Set<PieceId>,
)

/** The S16 outcomes of the UX spec. Each one maps to exactly one header and primary action. */
internal sealed interface RecheckOutcome {
    data class StillFits(val done: Set<PieceId>, val next: PieceId) : RecheckOutcome
    data class PiecesMoved(val done: Set<PieceId>, val layout: Layout, val board: OptionBoard) : RecheckOutcome

    /** Marking locks: the customer has to approve again (US-705). */
    data class PlanMustChange(val done: Set<PieceId>, val board: OptionBoard) : RecheckOutcome

    /** Every variant on the new board is a proven NO FIT from a complete search. */
    data class NothingFits(val done: Set<PieceId>, val board: OptionBoard) : RecheckOutcome

    /** Nothing fits on this search, but at least one verdict is not proven: shown as NOT DECIDED, never NO FIT. */
    data class NotDecided(val done: Set<PieceId>, val board: OptionBoard) : RecheckOutcome
    data class AllCut(val done: Set<PieceId>) : RecheckOutcome
    data class CutNotFound(val refusal: Refused?) : RecheckOutcome
}

internal data class RecheckRun(val outcome: RecheckOutcome, val reran: Boolean, val elapsed: Duration) {
    /** Mid-range shutter-to-verdict target from the performance doc. A design target, not a measured figure. */
    val withinBudget get() = elapsed < BUDGET

    companion object {
        val BUDGET = 5.seconds
    }
}

/**
 * Re-check after a cut (T-708): photo, read against the previous record, match the cut, and re-run the board only
 * when the cloth changed or a new flaw appeared. Built on the public interfaces in [AppGraph]; writes no events.
 */
internal class RecheckFlow(private val graph: AppGraph, private val time: TimeSource = TimeSource.Monotonic) {
    suspend fun recheck(still: Still, plan: CuttingPlan): RecheckRun {
        val start = time.markNow()
        val outcome = run(still, plan)
        return RecheckRun(outcome.first, outcome.second, start.elapsedNow())
    }

    private suspend fun run(still: Still, plan: CuttingPlan): Pair<RecheckOutcome, Boolean> {
        val rectified = when (val result = graph.rectifier.rectify(still, graph.survey)) {
            is RectifiedPlan -> result
            is Refused -> return RecheckOutcome.CutNotFound(result) to false
        }
        val after = read(rectified, plan) ?: return RecheckOutcome.CutNotFound(null) to false
        val cut = graph.cutVerifier.check(plan.layout, plan.before, after).map { it.pieceId }.toSet()
        if (cut.isEmpty() || cut.all { it in plan.done }) return RecheckOutcome.CutNotFound(null) to false

        val done = plan.done + cut
        val remaining = plan.layout.placements.map { it.pieceId }.filterNot { it in done }
        if (remaining.isEmpty()) return RecheckOutcome.AllCut(done) to false

        // The stale check wants the plan's outline minus the pieces cut (capture and measurement, section 9).
        val fresh = plan.layout.placements.filter { it.pieceId in cut && it.pieceId !in plan.done }
        val expected = plan.before.copy(
            holes = plan.before.holes + fresh.mapNotNull { graph.cutLines.hole(it, plan.before) },
        )
        val stale = graph.staleCheck.compare(expected, after, rectified.baseGuard)
        val newFlaws = after.flaws.map { it.id } - plan.before.flaws.map { it.id }.toSet()
        if (stale !is StaleResult.Changed && newFlaws.isEmpty()) {
            return RecheckOutcome.StillFits(done, remaining.first()) to false
        }

        val board = graph.planner.board(after, plan.order.copy(done = done), rectified.baseGuard).last()
        return classify(board, plan, done, remaining) to true
    }

    private fun classify(
        board: OptionBoard,
        plan: CuttingPlan,
        done: Set<PieceId>,
        remaining: List<PieceId>,
    ): RecheckOutcome {
        val same = board.variants.firstOrNull { it.variant.id == plan.variantId }?.verdict
        if (same is Verdict.Fits) {
            val kept = plan.layout.placements.filter { it.pieceId in remaining }
            val now = same.layout.placements.filter { it.pieceId in remaining }
            return if (kept.toSet() == now.toSet()) {
                RecheckOutcome.StillFits(done, remaining.first())
            } else {
                RecheckOutcome.PiecesMoved(done, same.layout, board)
            }
        }
        val anyFit = board.variants.any { it.verdict is Verdict.Fits || it.verdict is Verdict.FitsWithJoin }
        val provenNone = board.variants.isNotEmpty() &&
            board.variants.all { it.verdict is Verdict.NoFit && it.verdict.basis.proof == Proof.NONE_ANYWHERE }
        return when {
            anyFit -> RecheckOutcome.PlanMustChange(done, board)
            provenNone -> RecheckOutcome.NothingFits(done, board)
            else -> RecheckOutcome.NotDecided(done, board)
        }
    }

    private suspend fun read(rectified: RectifiedPlan, plan: CuttingPlan): ClothRecord? {
        val hints = ReadHints(plan.before.captureMode, plan.before, matPresent = true, plannedLayout = plan.layout)
        val session = graph.readers.getValue(plan.before.captureMode).open(rectified, hints)
        return try {
            session.result.value as? ClothRecord
        } finally {
            session.close()
        }
    }
}
