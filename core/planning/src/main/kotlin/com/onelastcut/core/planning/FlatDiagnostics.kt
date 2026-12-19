package com.onelastcut.core.planning

import com.onelastcut.core.geometry.OffsetResult
import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.coversWithClearance
import com.onelastcut.core.geometry.offset
import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.Change
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.RectUm
import com.onelastcut.core.model.Shortfall
import com.onelastcut.core.model.Um
import com.onelastcut.core.solver.BitLayoutSolver
import java.math.BigInteger
import kotlin.time.TimeSource

sealed interface FlatDiagnosticStep {
    /** The order preparer authorizes the change and binds its amount and affected pieces to this
     * exact redraft. Planning additionally requires nested cut lines in the same piece frame.
     */
    data class Redraft(val change: Change, val affected: Set<PieceId>, val problem: Problem) : FlatDiagnosticStep
    data class CrossGrain(val permission: CrossGrainPermission) : FlatDiagnosticStep
}

data class FlatDiagnosticProbe(val change: Change, val solve: FlatSolve)

/** The cut-line bounds are in the piece frame. The grid rectangle is descriptive, not a proof. */
data class FlatSinglePieceDimensions(val cutLineBounds: RectUm, val largestClearGridRectangle: RectUm?)

sealed interface FlatDiagnostics {
    data class Checked(
        val baseline: FlatSolve,
        /** A lower bound using cloth material area, not an estimate of the cuttable area. */
        val area: Shortfall.Area?,
        val conflict: ShortfallDetection?,
        val subsets: List<FlatSolve>,
        val relaxationProbes: List<FlatDiagnosticProbe>,
        val selection: RelaxationSelection,
        val singlePieceDimensions: FlatSinglePieceDimensions? = null,
    ) : FlatDiagnostics

    data class Unsupported(val reason: String) : FlatDiagnostics
    data object InvalidBudget : FlatDiagnostics
    data object BudgetExhausted : FlatDiagnostics
}

/** A diagnostic pass on one flat, intact input. The supplied steps are independent changes to the
 * original, ordered by the caller's offer priority. The first verified fit is offered only after
 * every earlier supplied step has a continuous miss. This is not a cross-family geometric minimum.
 * Only sleeve/side-allowance redrafts and specifically authorized quarter turns are supported.
 * No guard, border, join, print, fold or pair rule is relaxed. As with other flat planning APIs,
 * inputs must not be mutated during submission. Print matching must be represented as links.
 * Subset solves and relaxation probes share the baseline's time and node budget and [maxProbes].
 */
suspend fun diagnoseFlat(
    problem: Problem,
    budget: Budget,
    maxProbes: Int,
    leastChangeFirst: List<FlatDiagnosticStep>,
): FlatDiagnostics {
    val run = FlatSolveRun(budget, TimeSource.Monotonic.markNow(), BitLayoutSolver())
    checkFlatCancellation()
    if (!run.validBudget || maxProbes < 0) return FlatDiagnostics.InvalidBudget
    val original = problem.flatSnapshot()
        ?: return FlatDiagnostics.Unsupported("Expected a flat, intact problem with independent, unique pieces")
    if (leastChangeFirst.size > 32) return FlatDiagnostics.Unsupported("At most 32 diagnostic steps are supported")
    val prepared = mutableListOf<Pair<Change, Problem>>()
    for (step in leastChangeFirst) {
        checkFlatCancellation()
        if (run.start.elapsedNow() >= run.timeLimit) return FlatDiagnostics.BudgetExhausted
        prepared += original.prepare(step)
            ?: return FlatDiagnostics.Unsupported("Expected an authorized nested redraft or a named quarter turn")
    }
    if (prepared.map { it.first }.distinct().size != prepared.size || !orderedRedrafts(prepared.map { it.first })) {
        return FlatDiagnostics.Unsupported(
            "Changes must be unique and scalar redrafts must be offered least reduction first",
        )
    }

    val baseline = run.solve(original) ?: return FlatDiagnostics.BudgetExhausted
    val safety = baseline.verdict.basis
    if (classify(baseline.verdict, safety) != Evidence.MISS) {
        return FlatDiagnostics.Checked(baseline, null, null, emptyList(), emptyList(), RelaxationSelection.Inconclusive)
    }

    val area = original.materialAreaShortfall().takeIf { run.start.elapsedNow() < run.timeLimit }
    val subsets = mutableListOf<FlatSolve>()
    val conflict = detectShortfallWithin(
        original.pieces.map { it.id }, baseline.verdict, ShortfallBudget(maxProbes, run.timeLimit), run.start,
    ) { retained, _ ->
        val subset = original.copy(pieces = original.pieces.filter { it.id in retained }.frozenList())
        val solved = run.solve(subset) ?: return FlatDiagnostics.Checked(
            baseline, area, ShortfallDetection.BudgetExhausted, subsets.frozenList(), emptyList(),
            RelaxationSelection.Inconclusive,
        )
        subsets += solved
        solved.verdict
    }
    val storedConflict = if (conflict is ShortfallDetection.IrreducibleConflict) {
        conflict.copy(pieces = conflict.pieces.frozenSet())
    } else {
        conflict
    }
    val dimensions = (conflict as? ShortfallDetection.SinglePiece)?.let { single ->
        val bounds = original.pieces.single { it.id == single.piece }.cutLine.bounds()
        val clear = if (run.start.elapsedNow() < run.timeLimit) original.largestClearGridRectangle() else null
        FlatSinglePieceDimensions(bounds, clear.takeIf { run.start.elapsedNow() < run.timeLimit })
    }
    val probes = mutableListOf<FlatDiagnosticProbe>()
    fun checked(selection: RelaxationSelection) = FlatDiagnostics.Checked(
        baseline, area, storedConflict, subsets.frozenList(), probes.frozenList(), selection, dimensions,
    )
    checkFlatCancellation()
    if (prepared.isEmpty() || conflict == ShortfallDetection.BudgetExhausted) {
        return checked(RelaxationSelection.Inconclusive)
    }
    for ((change, altered) in prepared) {
        if (maxProbes - subsets.size <= probes.size) return checked(RelaxationSelection.Inconclusive)
        val solved = run.solve(altered) ?: return checked(RelaxationSelection.Inconclusive)
        probes += FlatDiagnosticProbe(change, solved)
        when (classify(solved.verdict, safety)) {
            Evidence.FIT -> return checked(
                smallestRelaxation(baseline.verdict, CertifiedMonotoneFamily(listOf(change))) { solved.verdict },
            )
            Evidence.UNKNOWN -> return checked(RelaxationSelection.Inconclusive)
            Evidence.MISS -> Unit
        }
    }
    return checked(RelaxationSelection.NoFitInFamily)
}

