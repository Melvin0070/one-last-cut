package com.onelastcut.app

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
    fun `tight row carries the smallest change as relaxation text`() {
        val tight = view.rows.single { it.tone == VerdictTone.TIGHT }
        assertEquals("Fits if: shorten sleeve by 4 in", tight.fix)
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
    }

    @Test
    fun `nothing fits only once computing is over`() {
        val misses = board.copy(variants = board.variants.drop(2))
        assertTrue(OptionBoardPresenter.present(misses, Canned.cloth, sleeve, computing = false).nothingFits)
        assertFalse(OptionBoardPresenter.present(misses, Canned.cloth, sleeve, computing = true).nothingFits)
        assertFalse(view.nothingFits)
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
