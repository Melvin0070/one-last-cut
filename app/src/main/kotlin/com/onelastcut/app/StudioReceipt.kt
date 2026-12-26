package com.onelastcut.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import com.onelastcut.core.model.Um
import java.io.OutputStream
import java.math.BigDecimal
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

// A comparison code for a manual order. It must never be presented as a signed OrderStore event.
internal fun studioReceipt(ticket: LiveTicket, shapes: List<Outline>): StudioReceipt? {
    if (ticket.practice || !ticket.hasSource) return null
    if (ticket.step != LiveStep.CHECK && ticket.step != LiveStep.DONE) return null
    val approved = ticket.approved ?: return null
    val option = ticket.chosen ?: return null
    val basis = option.fit?.basis ?: return null
    if (LivePlanning.replay(ticket.input, option) != shapes) return null
    val input = ticket.input
    val original = quarterInput(input.values.getValue(OrderField.SLEEVE_LENGTH))?.text ?: return null
    val source = when {
        ticket.scan?.grain == null -> R.string.receipt_manual
        ticket.scan.applyTo(input) == input -> R.string.receipt_scan
        else -> R.string.receipt_corrected
    }
    val key = buildString {
        appendLine("studio-v1|${ticket.id}|$approved|${ticket.photo?.hash}")
        appendLine("${input.length}|${input.width}|$original|${option.sleeve}")
        appendLine("${basis.guard.value}|${basis.pieceGap.value}")
        input.flaw?.let { appendLine("exclude|${it.left}|${it.right}|${it.top}|${it.bottom}|10") }
        for (piece in shapes) {
            append(piece.id)
            for (point in piece.outline.vertices) append("|${point.x.value},${point.y.value}")
            appendLine()
        }
    }
    val code = MessageDigest.getInstance("SHA-256").digest(key.encodeToByteArray())
        .toHexString().take(12).uppercase().chunked(4).joinToString("-")
    return StudioReceipt(
        code, approved, option.sleeve, original, input.length, input.width,
        source, basis.guard, basis.pieceGap, shapes, input.flaw,
    )
}

internal class StudioReceipt(
    val code: String,
    private val approved: Long,
    private val sleeve: String,
    private val original: String,
    private val length: String,
    private val width: String,
    private val source: Int,
    private val guard: Um,
    private val gap: Um,
    private val shapes: List<Outline>,
    private val flaw: FlawBox?,
) {
    internal data class Line(val text: String, val y: Float, val size: Float = 11f, val bold: Boolean = false)

    internal fun lines(context: Context): List<Line> = with(context) {
        fun mm(value: Um) = BigDecimal.valueOf(value.value, 3).stripTrailingZeros().toPlainString()
        val time = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.ROOT)
            .withZone(ZoneOffset.UTC).format(Instant.ofEpochMilli(approved))
        val version = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        val change = if (original == sleeve) {
            getString(R.string.receipt_original)
        } else {
            getString(R.string.receipt_change, original, sleeve)
        }
        listOf(
            Line("One Last Cut · $version", 39f, 12f, true),
            Line(getString(R.string.receipt_title), 71f, 23f, true),
            Line(getString(R.string.receipt_time, time), 92f),
            Line(getString(R.string.receipt_garment, sleeve), 132f, 17f, true),
            Line(change, 151f),
            Line(getString(R.string.receipt_cloth, length, width), 179f, 12f, true),
            Line(getString(R.string.receipt_orientation), 410f),
            Line(getString(source), 428f),
            Line(getString(R.string.receipt_basis, mm(guard), mm(gap)), 446f),
            Line(getString(R.string.receipt_check), 473f, 12f, true),
            Line(getString(R.string.receipt_code, code), 516f, 14f, true),
            Line(getString(R.string.receipt_compare), 538f),
            Line(getString(R.string.receipt_limit), 556f),
        )
    }

    internal fun draw(context: Context, canvas: Canvas) {
        val ink = 0xff232321.toInt()
        val marigold = 0xfff2992e.toInt()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = marigold
        canvas.drawRect(28f, 106f, 392f, 109f, paint)
        paint.color = ink
        canvas.drawRect(28f, 492f, 392f, 493f, paint)
        for (line in lines(context)) {
            paint.typeface = if (line.bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            paint.textSize = line.size
            val measured = paint.measureText(line.text)
            if (measured > 364f) paint.textSize = line.size * 364f / measured
            canvas.drawText(line.text, 28f, line.y, paint)
        }

        val scale = minOf(356f / length.toInt().toFloat(), 193f / width.toInt().toFloat()) / 1000f
        val left = 210f - length.toInt().toFloat() * 500f * scale
        val top = 292f - width.toInt().toFloat() * 500f * scale
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 0.8f
        canvas.drawRect(left, top, 420f - left, 584f - top, paint)
        flaw?.let { box ->
            val points = checkNotNull(box.buffered(length, width)).vertices
            val x0 = left + points[0].x.value * scale
            val y0 = top + points[0].y.value * scale
            val x1 = left + points[2].x.value * scale
            val y1 = top + points[2].y.value * scale
            paint.color = 0xff9c3220.toInt()
            canvas.drawRect(x0, y0, x1, y1, paint)
            canvas.drawLine(x0, y0, x1, y1, paint)
            canvas.drawLine(x1, y0, x0, y1, paint)
            paint.style = Paint.Style.FILL
            paint.textSize = 9f
            val label = context.getString(R.string.live_excluded, box.left, box.right, box.top, box.bottom)
            canvas.drawText(label, 28f, 459f, paint)
        }
        for ((i, shape) in shapes.withIndex()) {
            val path = Path()
            shape.outline.vertices.forEachIndexed { j, point ->
                val x = left + point.x.value * scale
                val y = top + point.y.value * scale
                if (j == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            paint.style = Paint.Style.FILL
            paint.color = if (i % 2 == 0) marigold else 0xfffbecd3.toInt()
            canvas.drawPath(path, paint)
            paint.style = Paint.Style.STROKE
            paint.color = ink
            canvas.drawPath(path, paint)
        }
    }

    fun write(context: Context, output: OutputStream) {
        val document = PdfDocument()
        try {
            val page = document.startPage(PdfDocument.PageInfo.Builder(420, 595, 1).create())
            try {
                draw(context, page.canvas)
            } finally {
                document.finishPage(page)
            }
            document.writeTo(output)
        } finally {
            document.close()
        }
    }
}
