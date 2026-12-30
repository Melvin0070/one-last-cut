package com.onelastcut.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import com.onelastcut.app.design.OlcColors
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Um
import kotlin.math.roundToInt

/** What the pieces are drawn on. The screen says which, so a drawing never passes for the customer's own cloth. */
internal enum class PictureSource {
    PHOTO,
    ENTERED_SIZE,

    /** There is a photo, but its size was corrected, so places on it are no longer known. */
    SIZE_CHANGED,

    /** The photo should have carried the pieces and could not. */
    PHOTO_NOT_PLACED,
}

internal class LayoutPicture(val image: Bitmap, val source: PictureSource, val damaged: Boolean)

/** Null when the sheet cannot be drawn. Slow: call it off the main thread. */
internal fun layoutPicture(ticket: LiveTicket, pieces: List<Outline>, photo: Bitmap?): LayoutPicture? {
    val sheet = LivePlanning.sheet(ticket.input) ?: return null
    if (pieces.isEmpty()) return null
    val corners = if (photo != null && ticket.photo != null) {
        ticket.scan?.let { photoCorners(photo, it, ticket.input) }
    } else {
        null
    }
    val page = PicturePage(sheet)
    val onPhoto = corners?.let { photoToPlan(it, page.rectangle()) }
    val source = when (ticket.basis) {
        SizeBasis.TAPE -> PictureSource.ENTERED_SIZE
        SizeBasis.CORRECTED -> PictureSource.SIZE_CHANGED
        SizeBasis.ESTIMATE, SizeBasis.AUDITED ->
            if (onPhoto != null) PictureSource.PHOTO else PictureSource.PHOTO_NOT_PLACED
    }
    val image = page.draw(pieces, photo.takeIf { source == PictureSource.PHOTO }, onPhoto)
    return LayoutPicture(image, source, sheet.avoid.isNotEmpty())
}

/**
 * The whole cloth to one scale, x along the grain. The photo's pixels are never tinted: the customer approves what she
 * sees, so the pieces stand out by their outlines and numbers alone.
 */
private class PicturePage(private val sheet: PlanSheet) {
    private val outline = sheet.cloth?.vertices.orEmpty()
    private val left = minOf(0L, outline.minOfOrNull { it.x.value } ?: 0L)
    private val top = minOf(0L, outline.minOfOrNull { it.y.value } ?: 0L)
    private val long = maxOf(sheet.length.value, outline.maxOfOrNull { it.x.value } ?: 0L) - left
    private val wide = maxOf(sheet.width.value, outline.maxOfOrNull { it.y.value } ?: 0L) - top
    private val scale = LONG_SIDE_PX / maxOf(long, wide)

    /** About one dp when the picture fills a phone's width. */
    private val unit = LONG_SIDE_PX / 340
    private val pad = 4 * unit
    private val strip = 24 * unit
    private val startX = pad - left * scale
    private val startY = pad - top * scale

    fun rectangle(): FloatArray {
        val right = startX + sheet.length.value * scale
        val bottom = startY + sheet.width.value * scale
        return floatArrayOf(startX, startY, right, startY, right, bottom, startX, bottom)
    }

