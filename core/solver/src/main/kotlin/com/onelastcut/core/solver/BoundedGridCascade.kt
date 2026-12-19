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
import kotlinx.coroutines.isActive

/** Invoked stage verdicts in order for the run log. Node counts and elapsed time are cumulative. */
class GridCascadeResult internal constructor(val verdict: Verdict, stages: List<Verdict>) {
    val stages: List<Verdict> = stages.frozenList()
}

/**
 * Opt-in flat solve starting at 10 mm. Only a completed coarse Tight triggers the 5 mm stage.
 * A refused refinement is Unresolved, with the coarse Tight retained only in the stage log.
 * Cautious and generous run sequentially in each stage. There is no 2.5 mm background pass.
 */
class BoundedGridCascade {
    private val kernel = BitLayoutSolver()

    /** Input collections must not be changed while the initial snapshot is taken. */
    suspend fun decide(
        problem: Problem,
        budget: Budget,
        bandReferences: List<BandReferenceSegment> = emptyList(),
    ): GridCascadeResult {
        val context = coroutineContext
        return decide(problem, Limit(budget) { !context.isActive }, bandReferences)
    }

    internal fun decide(
        problem: Problem,
        limit: Limit,
        bandReferences: List<BandReferenceSegment>,
        solveStage: (Problem, Limit, List<BandReferenceSegment>) -> Verdict = kernel::decide,
    ): GridCascadeResult {
        val stages = mutableListOf<Verdict>()
        var snapshot: Problem? = null
        var grid = problem.grid
        fun unresolved(reason: String): GridCascadeResult {
            val basis = SearchBasis(
                grid, snapshot?.pieces?.flatMap { it.turns }.orEmpty().frozenSet(),
                snapshot?.edgeGuard?.maxByOrNull { it.value } ?: Um(0),
                problem.pieceGap, Proof.INCOMPLETE, 0, limit.nodes, limit.elapsedMillis(),
            )
            return GridCascadeResult(Verdict.Unresolved(basis, reason), stages)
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
                GridCascadeResult(fine, stages)
            } else {
                GridCascadeResult(coarse, stages)
            }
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
