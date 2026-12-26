package com.onelastcut.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import com.onelastcut.vision.capture.SurveyResult
import kotlin.math.abs
import kotlin.math.roundToInt

// Appearance only. Never derive measurements or cut points from this resampled preview.
internal fun clothTexture(photo: Bitmap, scan: ClothScan, input: TapeInput): Bitmap? {
    val length = scan.grain ?: return null
    val width = scan.width ?: return null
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
    val scale = 960.0 / maxOf(length, width)
    val w = (length * scale).roundToInt()
    val h = (width * scale).roundToInt()
    if (w < 2 || h < 2) return null
    val source = FloatArray(8) { i ->
        val p = points[i / 2]
        (if (i % 2 == 0) p.x else p.y).toFloat()
    }
    val target = floatArrayOf(0f, 0f, w.toFloat(), 0f, w.toFloat(), h.toFloat(), 0f, h.toFloat())
    val matrix = Matrix()
    if (!matrix.setPolyToPoly(source, 0, target, 0, 4) || !matrix.invert(Matrix())) return null
    matrix.mapPoints(source)
    if (source.indices.any { abs(source[it] - target[it]) !in 0f..0.5f }) return null
    return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
        Canvas(it).drawBitmap(photo, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
    }
}
