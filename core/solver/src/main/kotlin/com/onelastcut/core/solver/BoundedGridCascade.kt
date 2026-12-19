package com.onelastcut.core.solver

import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.SearchBasis
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** Invoked stage verdicts in order for the run log. Node counts and elapsed time are cumulative. */
class GridCascadeResult internal constructor(val verdict: Verdict, stages: List<Verdict>) {
    val stages: List<Verdict> = stages.frozenList()
}

/** Only a verified witness replaces the foreground verdict. The refinement itself is kept for the run log. */
class BackgroundGridResult internal constructor(val foreground: GridCascadeResult, val refinement: Verdict?) {
    val verdict: Verdict get() = (refinement as? Verdict.Fits) ?: foreground.verdict
}

/**
 * Opt-in flat solve starting at 10 mm. Only a completed coarse Tight triggers the 5 mm stage.
 * A refused 5 mm stage is Unresolved, with the coarse Tight retained only in the stage log.
 * Cautious and generous run sequentially by default. [parallelStages] opts into a same-grid race
 * at 10 and 5 mm. The 2.5 mm exact-lattice refinement is unchanged.
 */
class BoundedGridCascade(private val parallelStages: Boolean = false) {
    private val kernel = BitLayoutSolver()

    /** Input collections must not be changed while the initial snapshot is taken. */
    suspend fun decide(
        problem: Problem,
        budget: Budget,
        bandReferences: List<BandReferenceSegment> = emptyList(),
    ): GridCascadeResult {
        val context = coroutineContext
        return foreground(problem, Limit(budget) { !context.isActive }, bandReferences).result.also {
            if (parallelStages) context.ensureActive()
        }
    }

    /**
     * Publishes the normal cascade result in the caller's context before starting any 2.5 mm work.
     * Only a completed 5 mm Tight starts an exact-lattice pass on [Dispatchers.Default]. The single
     * budget includes preparation, [onForeground] and dispatch time. The caller owns cancellation:
     * cancelling its coroutine stops refinement without publishing an upgrade or retracting the foreground.
     * Input collections must not change during the initial snapshot.
     */
    suspend fun decideWithBackgroundRefinement(
        problem: Problem,
        budget: Budget,
        bandReferences: List<BandReferenceSegment> = emptyList(),
        onForeground: (GridCascadeResult) -> Unit,
    ): BackgroundGridResult {
        val context = coroutineContext
        val limit = Limit(budget) { !context.isActive }
        val (foreground, input) = foreground(problem, limit, bandReferences)
        if (parallelStages) context.ensureActive()
        onForeground(foreground)
        val refinement = input?.let {
            withContext(Dispatchers.Default) {
                kernel.refineOnExactGrid(it.problem.copy(grid = Um(2_500)), limit, it.references)
            }.also { context.ensureActive() }
        }
        return BackgroundGridResult(foreground, refinement)
    }

    internal fun decide(
        problem: Problem,
        limit: Limit,
        bandReferences: List<BandReferenceSegment>,
        solveStage: (Problem, Limit, List<BandReferenceSegment>) -> Verdict = kernel::decide,
    ): GridCascadeResult = runForeground(problem, limit, bandReferences, solveStage).result

    private suspend fun foreground(
        problem: Problem,
        limit: Limit,
        bandReferences: List<BandReferenceSegment>,
    ): ForegroundRun = runForeground(problem, limit, bandReferences) { stage, shared, references ->
        if (parallelStages) {
            parallelGridStage(stage, shared) { kind, local -> kernel.searchBranch(stage, local, references, kind) }
        } else {
            kernel.decide(stage, shared, references)
        }
    }

    private class Snapshot(val problem: Problem, val references: List<BandReferenceSegment>)

    private data class ForegroundRun(val result: GridCascadeResult, val refinementInput: Snapshot? = null)

    private inline fun runForeground(
        problem: Problem,
        limit: Limit,
        bandReferences: List<BandReferenceSegment>,
        solveStage: (Problem, Limit, List<BandReferenceSegment>) -> Verdict,
    ): ForegroundRun {
        val stages = mutableListOf<Verdict>()
        var snapshot: Problem? = null
        var grid = problem.grid
        val unresolved = { reason: String ->
            val basis = SearchBasis(
                grid, snapshot?.pieces?.flatMap { it.turns }.orEmpty().frozenSet(),
                snapshot?.edgeGuard?.maxByOrNull { it.value } ?: Um(0),
                problem.pieceGap, Proof.INCOMPLETE, 0, limit.nodes, limit.elapsedMillis(),
            )
            ForegroundRun(GridCascadeResult(Verdict.Unresolved(basis, reason), stages))
        }
        return try {
            limit.poll()
            requireSolver(grid == Um(10_000), "Cascade must start at 10 mm")
            val stable = problem.cascadeSnapshot(limit)
            val references = bandReferences.cascadeCopy(limit, 64)
            snapshot = stable
            limit.poll()
            val coarse = solveStage(stable, limit, references)
            // A stage can finish on its last node, but cancellation or time expiry still veto its proof.
            if (coarse !is Verdict.Unresolved) limit.poll()
            stages += coarse
            if (coarse is Verdict.Tight) {
                grid = Um(5_000)
                limit.requireRemainingNodes()
                val fine = solveStage(stable.copy(grid = grid), limit, references)
                if (fine !is Verdict.Unresolved) limit.poll()
                stages += fine
                ForegroundRun(
                    GridCascadeResult(fine, stages),
                    if (fine is Verdict.Tight) Snapshot(stable, references) else null,
                )
            } else {
                ForegroundRun(GridCascadeResult(coarse, stages))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (refusal: Refusal) {
            unresolved(refusal.message ?: "Cascade refused")
        } catch (failure: RuntimeException) {
            unresolved("Cascade failed: ${failure.javaClass.simpleName}")
        }
    }
}

private fun Problem.cascadeSnapshot(limit: Limit): Problem {
    // Unsupported constraints are rejected instead of copying them into a different problem.
    requireSolver(
        repeat == PrintRepeat.None && links.isEmpty(),
        "Print repeats and links are unsupported by the cascade",
    )
    requireSolver(holes.size <= 64 && flaws.size <= 64 && holes.size + flaws.size <= 64, "Input size cap")
    fun polygon(ring: PolygonUm) = ring.copy(vertices = ring.vertices.cascadeCopy(limit, 128))
    return copy(
        cloth = polygon(cloth),
        holes = holes.cascadeCopy(limit, 64, ::polygon),
        edgeGuard = edgeGuard.cascadeCopy(limit, 65 * 128),
        flaws = flaws.cascadeCopy(limit, 64, ::polygon),
        bands = bands.cascadeCopy(limit, 64) { it.copy(polygon = polygon(it.polygon)) },
        pieces = pieces.cascadeCopy(limit, 32) { piece ->
            requireSolver(piece.fold == null && piece.pairOf == null, "Fold and pair constraints are unsupported")
            piece.copy(
                cutLine = polygon(piece.cutLine),
                turns = piece.turns.frozenSet(),
                borderEdges = piece.borderEdges.cascadeCopy(limit, 128),
            )
        },
        links = emptyList(),
    )
}

private fun <T> List<T>.cascadeCopy(limit: Limit, cap: Int): List<T> = cascadeCopy(limit, cap) { it }

private fun <T, R> List<T>.cascadeCopy(limit: Limit, cap: Int, transform: (T) -> R): List<R> {
    limit.poll()
    requireSolver(size <= cap, "Input collection exceeds cascade cap")
    return map {
        limit.poll()
        transform(it)
    }.frozenList()
}