private fun Problem.prepare(step: FlatDiagnosticStep): Pair<Change, Problem>? = when (step) {
    is FlatDiagnosticStep.CrossGrain -> withCrossGrain(step.permission)?.let { step.permission.change to it }
    is FlatDiagnosticStep.Redraft -> redraft(step)?.let { step.change to it }
}

private fun Problem.redraft(step: FlatDiagnosticStep.Redraft): Problem? {
    val value = when (val change = step.change) {
        is Change.ShortenSleeve -> change.to
        is Change.NarrowSideAllowance -> change.to
        else -> return null
    }
    if (value.value < 0) return null
    val changed = step.problem.flatSnapshot() ?: return null
    if (copy(pieces = changed.pieces) != changed || pieces.size != changed.pieces.size) return null
    val after = changed.pieces.associateBy { it.id }
    val modified = mutableSetOf<PieceId>()
    for (before in pieces) {
        val next = after[before.id] ?: return null
        if (before.copy(cutLine = next.cutLine) != next) return null
        if (before.cutLine == next.cutLine) continue
        if (before.borderEdges.isNotEmpty()) return null
        val outer = PolygonRegionUm(before.cutLine)
        val inner = PolygonRegionUm(next.cutLine)
        if (inner.outer.vertices.size !in 3..128 || outer.outer.vertices.size !in 3..128 ||
            outer.offset(Um(0)) !is OffsetResult.Offset || inner.offset(Um(0)) !is OffsetResult.Offset ||
            !outer.coversWithClearance(inner) || inner.outer.twiceArea() >= outer.outer.twiceArea()
        ) {
            return null
        }
        modified += before.id
    }
    return changed.takeIf { modified.isNotEmpty() && modified == step.affected }
}

private fun orderedRedrafts(changes: List<Change>): Boolean {
    val sleeves = changes.filterIsInstance<Change.ShortenSleeve>()
    val sides = changes.filterIsInstance<Change.NarrowSideAllowance>()
    return sleeves.zipWithNext().all { (a, b) -> a.to.value > b.to.value } &&
        sides.zipWithNext().all { (a, b) -> a.to.value > b.to.value }
}

private fun Problem.materialAreaShortfall(): Shortfall.Area? {
    // Validated by the solver. Ignoring flaws and guards overestimates available material, so the
    // positive deficit is valid even for overlapping exclusions and nonuniform segment guards.
    val deficit = pieces.fold(BigInteger.ZERO) { sum, piece -> sum + piece.cutLine.twiceArea() } -
        (holes.fold(cloth.twiceArea()) { area, hole -> area - hole.twiceArea() })
    if (deficit.signum() <= 0) return null
    val width = cloth.vertices.maxOf { it.y.value }.big() - cloth.vertices.minOf { it.y.value }.big()
    if (width.signum() <= 0) return null
    // Round lower bounds down. Cloth length is equivalent area at the full cross-grain span.
    val squareMm = deficit / 2_000_000L.big()
    val length = deficit / width.shiftLeft(1)
    if (squareMm.bitLength() > 63 || length.bitLength() > 63 || squareMm.signum() == 0) return null
    return Shortfall.Area(squareMm.toLong(), Um(length.toLong()))
}

private fun PolygonUm.twiceArea(): BigInteger = vertices.indices.fold(BigInteger.ZERO) { area, i ->
    val a = vertices[i]
    val b = vertices[(i + 1) % vertices.size]
    area + a.x.value.big() * b.y.value.big() - a.y.value.big() * b.x.value.big()
}.abs()

private fun PolygonUm.bounds(): RectUm {
    val x = vertices.minOf { it.x.value }
    val y = vertices.minOf { it.y.value }
    return RectUm(Um(x), Um(y), Um(vertices.maxOf { it.x.value } - x), Um(vertices.maxOf { it.y.value } - y))
}

private fun Long.big() = BigInteger.valueOf(this)
