package com.onelastcut.core.planning

import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.Layout
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.SearchBasis
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class ShortfallDetectionTest {
    private val a = PieceId("a")
    private val b = PieceId("b")
    private val c = PieceId("c")
    private val d = PieceId("d")
    private val e = PieceId("e")

    @Test
    fun `singleton priority is deterministic and unknowns are not negatives`() {
        val seen = mutableListOf<Set<PieceId>>()
        assertEquals(
            ShortfallDetection.SinglePiece(b),
            detect(listOf(c, b, a)) {
                seen += it
                if (it == setOf(a)) Verdict.Tight(basis(Proof.NONE_ANYWHERE), emptyList()) else noFit()
            },
        )
        assertEquals(listOf(setOf(a), setOf(b)), seen)
        assertEquals(ShortfallDetection.SinglePiece(a), detect(listOf(a), cap = 0) { error("Baseline suffices") })
    }

    @Test
    fun `deterministic deletion finds an irreducible conflict not minimum cardinality`() {
        assertEquals(
            ShortfallDetection.IrreducibleConflict(setOf(c, d, e)),
            detect(listOf(e, d, c, b, a)) {
                if (it.containsAll(setOf(a, b)) || it.containsAll(setOf(c, d, e))) noFit() else safeFit()
            },
        )
    }

    @Test
    fun `missing or inconclusive proper deletions never certify a conflict`() {
        val unknowns = listOf(
            null,
            Verdict.Tight(basis(Proof.NONE_ON_GRID), emptyList()),
            Verdict.Unresolved(basis(Proof.NONE_ANYWHERE), "timeout"),
            Verdict.NoFit(basis(Proof.NONE_ON_GRID), emptyList()),
            noFit().copy(basis = basis(Proof.NONE_ANYWHERE).copy(pieceGap = Um(3))),
            safeFit().copy(basis = basis(Proof.SAFE_LAYOUT).copy(guard = Um(4))),
            safeFit().copy(minClearance = Um(-1)),
        )
        for (unknown in unknowns) {
            val seen = mutableListOf<Set<PieceId>>()
            assertEquals(
                ShortfallDetection.Inconclusive,
                detect(listOf(b, a)) {
                    seen += it
                    if (it == setOf(a)) unknown else safeFit()
                },
            )
            assertEquals(listOf(setOf(a), setOf(b)), seen)
        }
    }

    @Test
    fun `unknown larger deletion does not block a different fully proven subset`() {
        assertEquals(
            ShortfallDetection.IrreducibleConflict(setOf(a, c)),
            detect(listOf(a, b, c)) {
                when (it) {
                    setOf(b, c) -> null
                    setOf(a, c) -> noFit()
                    else -> safeFit()
                }
            },
        )
    }

    @Test
    fun `fit for a larger deletion does not stand in for an exact probe after shrinking`() {
        val seen = mutableListOf<Set<PieceId>>()
        assertEquals(
            ShortfallDetection.Inconclusive,
            detect(listOf(a, b, c, d)) {
                seen += it
                when (it) {
                    setOf(a, c, d) -> noFit()
                    setOf(c, d) -> null
                    else -> safeFit()
                }
            },
        )
        assertEquals(listOf(setOf(b, c, d), setOf(a, c, d), setOf(c, d), setOf(a, d), setOf(a, c)), seen.drop(4))
    }

    @Test
    fun `count budget is shared and cached singleton proofs need no extra probes`() {
        val seen = mutableListOf<Set<PieceId>>()
        assertEquals(
            ShortfallDetection.IrreducibleConflict(setOf(b, c)),
            detect(listOf(a, b, c), cap = 4) {
                seen += it
                if (it.size == 2) noFit() else safeFit()
            },
        )
        assertEquals(listOf(setOf(a), setOf(b), setOf(c), setOf(b, c)), seen)
        assertEquals(
            ShortfallDetection.BudgetExhausted,
            detect(listOf(a, b, c), cap = 3) {
                check(it.size == 1)
                safeFit()
            },
        )
    }

    @Test
    fun `deadline is shared and a late proof does not become a diagnosis`() {
        val clock = TestTimeSource()
        val seen = mutableListOf<Set<PieceId>>()
        val result = detectShortfall(listOf(a, b, c), noFit(), ShortfallBudget(10, 3.seconds), clock) { kept, left ->
            seen += kept
            assertEquals((4 - seen.size).seconds, left)
            clock += if (kept == setOf(a)) 1.seconds else 2.seconds
            if (kept == setOf(a)) safeFit() else noFit()
        }
        assertEquals(ShortfallDetection.BudgetExhausted, result)
        assertEquals(listOf(setOf(a), setOf(b)), seen)
    }

    @Test
    fun `invalid baseline and ambiguous IDs are not probed`() {
        assertEquals(ShortfallDetection.Inconclusive, detect(emptyList()) { error("Empty baseline") })
        assertEquals(ShortfallDetection.Inconclusive, detect(listOf(a, a)) { error("Ambiguous ID") })
        val baseline = Verdict.NoFit(basis(Proof.NONE_ON_GRID), emptyList())
        val result = detectShortfall(listOf(a, b), baseline, ShortfallBudget(10, 1.seconds)) { _, _ ->
            error("Unproven baseline")
        }
        assertEquals(ShortfallDetection.Inconclusive, result)
    }

    private fun detect(pieces: List<PieceId>, cap: Int = 20, probe: (Set<PieceId>) -> Verdict?) =
        detectShortfall(pieces, noFit(), ShortfallBudget(cap, 1.seconds), TestTimeSource()) { kept, _ -> probe(kept) }

    private fun noFit() = Verdict.NoFit(basis(Proof.NONE_ANYWHERE), emptyList())
    private fun safeFit() = Verdict.Fits(
        Layout(emptyList(), emptyList(), null), FoldScheme.FLAT, Um(5), null, basis(Proof.SAFE_LAYOUT),
    )
    private fun basis(proof: Proof) = SearchBasis(Um(1), emptySet(), Um(2), Um(1), proof, 0, 0, 0)
}
