package com.onelastcut.core.solver

import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.Verdict
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.selects.select

internal sealed interface BranchResult {
    data class VerifiedFit(val verdict: Verdict.Fits) : BranchResult
    data object RelaxedWitness : BranchResult
    data object Exhausted : BranchResult
    data class Unfinished(val reason: String) : BranchResult
}

internal suspend fun parallelGridStage(
    problem: Problem,
    limit: Limit,
    search: suspend (GridKind, Limit) -> BranchResult,
): Verdict {
    val (kind, first, second) = coroutineScope {
        fun launchBranch(kind: GridKind) = async(Dispatchers.Default) {
            val local = limit.child { !isActive }
            try {
                local.poll()
                search(kind, local).also { local.poll() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (refusal: Refusal) {
                BranchResult.Unfinished(refusal.message ?: "Solver refused")
            } catch (failure: RuntimeException) {
                BranchResult.Unfinished("Solver failed: ${failure.javaClass.simpleName}")
            }
        }
        val cautious = launchBranch(GridKind.CAUTIOUS)
        val generous = launchBranch(GridKind.GENEROUS)
        val (firstKind, result) = select {
            cautious.onAwait { GridKind.CAUTIOUS to it }
            generous.onAwait { GridKind.GENEROUS to it }
        }
        val sibling = if (firstKind == GridKind.CAUTIOUS) generous else cautious
        if (result.isDecisive(firstKind)) {
            sibling.cancel()
            Triple(firstKind, result, null)
        } else {
            Triple(firstKind, result, sibling.await())
        }
    }
    // Both children have stopped. Final accounting includes work spent by the losing branch.
    val cautious = if (kind == GridKind.CAUTIOUS) first else second
    val generous = if (kind == GridKind.GENEROUS) first else second
    fun basis(proof: Proof) = problem.searchBasis(limit, proof)
    return try {
        limit.poll()
        when {
            cautious is BranchResult.VerifiedFit -> cautious.verdict.copy(basis = basis(Proof.SAFE_LAYOUT))
            generous == BranchResult.Exhausted -> Verdict.NoFit(basis(Proof.NONE_ANYWHERE), emptyList())
            cautious == BranchResult.Exhausted && generous == BranchResult.RelaxedWitness ->
                Verdict.Tight(basis(Proof.NONE_ON_GRID), emptyList())
            else -> Verdict.Unresolved(
                basis(Proof.INCOMPLETE),
                (cautious as? BranchResult.Unfinished)?.reason ?: (generous as? BranchResult.Unfinished)?.reason
                    ?: "Neither branch settled the stage",
            )
        }
    } catch (refusal: Refusal) {
        Verdict.Unresolved(basis(Proof.INCOMPLETE), refusal.message ?: "Solver refused")
    }
}

private fun BranchResult.isDecisive(kind: GridKind): Boolean = when (kind) {
    GridKind.CAUTIOUS -> this is BranchResult.VerifiedFit
    GridKind.GENEROUS -> this == BranchResult.Exhausted
    GridKind.EXACT -> false
}
