package com.onelastcut.core.planning

import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.RectUm
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import java.math.BigInteger

data class LayoutCandidate(val verdict: Verdict, val distinctTapeOffsets: Int?)

sealed interface LayoutRanking {
    data class Best(val candidate: LayoutCandidate) : LayoutRanking
    data object NoVerifiedFit : LayoutRanking
    data object InsufficientEvidence : LayoutRanking
}

/** Best of the supplied verified fits for one order and cloth only. The caller supplies comparable
 * clearance measurements and a [target] in that same convention (raw clearance or residual slack).
 * Supply the allowed schemes in simplest-first order (see decision 0009). Input order breaks fully measured ties.
 */
fun rankLayouts(candidates: List<LayoutCandidate>, target: Um, schemeOrder: List<FoldScheme>): LayoutRanking {
    if (target.value < 0 || schemeOrder.distinct().size != schemeOrder.size) return LayoutRanking.InsufficientEvidence

    val scored = candidates.mapNotNull { candidate ->
        val verdict = candidate.verdict
        if (verdict.basis.proof != Proof.SAFE_LAYOUT) return@mapNotNull null
        when (verdict) {
            is Verdict.Fits -> Score(candidate, 0, verdict.scheme, verdict.minClearance, verdict.remnant)
            is Verdict.FitsWithJoin -> Score(candidate, 1, verdict.scheme, verdict.minClearance, null)
            else -> null
        }
    }
    if (scored.isEmpty()) return LayoutRanking.NoVerifiedFit

    val minimumJoins = scored.minOf(Score::joins)
    val fewestJoins = scored.filter { it.joins == minimumJoins }
    if (fewestJoins.any { it.scheme !in schemeOrder }) return LayoutRanking.InsufficientEvidence
    val simplest = fewestJoins.minOf { schemeOrder.indexOf(it.scheme) }
    val preferred = fewestJoins.filter { schemeOrder.indexOf(it.scheme) == simplest }
    if (preferred.any { it.clearance.value < 0 }) return LayoutRanking.InsufficientEvidence

    // Past the target extra clearance is not worth cloth. Below it every micrometre is, so the largest wins.
    val adequate = preferred.filter { it.clearance.value >= target.value }
    val clearance = adequate.minOfOrNull { it.clearance.value } ?: preferred.maxOf { it.clearance.value }
    val finalists = preferred.filter { it.clearance.value == clearance }
    if (finalists.size == 1) return LayoutRanking.Best(finalists.single().candidate)

    val areas = finalists.map { it.remnant?.area() ?: return LayoutRanking.InsufficientEvidence }
    val largest = areas.max()
    val reusable = finalists.filterIndexed { i, _ -> areas[i] == largest }
    if (reusable.size == 1) return LayoutRanking.Best(reusable.single().candidate)

    val offsets = reusable.map {
        it.candidate.distinctTapeOffsets?.takeIf { n -> n >= 0 }
            ?: return LayoutRanking.InsufficientEvidence
    }
    return LayoutRanking.Best(reusable[offsets.indexOf(offsets.min())].candidate)
}

private data class Score(
    val candidate: LayoutCandidate,
    val joins: Int,
    val scheme: FoldScheme,
    val clearance: Um,
    val remnant: RectUm?,
)

private fun RectUm.area(): BigInteger? {
    if (width.value < 0 || height.value < 0) return null
    return BigInteger.valueOf(width.value).multiply(BigInteger.valueOf(height.value))
}
