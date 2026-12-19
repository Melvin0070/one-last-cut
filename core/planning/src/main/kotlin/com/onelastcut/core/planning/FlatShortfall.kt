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
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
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
    val run = FlatSolveRun(budget, timeSource.markNow(), solver)
    checkFlatCancellation()
    if (!run.validBudget || maxProbes < 0) return FlatShortfall.InvalidBudget
    val unchanged = problem.flatSnapshot()
        ?: return FlatShortfall.Unsupported("Flat deletion requires unique pieces without links, folds or pairs")
    val pieces = unchanged.pieces.map { it.id }

    val baseline = run.solve(unchanged) ?: return FlatShortfall.BudgetExhausted
    if (baseline.verdict !is Verdict.NoFit || baseline.verdict.basis.proof != Proof.NONE_ANYWHERE) {
        return FlatShortfall.Checked(baseline, emptyList(), null)
    }
    val probes = mutableListOf<FlatSolve>()
    val diagnosis =
        detectShortfallWithin(pieces, baseline.verdict, ShortfallBudget(maxProbes, run.timeLimit), run.start) {
                retained,
                _,
            ->
            val subset = unchanged.copy(pieces = unchanged.pieces.filter { it.id in retained }.frozenList())
            val result = run.solve(subset)
                ?: return FlatShortfall.Checked(baseline, probes.frozenList(), ShortfallDetection.BudgetExhausted)
            probes += result
            result.verdict
        }
    checkFlatCancellation()
    val storedDiagnosis = if (diagnosis is ShortfallDetection.IrreducibleConflict) {
        diagnosis.copy(pieces = diagnosis.pieces.frozenSet())
    } else {
        diagnosis
    }
    return FlatShortfall.Checked(baseline, probes.frozenList(), storedDiagnosis)
}

internal fun Problem.flatSnapshot(): Problem? {
    val suppliedPieces = pieces.toList()
    if (links.isNotEmpty() || suppliedPieces.any { it.fold != null || it.pairOf != null } ||
        suppliedPieces.isEmpty() || suppliedPieces.map { it.id }.toSet().size != suppliedPieces.size
    ) {
        return null
    }
    return copy(
        cloth = cloth.snapshot(),
        holes = holes.map(PolygonUm::snapshot).frozenList(),
        edgeGuard = edgeGuard.frozenList(),
        flaws = flaws.map(PolygonUm::snapshot).frozenList(),
        bands = bands.map { it.copy(polygon = it.polygon.snapshot()) }.frozenList(),
        pieces = suppliedPieces.map {
            it.copy(
                cutLine = it.cutLine.snapshot(),
                turns = it.turns.frozenSet(),
                borderEdges = it.borderEdges.frozenList(),
            )
        }.frozenList(),
        links = emptyList(),
    )
}

/** Counts work against a single deadline and node allotment, not independent per-solve budgets. */
internal class FlatSolveRun(
    budget: Budget,
    val start: TimeMark,
    private val solver: LayoutSolver,
) {
    val timeLimit: Duration = budget.millis.milliseconds
    val validBudget = budget.millis >= 0 && !timeLimit.isInfinite() && budget.nodes >= 0
    private var nodesLeft = budget.nodes

    suspend fun solve(input: Problem, engine: LayoutSolver = solver, maxMillis: Long = Long.MAX_VALUE): FlatSolve? {
        checkFlatCancellation()
        val millisLeft = minOf((timeLimit - start.elapsedNow()).inWholeMilliseconds, maxMillis)
        if (nodesLeft <= 0 || millisLeft <= 0) return null
        val verdict = engine.decide(input, Budget(millisLeft, nodesLeft))
        checkFlatCancellation()
        if (verdict.basis.nodes !in 0..nodesLeft) return null
        nodesLeft -= verdict.basis.nodes
        val evidence = FlatSolve(input, verdict.snapshot())
        return evidence.takeIf { start.elapsedNow() < timeLimit }
    }
}

internal suspend fun checkFlatCancellation() {
    coroutineContext.ensureActive()
    // BitLayoutSolver reports interrupted work as unresolved. End the run, not just that solve.
    if (Thread.currentThread().isInterrupted) throw CancellationException("Flat search interrupted")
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

internal fun <T> Collection<T>.frozenList(): List<T> = Collections.unmodifiableList(ArrayList(this))
internal fun <T> Collection<T>.frozenSet(): Set<T> = Collections.unmodifiableSet(LinkedHashSet(this))
