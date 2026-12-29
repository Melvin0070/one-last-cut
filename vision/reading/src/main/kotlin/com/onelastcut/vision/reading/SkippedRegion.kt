package com.onelastcut.vision.reading

enum class SkippedKind {
    /** Read as background, then filled by the 2 mm closing: a slit, a nick or a pinhole. */
    CLOSED_GAP,

    /** An opening too small to be reported as a cut-out (4 cm²). */
    SMALL_HOLE,

    /** Large enough for a cut-out, but not clearly the mat's colour: a dark motif, or a cut over something else. */
    UNCLEAR,
}

/**
 * Background inside the cloth that a reading left out of its holes. It may be a real cut: whoever takes the
 * reading must put every one to the tailor before a piece can lie there. Corners are the pixel-edge bounds
 * in the same crop-local frame as the outline.
 */
data class SkippedRegion(
    val topLeft: ClassicMatPoint,
    val bottomRight: ClassicMatPoint,
    val areaMm2: Double,
    val kind: SkippedKind,
)
