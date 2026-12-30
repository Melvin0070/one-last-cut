package com.onelastcut.vision.reading

import com.onelastcut.core.model.Mm

/**
 * What a plan on an estimate keeps from the edge. An audited outline also keeps its uncertainty, but whether the photo
 * is audited is not known when the outline is read.
 */
const val ESTIMATE_KEEP_OFF_MM = 10.0

/**
 * Why the colours on the table say that the outer edge of [component] is wrong by more than [uncertainty], or null.
 * [component] is the closed mask with only the largest piece left and is not changed. [cloth] is the mask before
 * closing without what has the mat's colour; the thin strips of mat that the edge's own uncertainty explains are put
 * back into it. [delta] is the distance from the mat's colour.
 */
internal fun ClassicMatMask.contradiction(
    component: ByteArray,
    cloth: ByteArray,
    delta: FloatArray,
    uncertainty: Mm,
): String? {
    val label = component.copyOf()
    flood(label, 0, 0, OUTSIDE)
    return clothOutside(label, delta, uncertainty) ?: matInside(label, cloth, uncertainty)
}

/** A shadow or a print on the mat counts too: nothing here can tell it from cloth. */
private fun ClassicMatMask.clothOutside(label: ByteArray, delta: FloatArray, uncertainty: Mm): String? {
    val edgePx = uncertainty.value / CLASSIC_MM_PER_PIXEL
    val found = ByteArray(size) {
        if (label[it] == OUTSIDE && delta[it] > ClassicMatSegmenter.MIN_CLOTH_CONTRAST) 1 else 0
    }
    for (i in found.indices) {
        if (found[i].toInt() != 1) continue
        val region = 0 until flood(found, i, 1, 2, diagonal = true)
        // A stripe of the mat's colour may lie between the cloth and its border, so a large piece need not touch.
        val counts =
            region.last >= ClassicMatSegmenter.HOLE_MIN_PIXELS || region.any { near(label, queue[it], 1, TOUCH) }
        if (!counts) continue
        val beyond = region.count { !near(label, queue[it], 1, edgePx) }
        if (beyond > 0) return "colour outside the edge, ${beyond.mm2()} beyond ${uncertainty.value} mm"
    }
    return null
}

private fun ClassicMatMask.matInside(label: ByteArray, cloth: ByteArray, uncertainty: Mm): String? {
    val classic = CLASSIC_EDGE_UNCERTAINTY.value
    val edgePx = uncertainty.value / CLASSIC_MM_PER_PIXEL
    // An opening at the edge moves the edge itself. The plan must stay clear of where it can then be.
    val notchPx = minOf(uncertainty.value, ESTIMATE_KEEP_OFF_MM - classic) / CLASSIC_MM_PER_PIXEL
    val found = ByteArray(size) { if (label[it].toInt() == 1 && cloth[it].toInt() == 0) 1 else 0 }
    for (i in found.indices) {
        if (found[i].toInt() != 1) continue
        val region = 0 until flood(found, i, 1, 2, diagonal = true)
        fun beyond(radiusPx: Double) = region.count { !near(label, queue[it], OUTSIDE, radiusPx) }
        val touches = region.any { near(label, queue[it], OUTSIDE, TOUCH) }
        val reaches = touches || region.any { near(label, queue[it], OUTSIDE, edgePx) }
        val limit = if (touches) notchPx else edgePx
        val deep = if (reaches) beyond(limit) else 0
        if (deep > 0) return "mat inside the edge, ${deep.mm2()} beyond ${limit * CLASSIC_MM_PER_PIXEL} mm"
        // An opening that is not at the edge stays in, so that the tailor is asked about it.
        if (touches || beyond(classic / CLASSIC_MM_PER_PIXEL) == 0) for (j in region) cloth[queue[j]] = 1
    }
    return null
}

private fun Int.mm2() = "${this * CLASSIC_MM_PER_PIXEL * CLASSIC_MM_PER_PIXEL} mm2"

private const val OUTSIDE: Byte = 2

/** Reaches the eight neighbours of a pixel. */
private const val TOUCH = 1.5
