package com.onelastcut.app

import com.onelastcut.core.model.Change
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.model.fakes.Canned
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OptionBoardPresenterTest {
    private val board = Canned.board
    private val sleeve = Um(254_000)
    private val view = OptionBoardPresenter.present(board, Canned.cloth, sleeve, computing = false)

    @Test
    fun `as asked shows a proven no fit with its shortfall rounded up`() {
        assertEquals(VerdictTone.NO_FIT, view.asAskedTone)
        assertEquals("Short by 1 5/8 in", view.asAskedFigure)
    }

    @Test
    fun `rows sort fits, join, not decided, tight`() {
        assertEquals(
            listOf(VerdictTone.FITS, VerdictTone.FITS_JOIN, VerdictTone.NOT_DECIDED, VerdictTone.TIGHT),
            view.rows.map { it.tone },
        )
    }

    @Test
    fun `only fitting rows may show a layout`() {
        view.rows.forEach {
            assertEquals(it.tone == VerdictTone.FITS || it.tone == VerdictTone.FITS_JOIN, it.showsLayout)
        }
    }

    @Test
    fun `clearance rounds down and never overstates room`() {
        assertEquals("Room to spare: 1/4 in", view.rows.first().figure)
    }

    @Test
    fun `tight row carries a suggested change rather than promising a fit`() {
        val tight = view.rows.single { it.tone == VerdictTone.TIGHT }
        assertEquals("Suggested change: shorten sleeve by 4 in", tight.fix)
        assertNull(view.rows.first().fix)
    }

    @Test
    fun `unresolved budget reads as ran out of time`() {
        assertEquals("Ran out of time", view.rows.single { it.tone == VerdictTone.NOT_DECIDED }.figure)
    }

    @Test
    fun `relaxations list the change that fits`() {
        assertEquals("Shorten sleeve by 4 in", view.relaxations.single().change)
        assertEquals(VerdictTone.FITS, view.relaxations.single().tone)
    }

    @Test
    fun `checked changes keep exact dimensions rather than rounding to a different option`() {
        assertEquals(
            "Shorten sleeve by 4 mm",
            OptionBoardPresenter.changeText(Change.ShortenSleeve(Um(250_000)), sleeve),
        )
        assertEquals(
            "Narrow side allowance to 10.001 mm",
            OptionBoardPresenter.changeText(Change.NarrowSideAllowance(Um(10_001)), sleeve),
        )
    }

    @Test
    fun `every verdict has a basis line with grid, turns, margin, photo error and mode`() {
        assertEquals("5 mm grid · turns 0° 180° · margin 6 mm · photo error 1.0 mm · AI read", view.asAskedBasis)
        view.rows.forEach { assertTrue(it.basis.isNotBlank()) }
    }

    @Test
    fun `partial cloth is named on the basis line`() {
        val partial = OptionBoardPresenter.basisLine(board.asOrdered.basis, Canned.cloth.copy(partial = true))
        assertTrue(partial.endsWith("PART OF CLOTH"))
    }

    @Test
    fun `no fit from an unfinished search is never shown as no fit`() {
        val asked = board.asOrdered as Verdict.NoFit
        for (proof in listOf(Proof.INCOMPLETE, Proof.NONE_ON_GRID, Proof.SAFE_LAYOUT)) {
            val unsound = asked.copy(basis = asked.basis.copy(proof = proof))
            assertEquals(VerdictTone.NOT_DECIDED, OptionBoardPresenter.tone(unsound))
        }
    }

    @Test
    fun `fits without a safe layout proof is not shown as fits`() {
        val fit = board.variants.first().verdict as Verdict.Fits
        val unproven = fit.copy(basis = fit.basis.copy(proof = Proof.INCOMPLETE))
        assertEquals(VerdictTone.NOT_DECIDED, OptionBoardPresenter.tone(unproven))
        val noPlacements = fit.copy(layout = fit.layout.copy(placements = emptyList()))
        assertEquals(VerdictTone.NOT_DECIDED, OptionBoardPresenter.tone(noPlacements))
    }

    @Test
    fun `all no fit header requires a completed board with proven misses`() {
        val misses = board.copy(variants = board.variants.map { it.copy(verdict = board.asOrdered) })
        assertTrue(OptionBoardPresenter.present(misses, Canned.cloth, sleeve, computing = false).nothingFits)
        assertFalse(OptionBoardPresenter.present(misses, Canned.cloth, sleeve, computing = true).nothingFits)
        assertFalse(view.nothingFits)
        val partial = Canned.cloth.copy(partial = true)
        assertFalse(OptionBoardPresenter.present(misses, partial, sleeve, computing = false).nothingFits)
        for (uncertain in board.variants.drop(2)) {
            val unresolved = misses.copy(variants = listOf(uncertain))
            assertFalse(OptionBoardPresenter.present(unresolved, Canned.cloth, sleeve, computing = false).nothingFits)
        }
    }

    @Test
    fun `unresolved as asked or relaxation can be retried without variant rows`() {
        val unresolved = board.variants.single { it.verdict is Verdict.Unresolved }.verdict
        val askedOnly = board.copy(asOrdered = unresolved, variants = emptyList(), relaxations = emptyList())
        val retry = OptionBoardPresenter.present(askedOnly, Canned.cloth, sleeve, computing = false)
        assertTrue(retry.canRetry)
        assertFalse(retry.nothingFits)
        assertFalse(OptionBoardPresenter.present(askedOnly, Canned.cloth, sleeve, computing = true).canRetry)
        val relaxation = board.relaxations.single().copy(verdict = unresolved)
        val failedProbe = board.copy(variants = emptyList(), relaxations = listOf(relaxation))
        val probe = OptionBoardPresenter.present(failedProbe, Canned.cloth, sleeve, computing = false)
        assertTrue(probe.canRetry)
        assertEquals(VerdictTone.NOT_DECIDED, probe.relaxations.single().tone)
    }

    @Test
    fun `sample basis does not report a photo measurement or reader run`() {
        val sample = OptionBoardPresenter.present(board, Canned.cloth, sleeve, computing = false, sample = true)
        assertTrue(sample.asAskedBasis.endsWith("canned inputs · not measured"))
        assertFalse(sample.asAskedBasis.contains("photo error"))
        assertFalse(sample.asAskedBasis.contains("AI read"))
    }

    @Test
    fun `incomplete grid verdict has no tight badge or change hint`() {
        val row = board.variants.single { it.verdict is Verdict.Tight }
        val tight = row.verdict as Verdict.Tight
        val incomplete = tight.copy(basis = tight.basis.copy(proof = Proof.INCOMPLETE))
        val snapshot = board.copy(variants = listOf(row.copy(verdict = incomplete)))
        val progress = OptionBoardPresenter.present(snapshot, Canned.cloth, sleeve, computing = true)
        assertEquals(0, progress.decidedCount)
        assertEquals(VerdictTone.NOT_DECIDED, progress.rows.single().tone)
        assertNull(progress.rows.single().fix)
    }

    @Test
    fun `sleeve hem border lands on both sleeves`() {
        val variant = board.variants.first().variant
        assertEquals(
            setOf(PieceId("sleeve_l"), PieceId("sleeve_r")),
            OptionBoardPresenter.borderedPieces(variant, Canned.pieces),
        )
    }

    @Test
    fun `back hem border lands on the back only`() {
        val variant = board.variants.single { it.variant.id.value == "border_back_hem" }.variant
        assertEquals(setOf(PieceId("back")), OptionBoardPresenter.borderedPieces(variant, Canned.pieces))
    }
}
