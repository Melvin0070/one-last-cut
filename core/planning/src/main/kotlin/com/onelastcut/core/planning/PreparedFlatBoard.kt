package com.onelastcut.core.planning

import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.LayoutSolver
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Variant
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.solver.BitLayoutSolver
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The upstream order preparer attests that this exact flat redraft implements the approved descriptor. */
data class ApprovedFlatVariant(val variant: Variant, val problem: Problem)

data class PreparedFlatBoardBudget(val boardMillis: Long, val perSolve: Budget, val workers: Int)

sealed interface FlatRowState {
    data object Pending : FlatRowState
    data class Solved(val evidence: FlatSolve) : FlatRowState
    data class NotDecided(val reason: String, val evidence: FlatSolve? = null) : FlatRowState
}

data class FlatBoardRow(val problem: Problem, val state: FlatRowState)

data class FlatVariantRow(val variant: Variant, val row: FlatBoardRow)

sealed interface PreparedFlatBoard {
    data class Snapshot(val asOrdered: FlatBoardRow, val variants: List<FlatVariantRow>) : PreparedFlatBoard
    data class Unsupported(val reason: String) : PreparedFlatBoard
    data object InvalidBudget : PreparedFlatBoard
}

/** Streams only prepared, flat, unjoined inputs, not an all-order decision. No relaxation is inferred.
 * Only sleeve alternatives are accepted: join and border descriptors must be absent and only cut
 * lines may vary. The caller owns descriptor-to-redraft provenance and must not mutate inputs during preparation at
 * the start of each collection. Repeat is metadata: required print matching must use links, which
 * are not supported. The first snapshot contains the baseline and pending rows; subsequent snapshots
 * retain approval order even when variants finish out of order. Collection owns all worker lifetimes.
 */
fun preparedFlatBoard(
    asOrdered: Problem,
    variants: List<ApprovedFlatVariant>,
    budget: PreparedFlatBoardBudget,
): Flow<PreparedFlatBoard> = preparedFlatBoard(asOrdered, variants, budget, BitLayoutSolver(), TimeSource.Monotonic)

internal fun preparedFlatBoard(
    asOrdered: Problem,
    variants: List<ApprovedFlatVariant>,
    budget: PreparedFlatBoardBudget,
    solver: LayoutSolver,
    timeSource: TimeSource,
): Flow<PreparedFlatBoard> = flow {
    val start = timeSource.markNow()
    checkFlatCancellation()
    if (budget.boardMillis <= 0 || budget.boardMillis.milliseconds.isInfinite() ||
        budget.perSolve.millis <= 0 || budget.perSolve.millis.milliseconds.isInfinite() ||
        budget.perSolve.nodes <= 0 || budget.workers !in 1..4
    ) {
        emit(PreparedFlatBoard.InvalidBudget)
        return@flow
    }
    if (variants.size > 32) {
        emit(PreparedFlatBoard.Unsupported("At most 32 approved flat variants can be submitted"))
        return@flow
    }
    val original = asOrdered.flatSnapshot()
    if (original == null) {
        emit(PreparedFlatBoard.Unsupported("Expected an as-ordered flat problem with independent, unique pieces"))
        return@flow
    }
    val approved = variants.mapNotNull { entry ->
        checkFlatCancellation()
        entry.problem.flatSnapshot()?.takeIf { sameFlatContext(original, it) }
            ?.let { entry.copy(problem = it) }
    }
    if (approved.size != variants.size || approved.map { it.variant.id }.toSet().size != approved.size ||
        approved.any {
            val variant = it.variant
            variant.id.value.isBlank() || variant.join != null || variant.border != null ||
                variant.sleeveLength.value <= 0
        }
    ) {
        emit(PreparedFlatBoard.Unsupported("Variants must be unique approved sleeve redrafts with unchanged flat constraints"))
        return@flow
    }

    val baseline = withContext(Dispatchers.Default) {
        solveBoardRow(original, budget, solver, start)
    }
    val rows = approved.map { FlatVariantRow(it.variant, FlatBoardRow(it.problem, FlatRowState.Pending)) }.toMutableList()
    emit(PreparedFlatBoard.Snapshot(baseline, rows.frozenList()))
    coroutineScope {
        val next = AtomicInteger()
        val results = Channel<Pair<Int, FlatBoardRow>>(budget.workers)
        repeat(minOf(budget.workers, approved.size)) {
            launch(Dispatchers.Default) {
                while (true) {
                    checkFlatCancellation()
                    val index = next.getAndIncrement()
                    if (index >= approved.size) break
                    results.send(index to solveBoardRow(approved[index].problem, budget, solver, start))
                }
            }.invokeOnCompletion { failure ->
                // A self-cancelled worker cannot supply its claimed row.
                if (failure != null) results.close(failure)
            }
        }
        repeat(approved.size) {
            val (index, row) = results.receive()
            rows[index] = rows[index].copy(row = row)
            emit(PreparedFlatBoard.Snapshot(baseline, rows.frozenList()))
        }
    }
}

private fun sameFlatContext(original: Problem, variant: Problem): Boolean =
    original == variant.copy(pieces = original.pieces) &&
        original.pieces.size == variant.pieces.size &&
        original.pieces.associateBy { it.id }.let { originals ->
            variant.pieces.all { piece -> originals[piece.id]?.copy(cutLine = piece.cutLine) == piece }
        }

private suspend fun solveBoardRow(
    problem: Problem,
    budget: PreparedFlatBoardBudget,
    solver: LayoutSolver,
    start: TimeMark,
): FlatBoardRow {
    checkFlatCancellation()
    val elapsed = start.elapsedNow()
    val remaining = budget.boardMillis.milliseconds - elapsed
    val cap = minOf(remaining.inWholeMilliseconds, budget.perSolve.millis)
    if (cap <= 0) return FlatBoardRow(problem, FlatRowState.NotDecided("Board deadline elapsed"))
    val limit = budget.perSolve.copy(millis = cap)
    val evidence = withTimeoutOrNull(cap) { FlatSolveRun(limit, start + elapsed, solver).solve(problem) }
    if (evidence == null || start.elapsedNow() >= budget.boardMillis.milliseconds) {
        return FlatBoardRow(problem, FlatRowState.NotDecided("No in-budget verdict"))
    }
    val verdict = evidence.verdict
    val state = if (verdict is Verdict.Unresolved) {
        FlatRowState.NotDecided(verdict.reason, evidence)
    } else {
        FlatRowState.Solved(evidence)
    }
    return FlatBoardRow(problem, state)
}
