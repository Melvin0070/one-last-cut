package com.onelastcut.core.planning

import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.LayoutSolver
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.solver.BitLayoutSolver
import java.util.Collections
import kotlin.coroutines.coroutineContext
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import kotlinx.coroutines.ensureActive

/** The solver verdict, including its actual witness, bound to the exact problem that produced it. */
data class FlatSolve(val problem: Problem, val verdict: Verdict)

/** Evidence for the supplied flat, unjoined problem only, not an order or option-board verdict. */
sealed interface FlatShortfall {
    data class Checked(
        val baseline: FlatSolve,
        val probes: List<FlatSolve>,
        /** Only a proven baseline miss can have a diagnosis. */
        val diagnosis: ShortfallDetection?,
    ) : FlatShortfall

    data class Unsupported(val reason: String) : FlatShortfall
    data object InvalidBudget : FlatShortfall

    /** No in-budget baseline verdict is available. */
    data object BudgetExhausted : FlatShortfall
}

/** Solves the unchanged flat problem, then diagnoses a proven miss by deleting pieces only.
 * The clause permitting deletion is structural: piece-local rules still apply unchanged and the
 * pair gap only constrains pairs that remain. Links, fold marks and twins invalidate that argument.
 * Print repeat is metadata here. Print matching must be expressed as a link and is not solved here.
 * [budget] is shared across the baseline and all probes. [maxProbes] counts only new subset solves.
 * Callers must not mutate [problem] while it is being submitted. Stored evidence is independent
 * of caller-owned collections after submission.
 */
suspend fun checkFlatShortfall(problem: Problem, budget: Budget, maxProbes: Int): FlatShortfall =
    checkFlatShortfall(problem, budget, maxProbes, BitLayoutSolver(), TimeSource.Monotonic)

internal suspend fun checkFlatShortfall(
    problem: Problem,
    budget: Budget,
    maxProbes: Int,
    solver: LayoutSolver,
    timeSource: TimeSource,
): FlatShortfall {
    val start = timeSource.markNow()
    coroutineContext.ensureActive()
    val timeLimit = budget.millis.milliseconds
    if (budget.millis < 0 || timeLimit.isInfinite() || budget.nodes < 0 || maxProbes < 0) {
        return FlatShortfall.InvalidBudget
    }
    val links = problem.links.toList()
    val suppliedPieces = problem.pieces.toList()
    if (links.isNotEmpty() || suppliedPieces.any { it.fold != null || it.pairOf != null }) {
        return FlatShortfall.Unsupported("Flat deletion cannot certify links, folds or pairs")
    }
    val pieces = suppliedPieces.map { it.id }
    if (pieces.isEmpty() || pieces.toSet().size != pieces.size) {
        return FlatShortfall.Unsupported("Flat deletion requires nonempty, unique piece IDs")
    }
    val unchanged = problem.copy(
        cloth = problem.cloth.snapshot(),
        holes = problem.holes.map(PolygonUm::snapshot).frozenList(),
        edgeGuard = problem.edgeGuard.frozenList(),
        flaws = problem.flaws.map(PolygonUm::snapshot).frozenList(),
        bands = problem.bands.map { it.copy(polygon = it.polygon.snapshot()) }.frozenList(),
        pieces = suppliedPieces.map {
            it.copy(
                cutLine = it.cutLine.snapshot(),
                turns = it.turns.frozenSet(),
                borderEdges = it.borderEdges.frozenList(),
            )
        }.frozenList(),
        links = emptyList(),
    )

    var nodesLeft = budget.nodes
    suspend fun solve(input: Problem): FlatSolve? {
        coroutineContext.ensureActive()
        val millisLeft = (timeLimit - start.elapsedNow()).inWholeMilliseconds
        if (nodesLeft <= 0 || millisLeft <= 0) return null
        val verdict = solver.decide(input, Budget(millisLeft, nodesLeft))
        coroutineContext.ensureActive()
        if (verdict.basis.nodes !in 0..nodesLeft || start.elapsedNow() >= timeLimit) return null
        nodesLeft -= verdict.basis.nodes
        return FlatSolve(input, verdict.snapshot())
    }

    val baseline = solve(unchanged) ?: return FlatShortfall.BudgetExhausted
    if (baseline.verdict !is Verdict.NoFit || baseline.verdict.basis.proof != Proof.NONE_ANYWHERE) {
        return FlatShortfall.Checked(baseline, emptyList(), null)
    }
    val probes = mutableListOf<FlatSolve>()
    val diagnosis =
        detectShortfallWithin(pieces, baseline.verdict, ShortfallBudget(maxProbes, timeLimit), start) { retained, _ ->
            val subset = unchanged.copy(pieces = unchanged.pieces.filter { it.id in retained }.frozenList())
            val result = solve(subset)
                ?: return FlatShortfall.Checked(baseline, probes.frozenList(), ShortfallDetection.BudgetExhausted)
            probes += result
            result.verdict
        }
    coroutineContext.ensureActive()
    val storedDiagnosis = if (diagnosis is ShortfallDetection.IrreducibleConflict) {
        diagnosis.copy(pieces = diagnosis.pieces.frozenSet())
    } else {
        diagnosis
    }
    return FlatShortfall.Checked(baseline, probes.frozenList(), storedDiagnosis)
}

private fun PolygonUm.snapshot() = copy(vertices = vertices.frozenList())

private fun Verdict.snapshot(): Verdict {
    val storedBasis = basis.copy(turns = basis.turns.frozenSet())
    if (this is Verdict.FitsWithJoin || (this is Verdict.Fits && scheme != FoldScheme.FLAT)) {
        return Verdict.Unresolved(storedBasis.copy(proof = Proof.INCOMPLETE), "Witness outside flat scope")
    }
    return when (this) {
        is Verdict.Fits -> copy(
            layout = layout.copy(
                placements = layout.placements.frozenList(),
                foldLines = layout.foldLines.frozenList(),
            ),
            basis = storedBasis,
        )
        is Verdict.NoFit -> copy(basis = storedBasis, diagnostics = diagnostics.frozenList())
        is Verdict.Tight -> copy(basis = storedBasis, diagnostics = diagnostics.frozenList())
        is Verdict.Unresolved -> copy(basis = storedBasis)
    }
}

private fun <T> Collection<T>.frozenList(): List<T> = Collections.unmodifiableList(ArrayList(this))
private fun <T> Collection<T>.frozenSet(): Set<T> = Collections.unmodifiableSet(LinkedHashSet(this))
