package com.onelastcut.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.StaticLayout
import android.text.TextPaint
import com.onelastcut.core.model.KeyLevel
import com.onelastcut.core.model.Sha256
import com.onelastcut.vision.rectify.QR_QUIET_MODULES
import com.onelastcut.vision.rectify.QrModules
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.serialization.Serializable

/** The parts of the recorded card document (06 §7) that are printed as they are. */
@Serializable
internal data class CardFacts(
    val orderLabel: String,
    val t: Long,
    val tzMin: Int,
    val av: Long,
    val keyLevel: KeyLevel,
    val imageHash: Sha256,
)

/** One A5 page, as a picture or a PDF. The drawing is the recorded plan of the approved layout,
 * not the customer's own view, which may lay the same pieces on the photo. */
internal class SignedCard(
    private val facts: CardFacts,
    private val terms: List<String>,
    private val flaw: FlawBox?,
    private val plan: Bitmap,
    private val code: String,
    private val kid: String?,
    private val qr: QrModules?,
) {
    internal data class Block(val text: String, val size: Float = 10.5f, val bold: Boolean = false)

    internal fun heading(context: Context): List<Block> = with(context) {
        val zone = ZoneOffset.ofTotalSeconds(facts.tzMin * 60)
        val time = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a ('UTC'xxx)", resources.configuration.locales[0])
            .format(Instant.ofEpochMilli(facts.t).atZone(zone))
        listOf(
            Block("One Last Cut", 12f, true),
            Block(getString(R.string.receipt_title), 22f, true),
            Block(getString(R.string.card_time, facts.orderLabel, time)),
        )
    }

    internal fun agreed(context: Context): List<Block> = with(context) {
        val (garment, change, cloth, orientation, source) = terms
        listOfNotNull(
            Block(garment, 16f, true), Block(change), Block(cloth, 11.5f, true), Block(source), Block(terms[5]),
            terms.getOrNull(6)?.let { Block(it, bold = true) },
            flaw?.let { Block(getString(R.string.live_excluded, it.left, it.right, it.top, it.bottom)) },
            Block(orientation, 9f),
        )
    }

    internal fun record(context: Context): List<Block> = with(context) {
        listOfNotNull(
            Block(getString(levelText(facts.keyLevel)), 11.5f, true),
            kid?.let { Block(getString(R.string.card_key, it), 9f) },
            Block(getString(R.string.card_code, code), 11.5f, true),
            Block(getString(if (qr == null) R.string.card_no_qr else R.string.card_compare), 9f),
            Block(getString(R.string.receipt_check), 9f, true),
            Block(getString(R.string.card_limit, facts.av.toString()), 9f),
        )
    }

    /** How far down the page the text ran, and the height left for the layout, in points. */
    internal class Fit(val text: Float, val plan: Float)

    internal fun draw(context: Context, canvas: Canvas): Fit {
        canvas.drawColor(Color.WHITE)
        val rule = Paint().apply { color = MARIGOLD }
        var y = MARGIN
        for (block in heading(context)) y = canvas.block(block, y, WIDE)
        canvas.drawRect(MARGIN, y + 4f, PAGE_WIDTH - MARGIN, y + 7f, rule)
        y += 14f
        for (block in agreed(context)) y = canvas.block(block, y, WIDE)
        rule.color = INK
        canvas.drawRect(MARGIN, FOOT, PAGE_WIDTH - MARGIN, FOOT + 1f, rule)
        val room = RectF(MARGIN, y + 6f, PAGE_WIDTH - MARGIN, FOOT - 8f)
        val scale = minOf(room.width() / plan.width, room.height() / plan.height)
        val half = plan.width * scale / 2 to plan.height * scale / 2
        val box = RectF(
            room.centerX() - half.first, room.centerY() - half.second,
            room.centerX() + half.first, room.centerY() + half.second,
        )
        canvas.drawBitmap(plan, null, box, Paint(Paint.FILTER_BITMAP_FLAG))
        rule.style = Paint.Style.STROKE
        rule.strokeWidth = 0.8f
        canvas.drawRect(box, rule)
        y = FOOT + 8f
        val beside = if (qr == null) WIDE else WIDE - QR_SIDE - 8f
        for (block in record(context)) y = canvas.block(block, y, beside)
        qr?.let { canvas.code(it) }
        return Fit(y, room.height())
    }

    private fun Canvas.block(block: Block, top: Float, width: Float): Float {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = INK
            textSize = block.size
            typeface = if (block.bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        val layout = StaticLayout.Builder.obtain(block.text, 0, block.text.length, paint, width.toInt()).build()
        save()
        translate(MARGIN, top)
        layout.draw(this)
        restore()
        return top + layout.height + 2f
    }

    private fun Canvas.code(modules: QrModules) {
        // Whole picture pixels per module keep the squares sharp. The white border on the right is the page margin.
        val side = (QR_SIDE * PICTURE_SCALE / (modules.size + QR_QUIET_MODULES)).toInt() / PICTURE_SCALE
        val left = PAGE_WIDTH - MARGIN - modules.size * side
        val top = FOOT + 1f + QR_QUIET_MODULES * side
        val black = Paint().apply { color = Color.BLACK }
        for (row in 0 until modules.size) {
            for (column in 0 until modules.size) {
                if (!modules.black(column, row)) continue
                val x = left + column * side
                val y = top + row * side
                drawRect(x, y, x + side, y + side, black)
            }
        }
    }

    fun writePicture(context: Context, output: OutputStream) {
        val page = Bitmap.createBitmap(
            (PAGE_WIDTH * PICTURE_SCALE).toInt(), (PAGE_HEIGHT * PICTURE_SCALE).toInt(), Bitmap.Config.ARGB_8888,
        )
        draw(context, Canvas(page).apply { scale(PICTURE_SCALE, PICTURE_SCALE) })
        check(page.compress(Bitmap.CompressFormat.PNG, 100, output))
        page.recycle()
    }

    fun writePdf(context: Context, output: OutputStream) {
        val document = PdfDocument()
        try {
            val size = PdfDocument.PageInfo.Builder(PAGE_WIDTH.toInt(), PAGE_HEIGHT.toInt(), 1).create()
            val page = document.startPage(size)
            draw(context, page.canvas)
            document.finishPage(page)
            document.writeTo(output)
        } finally {
            document.close()
        }
    }

    private companion object {
        const val PAGE_WIDTH = 420f
        const val PAGE_HEIGHT = 595f
        const val PICTURE_SCALE = 3f
        const val MARGIN = 28f
        const val WIDE = PAGE_WIDTH - 2 * MARGIN
        const val FOOT = 446f
        const val QR_SIDE = 110f
        const val INK = 0xff232321.toInt()
        const val MARIGOLD = 0xfff2992e.toInt()
    }
}

internal fun levelText(level: KeyLevel?): Int = when (level) {
    KeyLevel.STRONGBOX -> R.string.card_signed_strongbox
    KeyLevel.TRUSTED_ENVIRONMENT -> R.string.card_signed_tee
    KeyLevel.SOFTWARE -> R.string.card_signed_software
    KeyLevel.NONE, null -> R.string.card_not_signed
}
