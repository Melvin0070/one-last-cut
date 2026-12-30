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
    val sheet = LivePlanning.sheet(input) ?: return null
    val key = buildString {
        appendLine("studio-v1|${ticket.id}|$approved|${ticket.photo?.hash}")
        appendLine("${input.length}|${input.width}|$original|${option.sleeve}")
        appendLine("${basis.guard.value}|${basis.pieceGap.value}")
        input.flaw?.let { appendLine("exclude|${it.left}|${it.right}|${it.top}|${it.bottom}|10") }
        input.photo?.let { photo ->
            photo.outline?.let {
                appendLine("outline|${it.uncertainty.value}|${it.guard.value}|${it.outer}|${it.holes}")
            }
            for (area in photo.avoid) appendLine("avoid|$area")
        }
        input.remnant?.let { appendLine("remnant|$it") }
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
        ticket.basis, basis.guard, basis.pieceGap, shapes, input.flaw, sheet, input.remnant,
    )
}

internal class StudioReceipt(
    val code: String,
    private val approved: Long,
    private val sleeve: String,
    private val original: String,
    private val length: String,
    private val width: String,
    private val basis: SizeBasis,
    private val guard: Um,
    private val gap: Um,
    private val shapes: List<Outline>,
    private val flaw: FlawBox?,
    private val sheet: PlanSheet,
    private val remnant: Remnant?,
) {
    internal data class Line(val text: String, val y: Float, val size: Float = 11f, val bold: Boolean = false)

    /** Without this a card for the rest of an order reads as if the whole garment were still to cut. */
    private fun Context.cutBefore(remnant: Remnant): String {
        val pieces = remnant.cut.joinToString(", ") { piece -> pieceText(piece.id)?.let(::getString) ?: piece.id }
        return if (pieces.isEmpty()) {
            getString(R.string.card_cut_none_usable)
        } else {
            getString(R.string.card_cut_before, pieces)
        }
    }

    /**
     * What was agreed: garment, change, cloth, orientation, where the size came from, how it was checked, and for a
     * second approval what was cut before it.
     */
    internal fun terms(context: Context): List<String> = with(context) {
        fun mm(value: Um) = BigDecimal.valueOf(value.value, 3).stripTrailingZeros().toPlainString()
        val change = if (original == sleeve) {
            getString(R.string.receipt_original)
        } else {
            getString(R.string.receipt_change, original, sleeve)
        }
        val source = when (basis) {
            SizeBasis.TAPE -> R.string.receipt_manual
            SizeBasis.ESTIMATE -> R.string.receipt_scan
            SizeBasis.CORRECTED -> R.string.receipt_corrected
            SizeBasis.AUDITED -> R.string.receipt_audited
        }
        val checked = when (basis) {
            SizeBasis.TAPE, SizeBasis.CORRECTED -> R.string.receipt_basis
            SizeBasis.ESTIMATE -> R.string.receipt_basis_estimate
            SizeBasis.AUDITED -> R.string.receipt_basis_audited
        }
        listOfNotNull(
            getString(R.string.receipt_garment, sleeve), change, getString(R.string.receipt_cloth, length, width),
            getString(R.string.receipt_orientation), getString(source), getString(checked, mm(guard), mm(gap)),
            remnant?.let { cutBefore(it) },
        )
    }

    internal fun lines(context: Context): List<Line> = with(context) {
        val (garment, change, cloth, orientation, source) = terms(this)
        val time = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.ROOT)
            .withZone(ZoneOffset.UTC).format(Instant.ofEpochMilli(approved))
        val version = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        listOf(
            Line("One Last Cut · $version", 39f, 12f, true),
            Line(getString(R.string.receipt_title), 71f, 23f, true),
            Line(getString(R.string.receipt_time, time), 92f),
            Line(garment, 132f, 17f, true),
            Line(change, 151f),
            Line(cloth, 179f, 12f, true),
            Line(orientation, 410f),
            Line(source, 428f),
            Line(terms(this)[5], 446f),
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

        val scale = minOf(356f / sheet.length.value, 193f / sheet.width.value)
        val left = 210f - sheet.length.value * scale / 2
        val top = 292f - sheet.width.value * scale / 2
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 0.8f
        canvas.drawRect(left, top, 420f - left, 584f - top, paint)
        for (area in sheet.avoid) {
            val x0 = left + area.vertices.minOf { it.x.value } * scale
            val y0 = top + area.vertices.minOf { it.y.value } * scale
            val x1 = left + area.vertices.maxOf { it.x.value } * scale
            val y1 = top + area.vertices.maxOf { it.y.value } * scale
            paint.color = 0xff9c3220.toInt()
            canvas.drawRect(x0, y0, x1, y1, paint)
            canvas.drawLine(x0, y0, x1, y1, paint)
            canvas.drawLine(x1, y0, x0, y1, paint)
        }
        flaw?.let { box ->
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
