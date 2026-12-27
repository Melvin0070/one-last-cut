package com.onelastcut.core.planning

import com.onelastcut.core.model.Change
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.JoinId
import com.onelastcut.core.model.JoinKind
import com.onelastcut.core.model.JoinProposal
import com.onelastcut.core.model.Layout
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.RectUm
import com.onelastcut.core.model.SearchBasis
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PlanningSelectionTest {
    @Test
    fun `scheme then minimum clearance meeting target precede remnant`() {
        val winner = fit(10, 1)
        assertSame(winner, best(fit(11, 10), fit(9, 20), fit(10, 30, FoldScheme.FLAT), winner))
        assertSame(winner, best(fit(9, null), winner))
        assertSame(winner, best(joined(JoinId("side")), winner))
    }

    @Test
    fun `remnant area is exact and offsets then input order settle ties`() {
        // Equal clearance on both sides of the target, so only the remnant and the offsets can decide.
        for (clearance in listOf(8L, 10L)) {
            val winner = fit(clearance, Long.MAX_VALUE, offsets = 1)
            val smaller = fit(clearance, Long.MAX_VALUE - 1)
            val moreOffsets = fit(clearance, Long.MAX_VALUE, offsets = 2)
            val laterTie = fit(clearance, Long.MAX_VALUE, offsets = 1)
            assertSame(winner, best(smaller, moreOffsets, winner, laterTie))
        }
    }

    @Test
    fun `below the target the larger clearance wins over any remnant`() {
        val winner = fit(9, 1)
        assertSame(winner, best(fit(0, Long.MAX_VALUE), winner, fit(8, 50)))
        assertSame(winner, best(winner, fit(0, null)))
        val larger = fit(9, 2)
        assertSame(larger, best(winner, larger))
    }

    @Test
    fun `unknowns cannot decide a winner`() {
        assertIs<LayoutRanking.InsufficientEvidence>(rank(fit(10, 1), fit(10, null)))
        assertIs<LayoutRanking.InsufficientEvidence>(rank(fit(10, 1), fit(10, -1)))
        assertIs<LayoutRanking.InsufficientEvidence>(rank(fit(10, 1), fit(10, 1).copy(distinctTapeOffsets = null)))
        assertIs<LayoutRanking.InsufficientEvidence>(rankLayouts(listOf(fit(10, 1)), Um(10), emptyList()))
        val tight = LayoutCandidate(Verdict.Tight(basis(Proof.NONE_ON_GRID), emptyList()), 0)
        val unresolved = LayoutCandidate(Verdict.Unresolved(basis(Proof.INCOMPLETE), "timeout"), 0)
        assertIs<LayoutRanking.NoVerifiedFit>(rank(tight, unresolved, fit(10, 1, proof = Proof.INCOMPLETE)))
    }

    @Test
    fun `a joined witness only proves the requested named join`() {
        val join = JoinId("side")
        val witness = joined(join).verdict
        val family = CertifiedMonotoneFamily(listOf(Change.AllowJoin(join)))
        assertIs<RelaxationSelection.Found>(smallestRelaxation(noFit(), family) { witness })
        assertIs<RelaxationSelection.Inconclusive>(
            smallestRelaxation(noFit(), family) {
                joined(JoinId("other")).verdict
            },
        )
        assertIs<RelaxationSelection.Inconclusive>(smallestRelaxation(noFit(), family(1)) { witness })
    }

    @Test
    fun `finds first certified fit on the ladder within logarithmic probes`() {
        val witness = fit(10, null).verdict
        var calls = 0
        val result = smallestRelaxation(noFit(), family(64)) {
            calls++
            if ((it as Change.ShortenSleeve).to.value <= 38) witness else noFit()
        }
        val relaxation = assertIs<RelaxationSelection.Found>(result).relaxation
        assertSame(witness, relaxation.verdict)
        assertEquals(shorten(38), relaxation.change)
        assertTrue(calls <= 7)
    }

    @Test
    fun `inconclusive and changed safety probes cannot certify a minimum`() {
        val ambiguous = listOf(
            Verdict.Tight(basis(Proof.NONE_ON_GRID), emptyList()),
            Verdict.Unresolved(basis(Proof.INCOMPLETE), "timeout"),
            Verdict.NoFit(basis(Proof.NONE_ON_GRID), emptyList()),
            Verdict.NoFit(basis(Proof.NONE_ANYWHERE).copy(guard = Um(0)), emptyList()),
            Verdict.NoFit(basis(Proof.NONE_ANYWHERE).copy(pieceGap = Um(0)), emptyList()),
        )
        for (verdict in ambiguous) {
            assertIs<RelaxationSelection.Inconclusive>(
                smallestRelaxation(noFit(), family(8)) {
                    if (it == shorten(1)) fit(10, null).verdict else verdict
                },
            )
        }
        assertIs<RelaxationSelection.Inconclusive>(
            smallestRelaxation(ambiguous.first(), family(8)) {
                error("An unproven baseline cannot certify a change")
            },
        )
    }

    @Test
    fun `invalid families are never probed and proven exhausted families do not offer a change`() {
        val invalid = listOf(
            listOf(shorten(1), shorten(2)),
            listOf(shorten(2), shorten(2)),
            listOf(shorten(2), Change.NarrowSideAllowance(Um(1))),
        )
        for (steps in invalid) {
            assertIs<RelaxationSelection.InvalidFamily>(
                smallestRelaxation(noFit(), CertifiedMonotoneFamily(steps)) {
                    error("Do not probe an invalid family")
                },
            )
        }
        assertIs<RelaxationSelection.NoFitInFamily>(smallestRelaxation(noFit(), family(8)) { noFit() })
        val found =
            assertIs<RelaxationSelection.Found>(smallestRelaxation(noFit(), family(1)) { fit(10, null).verdict })
        assertEquals(shorten(1), found.relaxation.change)
    }

    private fun family(count: Int) = CertifiedMonotoneFamily((count downTo 1).map { shorten(it.toLong()) })
    private fun shorten(to: Long) = Change.ShortenSleeve(Um(to))
    private fun best(vararg options: LayoutCandidate) = assertIs<LayoutRanking.Best>(rank(*options)).candidate
    private fun rank(vararg options: LayoutCandidate) =
        rankLayouts(options.toList(), Um(10), listOf(FoldScheme.LENGTHWISE, FoldScheme.FLAT))

    private fun fit(
        clearance: Long,
        width: Long?,
        scheme: FoldScheme = FoldScheme.LENGTHWISE,
        offsets: Int = 0,
        proof: Proof = Proof.SAFE_LAYOUT,
    ) = LayoutCandidate(
        Verdict.Fits(
            Layout(emptyList(), emptyList(), null), scheme, Um(clearance),
            width?.let { RectUm(Um(0), Um(0), Um(it), Um(2)) }, basis(proof),
        ),
        offsets,
    )
    private fun noFit() = Verdict.NoFit(basis(Proof.NONE_ANYWHERE), emptyList())
    private fun joined(id: JoinId) = LayoutCandidate(
        Verdict.FitsWithJoin(
            Layout(emptyList(), emptyList(), null), FoldScheme.LENGTHWISE,
            JoinProposal(id, JoinKind.HIDDEN, PieceId("back"), Um(1), emptyList(), "side"),
            Um(10), basis(Proof.SAFE_LAYOUT),
        ),
        null,
    )
    private fun basis(proof: Proof) = SearchBasis(Um(1), emptySet(), Um(2), Um(1), proof, 0, 0, 0)
}
