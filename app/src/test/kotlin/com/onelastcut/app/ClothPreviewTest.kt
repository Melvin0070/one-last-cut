package com.onelastcut.app

import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.model.fakes.Canned
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClothPreviewTest {
    private val board = Canned.board
    private fun result(id: String) = board.variants.single { it.variant.id.value == id }

    @Test
    fun `border is drawn on the previewed sleeve for the bordered piece`() {
        val r = result("short_sleeve")
        val preview = assertNotNull(ClothPreviewBuilder.build(r.verdict, r.variant, Canned.pieces, Canned.cloth))
        val sleeve = preview.pieces.single { it.id == PieceId("sleeve_l") }
        assertTrue(sleeve.bordered)
        assertNotNull(sleeve.hem)
        preview.pieces.filter { it.name != "sleeve" }.forEach { assertNull(it.hem) }
    }

    @Test
    fun `the sleeve hem sits on the far end of the sleeve from its cap`() {
        val r = result("short_sleeve")
        val preview = assertNotNull(ClothPreviewBuilder.build(r.verdict, r.variant, Canned.pieces, Canned.cloth))
        val sleeve = preview.pieces.single { it.id == PieceId("sleeve_l") }
        val (a, b) = assertNotNull(sleeve.hem)
        // Turn 0: piece y runs along cloth +x, so the hem (largest piece y) is the largest cloth x of the outline.
        assertEquals(sleeve.outline.maxOf { it.x }, a.x)
        assertEquals(a.x, b.x)
    }

    @Test
    fun `a miss has no preview`() {
        listOf("border_back_hem", "border_neck_piping").forEach {
            val r = result(it)
            assertNull(ClothPreviewBuilder.build(r.verdict, r.variant, Canned.pieces, Canned.cloth))
        }
    }

    @Test
    fun `an unverified or partially unmapped layout is not drawn`() {
        val r = result("short_sleeve")
        val fit = r.verdict as Verdict.Fits
        val unverified = fit.copy(basis = fit.basis.copy(proof = Proof.INCOMPLETE))
        assertNull(ClothPreviewBuilder.build(unverified, r.variant, Canned.pieces, Canned.cloth))
        assertNull(ClothPreviewBuilder.build(fit, r.variant, Canned.pieces.drop(1), Canned.cloth))
    }

    @Test
    fun `preview applies placement turn after rotating the draft into solver frame`() {
        val r = result("short_sleeve")
        val fit = r.verdict as Verdict.Fits
        val placement = fit.layout.placements.first().copy(turn = Turn.DEG_90)
        val rotated = fit.copy(layout = fit.layout.copy(placements = listOf(placement)))
        val piece = Canned.pieces.single { it.id == placement.pieceId }
        val preview = assertNotNull(ClothPreviewBuilder.build(rotated, r.variant, Canned.pieces, Canned.cloth))
        val expected = piece.cutLine.vertices.map {
            DrawPoint(placement.at.x.value / 1000.0 + it.x.value, placement.at.y.value / 1000.0 + it.y.value)
        }
        assertEquals(expected, preview.pieces.single().outline)
    }

    @Test
    fun `remnant and fold lines come from the verdict`() {
        val r = result("short_sleeve")
        val fit = r.verdict as Verdict.Fits
        val preview = assertNotNull(ClothPreviewBuilder.build(r.verdict, r.variant, Canned.pieces, Canned.cloth))
        assertEquals(fit.layout.foldLines.size, preview.folds.size)
        assertNotNull(preview.remnant)
        assertEquals(fit.layout.placements.size, preview.pieces.size)
    }
}
