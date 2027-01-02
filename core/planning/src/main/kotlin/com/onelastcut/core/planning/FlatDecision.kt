package com.onelastcut.core.planning

import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.Layout
import com.onelastcut.core.model.LayoutSolver
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.SearchBasis
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.solver.BitLayoutSolver
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException

/** Which step settled an option. The studio shows it: a size refusal, a row layout and a search are not the same. */
enum class PlanRoute { SIZE, ROWS, GRID, JOIN }

internal data class RoutedVerdict(val verdict: Verdict, val route: PlanRoute)

/**
 * One flat problem, cheapest proof first: size alone, then rows, then the full search over every allowed turn.
 * As a [LayoutSolver] it returns the first verified answer; [route] also looks for a more forgiving layout.
 */
internal class FlatDecision(
    private val search: LayoutSolver = BitLayoutSolver(),
    private val alternative: LayoutSolver? = BitLayoutSolver(push = false),
    private val rankingMillis: Long = RANKING_MILLIS,
) : LayoutSolver {
    override suspend fun decide(
        problem: Problem,
        budget: Budget,
    ): Verdict = route(problem, budget, rank = false).verdict

    suspend fun route(problem: Problem, budget: Budget, rank: Boolean = true): RoutedVerdict {
        val start = TimeSource.Monotonic.markNow()
        return try {
            settle(problem, budget, start, rank)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: RuntimeException) {
            val basis = problem.basis(Proof.INCOMPLETE, 0, start)
            RoutedVerdict(Verdict.Unresolved(basis, "Planner failed: ${failure.javaClass.simpleName}"), PlanRoute.GRID)
        }
    }

    private suspend fun settle(problem: Problem, budget: Budget, start: TimeMark, rank: Boolean): RoutedVerdict {
        checkFlatCancellation()
        problem.sizeShortfall()?.let {
            val basis = problem.basis(Proof.NONE_ANYWHERE, 0, start)
            return RoutedVerdict(Verdict.NoFit(basis, listOf(it)), PlanRoute.SIZE)
        }
        val rows = problem.rowLayouts()
        if (rows.shortestFirst.isNotEmpty()) {
            val basis = problem.basis(Proof.SAFE_LAYOUT, rows.nodes, start).copy(turns = setOf(Turn.DEG_0))
            val kept = if (rank) rows.shortestFirst else rows.shortestFirst.take(1)
            val fits = kept.map { problem.checkedFit(it, basis) ?: return failedCheck(basis, PlanRoute.ROWS) }
            return RoutedVerdict(mostForgiving(fits), PlanRoute.ROWS)
        }
        checkFlatCancellation()
        val found = search.decide(problem, budget)
        // The solver reports an interrupted search as undecided. End the plan instead of publishing that.
        checkFlatCancellation()
        val verdict = when (found) {
            is Verdict.Fits -> {
                val first = problem.checkedFit(found) ?: return failedCheck(found.basis, PlanRoute.GRID)
                if (rank) mostForgiving(listOfNotNull(first, problem.another(budget, found, start))) else first
            }
            is Verdict.NoFit -> found.takeIf { it.basis.proof == Proof.NONE_ANYWHERE }
            is Verdict.Tight -> found.takeIf { it.basis.proof == Proof.NONE_ON_GRID }
            is Verdict.Unresolved -> found
            is Verdict.FitsWithJoin -> null
        }
        return RoutedVerdict(verdict ?: undecided(found.basis, "Search returned no proof"), PlanRoute.GRID)
    }

    /** Spec section 9 searches on for up to 300 ms after the first layout. A miss here changes nothing. */
    private suspend fun Problem.another(budget: Budget, first: Verdict.Fits, start: TimeMark): Verdict.Fits? {
        val engine = alternative ?: return null
        val left = Budget(
            minOf(rankingMillis, budget.millis - start.elapsedNow().inWholeMilliseconds),
            budget.nodes - first.basis.nodes,
        )
        if (left.millis <= 0 || left.nodes <= 0) return null
        val other = engine.decide(this, left)
        checkFlatCancellation()
        return (other as? Verdict.Fits)?.let { checkedFit(it) }
    }

    private fun Problem.checkedFit(fit: Verdict.Fits) =
        if (fit.basis.proof == Proof.SAFE_LAYOUT &&
            fit.scheme == FoldScheme.FLAT
        ) {
            checkedFit(fit.layout, fit.basis)
        } else {
            null
        }

    private fun Problem.checkedFit(layout: Layout, basis: SearchBasis): Verdict.Fits? {
        val placed = placedCutLines(layout) ?: return null
        val clearance = residualClearance(placed) ?: return null
        return Verdict.Fits(layout, FoldScheme.FLAT, clearance, endStrip(placed), basis)
    }

    private fun failedCheck(basis: SearchBasis, route: PlanRoute) =
        RoutedVerdict(undecided(basis, "Layout failed the exact check"), route)
}

/** The first layout stays when the evidence cannot separate them: tape offsets are unknown before marking. */
private fun mostForgiving(fits: List<Verdict.Fits>): Verdict.Fits {
    val candidates = fits.distinctBy { it.layout }.map { LayoutCandidate(it, null) }
    val best = rankLayouts(candidates, CLEARANCE_TARGET, listOf(FoldScheme.FLAT)) as? LayoutRanking.Best
    return best?.candidate?.verdict as? Verdict.Fits ?: fits.first()
}

internal fun undecided(basis: SearchBasis, reason: String) =
    Verdict.Unresolved(basis.copy(proof = Proof.INCOMPLETE), reason)

internal fun Problem.basis(proof: Proof, nodes: Long, start: TimeMark) = SearchBasis(
    grid, pieces.flatMap { it.turns }.toSet(), edgeGuard.maxByOrNull { it.value } ?: Um(0), pieceGap, proof, 0, nodes,
    start.elapsedNow().inWholeMilliseconds,
)

/** Residual clearance worth paying cloth for (solver spec, section 9). */
internal val CLEARANCE_TARGET = Um(5_000)
internal const val RANKING_MILLIS = 300L
