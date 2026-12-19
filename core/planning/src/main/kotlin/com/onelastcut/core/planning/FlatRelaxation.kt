package com.onelastcut.core.planning

import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.Change
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.solver.BitLayoutSolver
import kotlin.time.TimeSource

/** Caller authorization of one crosswise orientation for this piece, not permission to reverse it. */
data class CrossGrainPermission(val change: Change.AllowCrossGrain, val turn: Turn)

sealed interface FlatRelaxation {
    data class Checked(
        val baseline: FlatSolve,
        val probe: FlatSolve?,
        val selection: RelaxationSelection,
    ) : FlatRelaxation

    data class Unsupported(val reason: String) : FlatRelaxation
    data object InvalidBudget : FlatRelaxation

    /** No in-budget baseline verdict is available. */
    data object BudgetExhausted : FlatRelaxation
}

/** Checks only a supplied flat, unjoined problem, not every possible mode of the order. The caller
 * must authorize [permission] for the fabric, print and shop rules. Print repeat is metadata here:
 * any required print matching must be a link (which this scope rejects).
 *
 * The unchanged problem is solved first. Only a continuous miss authorizes a probe. Adding a turn
 * keeps every previous layout legal: only the named piece's turn set grows, with its original cut
 * line and every constraint still in force. The conclusion is for this one permission, not a
 * minimum across pieces, directions or change types. Keep the probe with the verdict: the model
 * change names the piece but does not carry the permitted turn. Do not mutate [problem] during
 * submission. Baseline and probe share the same time and node budget.
 */
suspend fun checkFlatRelaxation(problem: Problem, permission: CrossGrainPermission, budget: Budget): FlatRelaxation =
    checkFlatRelaxation(problem, permission, budget, TimeSource.Monotonic)

internal suspend fun checkFlatRelaxation(
    problem: Problem,
    permission: CrossGrainPermission,
    budget: Budget,
    timeSource: TimeSource,
): FlatRelaxation {
    val run = FlatSolveRun(budget, timeSource.markNow(), BitLayoutSolver())
    checkFlatCancellation()
    if (!run.validBudget) return FlatRelaxation.InvalidBudget
    val unchanged = problem.flatSnapshot()
        ?: return FlatRelaxation.Unsupported("Flat relaxation requires unique pieces without links, folds or pairs")
    val relaxed = unchanged.withCrossGrain(permission)
        ?: return FlatRelaxation.Unsupported(
            "Cross-grain permission must add a named quarter turn to a grainwise-only piece",
        )
    val baseline = run.solve(unchanged) ?: return FlatRelaxation.BudgetExhausted
    if (baseline.verdict !is Verdict.NoFit || baseline.verdict.basis.proof != Proof.NONE_ANYWHERE) {
        return FlatRelaxation.Checked(baseline, null, RelaxationSelection.Inconclusive)
    }

    val probe = run.solve(relaxed) ?: return FlatRelaxation.Checked(baseline, null, RelaxationSelection.Inconclusive)
    val selection = smallestRelaxation(baseline.verdict, CertifiedMonotoneFamily(listOf(permission.change))) {
        probe.verdict
    }
    checkFlatCancellation()
    return FlatRelaxation.Checked(baseline, probe, selection)
}

internal fun Problem.withCrossGrain(permission: CrossGrainPermission): Problem? {
    val piece = pieces.firstOrNull { it.id == permission.change.pieceId } ?: return null
    if (!permission.turn.crosswise || piece.turns.isEmpty() || piece.turns.any { it.crosswise }) return null
    val relaxed = piece.copy(turns = (piece.turns + permission.turn).frozenSet())
    return copy(pieces = pieces.map { if (it.id == piece.id) relaxed else it }.frozenList())
}

private val Turn.crosswise: Boolean get() = this == Turn.DEG_90 || this == Turn.DEG_270
