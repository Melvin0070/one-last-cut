package com.onelastcut.core.planning

import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.Link
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.SearchBasis
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.solver.BoundedGridCascade
import kotlin.coroutines.coroutineContext

/** Keep both logs: showing a flat fallback must not hide fold warnings or grid refinement. */
data class FlatFirstFoldPlan(
    val flat: Verdict,
    val flatStages: List<Verdict>,
    val fold: PhysicalFoldSearch.Verified?,
    val attempts: List<FoldAttempt>,
)

data class FoldAttempt(val scheme: FoldScheme, val result: PhysicalFoldSearch)

/** The flat cascade alone decides feasibility. Fold failures only affect marking instructions.
 * Flat and fold phases have separate explicit budgets. Fold schemes share one fold budget.
 * If no allowed fold is verified, the exact flat witness remains the fallback.
 */
suspend fun planFlatFirstFold(
    problem: Problem,
    allowed: Set<FoldScheme>,
    slipGuard: Um,
    flatBudget: Budget,
    foldBudget: Budget,
    sleevePair: Set<PieceId>? = null,
): FlatFirstFoldPlan {
    val schemes = allowed.toSet()
    val sleeves = sleevePair?.toSet()
    val limit = FoldSearchLimit(flatBudget, coroutineContext)
    val original = problem.foldSnapshot()
    val stages = mutableListOf<Verdict>()
    val turns = original?.pieces?.flatMap { it.turns }.orEmpty().foldFrozenSet()
    fun unresolved(reason: String) = Verdict.Unresolved(
        SearchBasis(
            original?.grid ?: problem.grid, turns, original?.edgeGuard?.maxByOrNull { it.value } ?: Um(0),
            problem.pieceGap, Proof.INCOMPLETE, 0, limit.nodes, limit.elapsedMillis(),
        ),
        reason,
    )
    val projected = original?.flatProjections()
    val flat = if (projected == null) {
        unresolved("Unsupported flat fold input or same-turn relationship")
    } else {
        val cascade = BoundedGridCascade()
        var lastMiss: Verdict? = null
        var tight: Verdict.Tight? = null
        var result: Verdict? = null
        for (candidate in projected) {
            if (!limit.takeNode()) break
            val budget = limit.remainingBudget() ?: break
            val run = cascade.decide(candidate, budget)
            stages += run.stages
            limit.recordNodes(run.verdict.basis.nodes)
            when (val verdict = run.verdict) {
                is Verdict.Fits -> {
                    result = verdict
                    break
                }
                is Verdict.NoFit -> lastMiss = verdict
                is Verdict.Tight -> tight = verdict
                else -> {
                    result = unresolved("Flat partition incomplete: ${(verdict as? Verdict.Unresolved)?.reason}")
                    break
                }
            }
        }
        val completed = result ?: tight ?: lastMiss
        if (!limit.hasTime() || completed == null || (result == null && limit.exhausted)) {
            unresolved("Flat planning budget exhausted")
        } else {
            val basis = completed.basis.copy(turns = turns, nodes = limit.nodes, millis = limit.elapsedMillis())
            when (completed) {
                is Verdict.Fits -> completed.copy(basis = basis)
                is Verdict.Tight -> completed.copy(basis = basis)
                is Verdict.NoFit -> completed.copy(basis = basis)
                else -> completed
            }
        }
    }
    val attempts = mutableListOf<FoldAttempt>()
    if (flat is Verdict.Fits && original != null) {
        val foldLimit = FoldSearchLimit(foldBudget, coroutineContext)
        for (scheme in listOf(FoldScheme.LENGTHWISE, FoldScheme.GATE, FoldScheme.STRIP_THEN_FOLD)) {
            if (scheme !in schemes) continue
            val result = searchPhysicalFold(original, scheme, slipGuard, foldLimit, sleeves)
            attempts += FoldAttempt(scheme, result)
            if (result is PhysicalFoldSearch.Verified) {
                return FlatFirstFoldPlan(flat, stages.foldFrozenList(), result, attempts.foldFrozenList())
            }
            if (!foldLimit.hasTime()) break
        }
    }
    return FlatFirstFoldPlan(flat, stages.foldFrozenList(), null, attempts.foldFrozenList())
}

private data class SameTurnChoice(val a: PieceId, val b: PieceId, val turns: List<Turn>)

/** Disjoint fixed-turn problems have exactly the union of the legal paired placements. */
private fun Problem.flatProjections(): Sequence<Problem>? {
    if (repeat != PrintRepeat.None || pieces.map { it.id }.toSet().size != pieces.size) {
        return null
    }
    val byId = pieces.associateBy { it.id }
    val seen = mutableSetOf<PieceId>()
    val allowedLinks = mutableSetOf<Link>()
    val choices = mutableListOf<SameTurnChoice>()
    val allPieces = pieces.map { piece ->
        if (piece.fold == null) {
            piece.copy(pairOf = null)
        } else {
            val whole = piece.unfolded() ?: return null
            piece.copy(cutLine = whole, fold = null)
        }
    }
    for (piece in pieces) {
        val twinId = piece.pairOf ?: continue
        if (!seen.add(piece.id)) continue
        val twin = byId[twinId] ?: return null
        if (twin.pairOf != piece.id || !seen.add(twinId) || prepareFoldPair(piece, twin) == null) return null
        val turns = (piece.turns intersect twin.turns).sortedBy { it.ordinal }
        if (turns.isEmpty()) return null
        choices += SameTurnChoice(piece.id, twin.id, turns)
        allowedLinks += Link.SameTurn(piece.id, twin.id)
        allowedLinks += Link.SameTurn(twin.id, piece.id)
    }
    if (links.any { it !in allowedLinks }) return null
    return sequence {
        val fixed = mutableMapOf<PieceId, Turn>()
        suspend fun SequenceScope<Problem>.visit(index: Int) {
            if (index == choices.size) {
                val projected = allPieces.map { p -> fixed[p.id]?.let { p.copy(turns = setOf(it)) } ?: p }
                yield(copy(pieces = projected, links = emptyList()))
            } else {
                val choice = choices[index]
                for (turn in choice.turns) {
                    fixed[choice.a] = turn
                    fixed[choice.b] = turn
                    visit(index + 1)
                }
            }
        }
        visit(0)
    }
}
