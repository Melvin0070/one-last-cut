package com.onelastcut.vision.reading

import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.CutCheck
import com.onelastcut.core.model.CutVerifier
import com.onelastcut.core.model.Layout
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PolygonUm

/**
 * [CutVerifier] over [PlannedCutVerifier]. The [Layout] contract carries no cut lines, so they and the guard are read
 * from the suppliers on every check, letting the app swap them per order.
 *
 * [CutCheck] can only describe a cut that was found and measured. A refused piece (no new hole, an ambiguous or too
 * uncertain read, a moved or partial photo, an unknown piece) is left out of the list, so a missing piece reads as
 * "not verified" and never as a cut within guard. An unusable guard verifies nothing for the same reason.
 */
class LayoutCutVerifier(
    private val cutLines: () -> Map<PieceId, PolygonUm>,
    private val guard: () -> Mm,
    private val sampleStep: Mm = Mm(1.0),
) : CutVerifier {
    override fun check(planned: Layout, before: ClothRecord, after: ClothRecord): List<CutCheck> {
        val band = guard()
        if (!band.value.isFinite() || band.value <= 0) return emptyList()
        return PlannedCutVerifier(cutLines(), band, sampleStep).verify(planned, before, after)
            .filterIsInstance<CutOutcome.Measured>()
            .map { it.check }
    }
}
