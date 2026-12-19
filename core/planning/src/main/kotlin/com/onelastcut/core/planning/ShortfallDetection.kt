package com.onelastcut.core.planning

import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.SearchBasis
import com.onelastcut.core.model.Verdict
import kotlin.time.Duration
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** One shared cap across both probe passes. The already-proven baseline costs no probes. */
data class ShortfallBudget(val maxProbes: Int, val timeLimit: Duration)

sealed interface ShortfallDetection {
    data class SinglePiece(val piece: PieceId) : ShortfallDetection

    /** This subset does not fit, but every direct one-piece deletion has an exact safe fit.
     * This is not a minimum-cardinality claim.
     */
    data class IrreducibleConflict(val pieces: Set<PieceId>) : ShortfallDetection
    data object Inconclusive : ShortfallDetection
    data object BudgetExhausted : ShortfallDetection
}

/** Diagnose a proven miss. [pieces] names exactly the baseline pieces. The caller must bind each
 * [probe] to the exact retained IDs, the same cloth, safety, and allowed rules/schemes/joins.
 * In particular, it must certify that dropping pieces preserves the legality of a feasible layout
 * when restricted to the retained pieces. Never silently drop or rewrite a relation or change a
 * remaining piece to construct a probe. Return null if a deletion cannot be certified. The
 * baseline and any negative probe must cover all applicable layouts, not just one scheme or grid.
 * Matching guard and gap summaries are necessary but cannot establish this contract.
 *
 * The callback must cooperate with the supplied remaining time and propagate cancellation. This
 * synchronous helper cannot interrupt a callback, but discards results that arrive at or after the
 * deadline. Supplied time sources must be monotonic. Unknowns are cached for this run, not negatives.
 */
fun detectShortfall(
    pieces: List<PieceId>,
    baseline: Verdict,
    budget: ShortfallBudget,
    timeSource: TimeSource = TimeSource.Monotonic,
    probe: (retained: Set<PieceId>, remaining: Duration) -> Verdict?,
): ShortfallDetection {
    return detectShortfallWithin(pieces, baseline, budget, timeSource.markNow(), probe)
}

internal inline fun detectShortfallWithin(
    pieces: List<PieceId>,
    baseline: Verdict,
    budget: ShortfallBudget,
    start: TimeMark,
    probe: (retained: Set<PieceId>, remaining: Duration) -> Verdict?,
): ShortfallDetection {
    val ordered = pieces.sortedBy(PieceId::value).toSet()
    val safety = baseline.basis
    if (ordered.isEmpty() || ordered.size != pieces.size || baseline !is Verdict.NoFit ||
        safety.proof != Proof.NONE_ANYWHERE || safety.guard.value < 0 || safety.pieceGap.value < 0 ||
        budget.maxProbes < 0 || budget.timeLimit < Duration.ZERO || budget.timeLimit.isInfinite()
    ) {
        return ShortfallDetection.Inconclusive
    }
    if (ordered.size == 1) return ShortfallDetection.SinglePiece(ordered.single())

    val evidence = ProbeEvidence(budget, start, safety)

    for (piece in ordered) {
        when (evidence.check(setOf(piece), probe)) {
            null -> return ShortfallDetection.BudgetExhausted
            Evidence.MISS -> return ShortfallDetection.SinglePiece(piece)
            else -> Unit
        }
    }

    var candidate = ordered
    shrink@ while (true) {
        var allDeletionsFit = true
        for (piece in candidate) {
            val retained = candidate - piece
            when (evidence.check(retained, probe)) {
                null -> return ShortfallDetection.BudgetExhausted
                Evidence.MISS -> {
                    // Earlier fits were for a different retained set, not these exact deletions.
                    candidate = retained
                    continue@shrink
                }
                Evidence.FIT -> Unit
                Evidence.UNKNOWN -> allDeletionsFit = false
            }
        }
        return if (allDeletionsFit) {
            ShortfallDetection.IrreducibleConflict(candidate)
        } else {
            ShortfallDetection.Inconclusive
        }
    }
}

internal class ProbeEvidence(val budget: ShortfallBudget, val start: TimeMark, val safety: SearchBasis) {
    val cache = mutableMapOf<Set<PieceId>, Evidence>()
    var probesLeft = budget.maxProbes

    inline fun check(retained: Set<PieceId>, probe: (Set<PieceId>, Duration) -> Verdict?): Evidence? {
        val remaining = budget.timeLimit - start.elapsedNow()
        if (remaining <= Duration.ZERO) return null
        cache[retained]?.let { return it }
        if (probesLeft == 0) return null
        probesLeft--
        val verdict = probe(retained.toSet(), remaining)
        if (start.elapsedNow() >= budget.timeLimit) return null
        return classify(verdict, safety).also { cache[retained] = it }
    }
}

internal enum class Evidence { FIT, MISS, UNKNOWN }

internal fun classify(verdict: Verdict?, safety: SearchBasis): Evidence {
    val basis = verdict?.basis ?: return Evidence.UNKNOWN
    if (basis.guard != safety.guard || basis.pieceGap != safety.pieceGap) return Evidence.UNKNOWN
    return when {
        verdict is Verdict.NoFit && basis.proof == Proof.NONE_ANYWHERE -> Evidence.MISS
        verdict is Verdict.Fits && basis.proof == Proof.SAFE_LAYOUT && verdict.minClearance.value >= 0 -> Evidence.FIT
        verdict is Verdict.FitsWithJoin && basis.proof == Proof.SAFE_LAYOUT && verdict.minClearance.value >= 0 ->
            Evidence.FIT
        else -> Evidence.UNKNOWN
    }
}
