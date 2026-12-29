package com.onelastcut.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import com.onelastcut.vision.capture.SurveyResult
import kotlin.math.abs
import kotlin.math.roundToInt

/** The photographed corners in pixels of [photo], or null when they cannot place its cloth on the plan. */
internal fun photoCorners(photo: Bitmap, scan: ClothScan, input: TapeInput): FloatArray? {
    if (scan.grain == null || scan.width == null) return null
    if (!input.measured || scan.applyTo(input) != input || scan.corners.size != 4) return null
    if (photo.isRecycled || photo.config == Bitmap.Config.HARDWARE || scan.table?.solve() !is SurveyResult.Solved) {
        return null
    }
    val points = scan.corners.map {
        if (it.x !in 0.0..1.0 || it.y !in 0.0..1.0) return null
        ScanPoint(it.x * photo.width, it.y * photo.height)
    }
    for (i in points.indices) {
        val edge = points[(i + 1) % 4] - points[i]
        val next = points[(i + 2) % 4] - points[(i + 1) % 4]
        // Consistent clockwise turns in photo coordinates, at least one pixel off either edge.
        if (edge.cross(next) <= maxOf(edge.length(), next.length())) return null
    }
    return FloatArray(8) { i ->
        val p = points[i / 2]
        (if (i % 2 == 0) p.x else p.y).toFloat()
    }
}

/** Takes the photo to a drawing whose sized rectangle has the corners [target]. */
internal fun photoToPlan(corners: FloatArray, target: FloatArray): Matrix? {
    val matrix = Matrix()
    if (!matrix.setPolyToPoly(corners, 0, target, 0, 4) || !matrix.invert(Matrix())) return null
    val mapped = corners.copyOf()
    matrix.mapPoints(mapped)
    return if (mapped.indices.any { abs(mapped[it] - target[it]) !in 0f..0.5f }) null else matrix
}

// Appearance only. Never derive measurements or cut points from this resampled preview.
internal fun clothTexture(photo: Bitmap, scan: ClothScan, input: TapeInput): Bitmap? {
    val length = scan.grain ?: return null
    val width = scan.width ?: return null
    val corners = photoCorners(photo, scan, input) ?: return null
    val scale = 960.0 / maxOf(length, width)
    val w = (length * scale).roundToInt()
    val h = (width * scale).roundToInt()
    if (w < 2 || h < 2) return null
    val target = floatArrayOf(0f, 0f, w.toFloat(), 0f, w.toFloat(), h.toFloat(), 0f, h.toFloat())
    val matrix = photoToPlan(corners, target) ?: return null
    return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
        Canvas(it).drawBitmap(photo, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
    }
}
