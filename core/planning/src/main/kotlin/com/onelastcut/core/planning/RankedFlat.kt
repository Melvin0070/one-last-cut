package com.onelastcut.core.planning

import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.RasterBuild
import com.onelastcut.core.geometry.RasterFlaw
import com.onelastcut.core.geometry.RasterGrid
import com.onelastcut.core.geometry.RemnantResult
import com.onelastcut.core.geometry.TransformResult
import com.onelastcut.core.geometry.TransformUm
import com.onelastcut.core.geometry.largestFreeRectangle
import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.RectUm
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VecUm
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.solver.BitLayoutSolver
import kotlin.time.TimeSource

sealed interface RankedFlat {
    data class Checked(
        val baseline: FlatSolve,
        /** Result of the explicitly attempted unpushed search, never a replacement for the baseline. */
        val unpushed: FlatSolve?,
        val candidates: List<LayoutCandidate>,
        val ranking: LayoutRanking,
    ) : RankedFlat

    data object Unsupported : RankedFlat
    data object InvalidBudget : RankedFlat
    data object BudgetExhausted : RankedFlat
}

/** Ranks only the verified layouts actually seen for one intact problem. The existing kernel
 * offers pushed and unpushed search, not corner-seeded continuation. Remnants are conservative
 * grid rectangles; tape offsets are unavailable without a marking plan, so a tie may be unrankable.
 */
suspend fun rankFlat(problem: Problem, budget: Budget): RankedFlat {
    val run = FlatSolveRun(budget, TimeSource.Monotonic.markNow(), BitLayoutSolver())
    checkFlatCancellation()
    if (!run.validBudget) return RankedFlat.InvalidBudget
    val original = problem.flatSnapshot() ?: return RankedFlat.Unsupported
    val baseline = run.solve(original) ?: return RankedFlat.BudgetExhausted
    val first = baseline.verdict as? Verdict.Fits
    if (first == null || first.basis.proof != Proof.SAFE_LAYOUT) {
        return RankedFlat.Checked(baseline, null, emptyList(), LayoutRanking.NoVerifiedFit)
    }
    val alternative = run.solve(original, BitLayoutSolver(push = false), maxMillis = 300)
    val candidates = listOfNotNull(first, alternative?.verdict as? Verdict.Fits)
        .filter { it.basis.proof == Proof.SAFE_LAYOUT }.distinctBy { it.layout }.map { fit ->
            checkFlatCancellation()
            val remnant = if (run.start.elapsedNow() < run.timeLimit) original.remnantFor(fit) else null
            checkFlatCancellation()
            // The solver takes the largest margin off every distance, which scores neighbours at the piece gap as 0.
            val clearance = original.placedCutLines(fit.layout)?.let { original.residualClearance(it) }
            LayoutCandidate(
                fit.copy(
                    minClearance = clearance ?: fit.minClearance,
                    remnant = remnant.takeIf { run.start.elapsedNow() < run.timeLimit },
                ),
                null,
            )
        }.frozenList()
    // The kernel reports residual slack, so its target excludes the already-accounted-for guard.
    return RankedFlat.Checked(
        baseline, alternative, candidates, rankLayouts(candidates, Um(5_000), listOf(FoldScheme.FLAT)),
    )
}

private fun Problem.remnantFor(fit: Verdict.Fits): RectUm? {
    val cutters = pieces.associateBy { it.id }
    val used = fit.layout.placements.map { placed ->
        val piece = cutters[placed.pieceId] ?: return null
        val transform = TransformUm(placed.turn, VecUm(placed.at.x, placed.at.y), placed.mirrored)
        (transform.apply(piece.cutLine) as? TransformResult.Success)?.value ?: return null
    }
    return largestClearGridRectangle(used)
}

internal fun Problem.largestClearGridRectangle(used: List<PolygonUm> = emptyList()): RectUm? {
    val origin = PointUm(Um(0), Um(0))
    // Raster construction has no cancellation hook. Bound work by cells times input edges.
    val x = cloth.vertices.maxOf { it.x.value } - cloth.vertices.minOf { it.x.value }
    val y = cloth.vertices.maxOf { it.y.value } - cloth.vertices.minOf { it.y.value }
    val columns = 1 + x / grid.value
    val rows = 1 + y / grid.value
    val edges = cloth.vertices.size + holes.sumOf { it.vertices.size } + flaws.sumOf { it.vertices.size } +
        used.sumOf { it.vertices.size }
    if (columns > 100_000L / edges / rows) return null
    val exclusions = (flaws + used).map { RasterFlaw(PolygonRegionUm(it), Um(0)) }
    var offset = cloth.vertices.size
    val guards = holes.map { hole ->
        edgeGuard.subList(offset, offset + hole.vertices.size).also { offset += hole.vertices.size }
    }
    val empty = RectUm(Um(0), Um(0), Um(0), Um(0))
    return when (
        val mask = RasterGrid(origin, grid).cloth(
            PolygonRegionUm(cloth, holes), edgeGuard.take(cloth.vertices.size), guards, exclusions,
        )
    ) {
        RasterBuild.Empty -> empty
        is RasterBuild.Indeterminate -> null
        is RasterBuild.Ready -> when (val remnant = mask.value.free.largestFreeRectangle()) {
            is RemnantResult.Found -> remnant.rectangle
            RemnantResult.NoFreeCells -> empty
            else -> null
        }
    }
}
