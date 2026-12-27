package com.onelastcut.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import com.onelastcut.core.model.Bytes
import java.io.ByteArrayOutputStream

private const val LONG_SIDE_PX = 1200f

/**
 * The layout put to the customer, drawn from the same outlines as the approval screen. It is the drawing kept in the
 * order's record, not a capture of the screen.
 */
internal fun layoutImage(input: TapeInput, shapes: List<Outline>): Bytes {
    val sheet = checkNotNull(LivePlanning.sheet(input))
    val length = sheet.length.value / 1000f
    val width = sheet.width.value / 1000f
    val scale = LONG_SIDE_PX / maxOf(length, width)
    val image = Bitmap.createBitmap(
        (length * scale).toInt().coerceAtLeast(1), (width * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888,
    )
    val canvas = Canvas(image)
    canvas.drawColor(Color.WHITE)
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xfff2992e.toInt() }
    val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xff232321.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    fun draw(points: List<Pair<Long, Long>>, filled: Boolean) {
        val path = Path()
        for ((i, point) in points.withIndex()) {
            val x = point.first * scale / 1000
            val y = point.second * scale / 1000
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        if (filled) canvas.drawPath(path, fill)
        canvas.drawPath(path, line)
    }
    for (shape in shapes) draw(shape.outline.vertices.map { it.x.value to it.y.value }, filled = true)
    for (area in sheet.avoid) draw(area.vertices.map { it.x.value to it.y.value }, filled = false)
    val out = ByteArrayOutputStream()
    check(image.compress(Bitmap.CompressFormat.PNG, 100, out))
    image.recycle()
    return Bytes(out.toByteArray())
}
