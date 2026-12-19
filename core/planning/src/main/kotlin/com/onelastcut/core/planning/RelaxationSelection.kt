package com.onelastcut.core.planning

import com.onelastcut.core.model.Change
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.Relaxation
import com.onelastcut.core.model.Verdict

/** Caller attestation, not a monotonicity inference from dimensions. For the same order and cloth,
 * each step changes only the named constraint, is strictly more permissive than the preceding one
 * (starting with the unchanged order), and preserves safety. Every feasible layout at an earlier step
 * implies feasibility at every later step. The caller must establish this for actual redrafts and rules
 * and respect shop limits before supplying the finite ladder from least to most change.
 */
class CertifiedMonotoneFamily(leastToMost: List<Change>) {
    internal val steps = leastToMost.toList()
}

sealed interface RelaxationSelection {
    data class Found(val relaxation: Relaxation) : RelaxationSelection
    data object InvalidFamily : RelaxationSelection
    data object Inconclusive : RelaxationSelection
    data object NoFitInFamily : RelaxationSelection
}

/** Returns the first verified fit on this ladder only, not a continuous or cross-family minimum.
 * [baseline] must describe the unchanged order. [probe] must return the verdict for that same order
 * with exactly the requested change and the same cloth, not a cached verdict for another problem.
 * A negative probe must cover all applicable layouts, not just one fold or grid. Verdicts do not
 * carry problem identity, and equal recorded guards and gap do not prove preservation of edge guards.
 */
fun smallestRelaxation(
    baseline: Verdict,
    family: CertifiedMonotoneFamily,
    probe: (Change) -> Verdict,
): RelaxationSelection {
    val steps = family.steps
    if (!validSteps(steps)) return RelaxationSelection.InvalidFamily
    val safety = baseline.basis
    if (baseline !is Verdict.NoFit || safety.proof != Proof.NONE_ANYWHERE || safety.guard.value < 0 ||
        safety.pieceGap.value < 0
    ) {
        return RelaxationSelection.Inconclusive
    }

    var low = 0
    var high = steps.size
    var best: Relaxation? = null
    while (low < high) {
        val mid = low + (high - low) / 2
        val change = steps[mid]
        val verdict = probe(change)
        if (verdict.basis.guard != safety.guard || verdict.basis.pieceGap != safety.pieceGap) {
            return RelaxationSelection.Inconclusive
        }
        when {
            verdict is Verdict.NoFit && verdict.basis.proof == Proof.NONE_ANYWHERE -> low = mid + 1
            isSafeFit(verdict, change) -> {
                high = mid
                best = Relaxation(change, verdict)
            }
            else -> return RelaxationSelection.Inconclusive
        }
    }
    return best?.let(RelaxationSelection::Found) ?: RelaxationSelection.NoFitInFamily
}

private fun isSafeFit(verdict: Verdict, change: Change): Boolean =
    verdict.basis.proof == Proof.SAFE_LAYOUT && when (verdict) {
        is Verdict.Fits -> verdict.minClearance.value >= 0
        is Verdict.FitsWithJoin ->
            change is Change.AllowJoin && change.join == verdict.join.join &&
                verdict.minClearance.value >= 0
        else -> false
    }

private fun validSteps(steps: List<Change>): Boolean {
    return when (steps.firstOrNull()) {
        null -> false
        is Change.ShortenSleeve -> strictlyDecreasing(
            steps.map {
                (it as? Change.ShortenSleeve)?.to?.value
                    ?: return false
            },
        )
        is Change.NarrowSideAllowance -> strictlyDecreasing(
            steps.map {
                (it as? Change.NarrowSideAllowance)?.to?.value
                    ?: return false
            },
        )
        is Change.AllowCrossGrain, is Change.ReleaseBorder, is Change.AllowJoin -> steps.size == 1
    }
}

private fun strictlyDecreasing(values: List<Long>): Boolean =
    values.last() >= 0 && values.zipWithNext().all { (previous, next) -> previous > next }
