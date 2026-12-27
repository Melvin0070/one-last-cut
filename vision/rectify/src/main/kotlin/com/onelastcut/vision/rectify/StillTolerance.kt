package com.onelastcut.vision.rectify

import com.onelastcut.core.model.Mm

/** The most a tape survey may disagree with itself. The capture module's survey check uses the same figure. */
const val STILL_SURVEY_TOLERANCE_MM = 1.0

/**
 * Limits of the still audit (decision 0028, proposed). A photo has two sources of error, so there are two kinds of
 * limit. A tape survey misplaces a whole marker: that is judged in millimetres on the table, through the photo's own
 * local scale, so a sharper photo of the same table is not refused more often. Blur, a lifted sheet or a bad corner
 * bends one marker: that is judged in pixels, after the marker's own shift is taken out.
 *
 * [PROPOSED] is the only place the figures are set. The steel-rule test (section 8, test 2) settles them.
 */
data class StillTolerance(
    /** A marker against its surveyed place, in the transform fitted to all six. */
    val markerPosition: Mm = Mm(STILL_SURVEY_TOLERANCE_MM),
    /** A marker against the transform fitted to the other five, which it cannot pull towards itself. */
    val heldOutMarker: Mm = Mm(2 * STILL_SURVEY_TOLERANCE_MM),
    val cornerPx: Double = 1.0,
    val cornerRmsPx: Double = 0.7,
) {
    init {
        require(
            listOf(markerPosition.value, heldOutMarker.value, cornerPx, cornerRmsPx).all {
                it.isFinite() && it > 0
            },
        )
        require(heldOutMarker.value >= markerPosition.value)
    }

    companion object {
        val PROPOSED = StillTolerance()
    }
}