    fun draw(pieces: List<Outline>, photo: Bitmap?, onPhoto: Matrix?): Bitmap {
        val width = (long * scale + 2 * pad).roundToInt()
        val clothBottom = wide * scale + 2 * pad
        val image = Bitmap.createBitmap(width, (clothBottom + strip).roundToInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        val cloth = path(sheet.cloth ?: rectangleOutline())
        if (photo != null && onPhoto != null) {
            canvas.save()
            canvas.clipPath(cloth)
            canvas.drawBitmap(photo, onPhoto, Paint(Paint.FILTER_BITMAP_FLAG))
            canvas.restore()
        } else {
            canvas.drawPath(cloth, fill(Color.WHITE))
        }
        canvas.drawPath(cloth, line(MUTED, 1.2f))
        for ((i, piece) in pieces.withIndex()) {
            val cut = path(piece.outline)
            if (photo == null) canvas.drawPath(cut, fill(if (i % 2 == 0) MARIGOLD else PALE))
            if (photo != null) canvas.drawPath(cut, line(Color.WHITE, 4.5f))
            canvas.drawPath(cut, line(INK, 1.6f))
        }
        for (area in sheet.avoid) damage(canvas, path(area), photo == null)
        for ((i, piece) in pieces.withIndex()) number(canvas, piece.outline, i + 1)
        grain(canvas, width.toFloat(), clothBottom + strip / 2)
        return image
    }

    private fun rectangleOutline() = PolygonUm(
        listOf(0L to 0L, sheet.length.value to 0L, sheet.length.value to sheet.width.value, 0L to sheet.width.value)
            .map { (x, y) ->
                PointUm(Um(x), Um(y))
            },
    )

    private fun damage(canvas: Canvas, area: Path, wash: Boolean) {
        val bounds = RectF().also { area.computeBounds(it, true) }
        canvas.save()
        canvas.clipPath(area)
        if (wash) canvas.drawPath(area, fill(DAMAGE_WASH))
        val reach = bounds.height()
        for ((color, thickness) in listOf(Color.WHITE to 3.5f, DAMAGE to 1.5f)) {
            var x = bounds.left - reach
            while (x < bounds.right) {
                canvas.drawLine(x, bounds.bottom, x + reach, bounds.top, line(color, thickness))
                x += 8 * unit
            }
        }
        canvas.restore()
        canvas.drawPath(area, line(Color.WHITE, 4.5f))
        canvas.drawPath(area, line(DAMAGE, 2f))
    }

    private fun number(canvas: Canvas, outline: PolygonUm, number: Int) {
        val (x, y) = centre(outline)
        canvas.drawCircle(x, y, 12.5f * unit, fill(Color.WHITE))
        canvas.drawCircle(x, y, 11 * unit, fill(INK))
        val text = fill(Color.WHITE).apply {
            textSize = 14 * unit
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        canvas.drawText("$number", x, y - (text.ascent() + text.descent()) / 2, text)
    }

    private fun grain(canvas: Canvas, width: Float, y: Float) {
        val half = minOf(width / 2 - pad, 60 * unit)
        val (from, to) = width / 2 - half to width / 2 + half
        val head = minOf(6 * unit, half / 2)
        val ink = line(INK, 2f)
        canvas.drawLine(from, y, to, y, ink)
        for ((tip, inward) in listOf(from to head, to to -head)) {
            canvas.drawLine(tip, y, tip + inward, y - head, ink)
            canvas.drawLine(tip, y, tip + inward, y + head, ink)
        }
    }

    /** The area's centroid, in picture pixels. */
    private fun centre(outline: PolygonUm): Pair<Float, Float> {
        val points = outline.vertices.map { x(it.x.value).toDouble() to y(it.y.value).toDouble() }
        val (ox, oy) = points.first()
        var twice = 0.0
        var cx = 0.0
        var cy = 0.0
        for ((i, a) in points.withIndex()) {
            val b = points[(i + 1) % points.size]
            val cross = (a.first - ox) * (b.second - oy) - (b.first - ox) * (a.second - oy)
            twice += cross
            cx += (a.first + b.first - 2 * ox) * cross
            cy += (a.second + b.second - 2 * oy) * cross
        }
        if (twice == 0.0) return ox.toFloat() to oy.toFloat()
        return (ox + cx / (3 * twice)).toFloat() to (oy + cy / (3 * twice)).toFloat()
    }

    private fun x(um: Long) = startX + um * scale

    private fun y(um: Long) = startY + um * scale

    private fun path(ring: PolygonUm) = Path().apply {
        for ((i, p) in ring.vertices.withIndex()) {
            if (i == 0) moveTo(x(p.x.value), y(p.y.value)) else lineTo(x(p.x.value), y(p.y.value))
        }
        close()
    }

    private fun fill(shade: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = shade }

    private fun line(shade: Int, thickness: Float) = fill(shade).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeWidth = thickness * unit
    }

    private companion object {
        /** Sharp at the largest zoom offered on a 1080 px wide phone, at about 16 MB a picture. */
        const val LONG_SIDE_PX = 2000f
        val INK = OlcColors.Ink.argb()
        val MUTED = OlcColors.MutedInk.argb()
        val MARIGOLD = OlcColors.Marigold.argb()
        val PALE = OlcColors.WarningWash.argb()
        val DAMAGE = OlcColors.Negative.argb()
        val DAMAGE_WASH = OlcColors.NegativeWash.argb()
    }
}

private fun androidx.compose.ui.graphics.Color.argb() = (value shr 32).toInt()
