package com.onelastcut.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.onelastcut.core.model.ChainStatus
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.StoredDoc
import com.onelastcut.orders.ApprovalCheck
import com.onelastcut.orders.CardCheck
import com.onelastcut.orders.ProofCheck
import com.onelastcut.orders.RoomOrderStore
import com.onelastcut.orders.checkProof
import com.onelastcut.orders.shortCode
import com.onelastcut.vision.rectify.QrCodes
import com.onelastcut.vision.rectify.QrDrawing
import com.onelastcut.vision.rectify.QrReading
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

private const val MAX_READ_PIXELS = 6_000_000L

/** The files made for one approval, in the export folder that is emptied at the next start. */
internal class CardFiles(val picture: File, val pdf: File, val proof: File?, val hasQr: Boolean)

/** What came of checking a scanned or opened card. */
internal sealed interface CardReading {
    data class Card(val check: CardCheck) : CardReading

    /** [ownKey] is true when this phone made the key in the file. False says only that the key is unknown here. */
    data class Proof(val check: ProofCheck, val ownKey: Boolean) : CardReading
    data object NoCode : CardReading
    data object NoReader : CardReading

    /** The file is damaged, empty, locked, or no kind the app reads. */
    data object Unreadable : CardReading

    /** The file was read but the check itself broke off, so it says nothing about the card. */
    data object Failed : CardReading
}

/** Whether marking may start from an approval. */
internal sealed interface MarkingCheck {
    data object Allowed : MarkingCheck
    data object Unsigned : MarkingCheck
    data class Broken(val fault: ChainStatus.Broken) : MarkingCheck
}

/** The studio's approval cards: made from the verified record, and checked against it again. */
internal class ApprovalCards(
    private val store: RoomOrderStore,
    private val filesDir: File,
    /** False once the tailor has gone back past the approval, which the record itself does not hold yet. */
    private val approvalInUse: suspend (OrderId) -> Boolean,
) {
    suspend fun approval(id: String): ApprovalCheck = withContext(Dispatchers.IO) { store.approval(OrderId(id)) }

    /** Why an approval was left unsigned, as the phone reported it. */
    val signingFault get() = store.signingFault

    /** Only a signature that verifies on this record lets marking start. */
    suspend fun marking(id: String): MarkingCheck = when (val check = approval(id)) {
        is ApprovalCheck.Signed -> MarkingCheck.Allowed
        is ApprovalCheck.NotVerified -> MarkingCheck.Broken(check.fault)
        is ApprovalCheck.Unsigned, ApprovalCheck.None -> MarkingCheck.Unsigned
    }

    /** Null when there is no approval that verifies, or the plan on screen is not the one in the record. */
    suspend fun make(context: Context, ticket: LiveTicket, shapes: List<Outline>): CardFiles? =
        withContext(Dispatchers.IO) {
            val receipt = studioReceipt(ticket, shapes) ?: return@withContext null
            val id = OrderId(ticket.id)
            val check = store.approval(id)
            val seq = when (check) {
                is ApprovalCheck.Signed -> check.seq
                is ApprovalCheck.Unsigned -> check.seq
                is ApprovalCheck.NotVerified, ApprovalCheck.None -> return@withContext null
            }
            val order = store.order(id).first()
            // The order's name can be the customer's, and a card leaves the phone, so only the number is printed.
            val issued = store.issueCard(id, seq, shopName = "", orderLabel = "#${order.orderNo}")
            val facts = json.decodeFromString<CardFacts>(issued.doc.canonical.value.decodeToString())
            val image = checkNotNull(BitmapFactory.decodeFile(shown(id, facts.imageHash).path))
            val qr = (QrCodes.draw(issued.code.text) as? QrDrawing.Ready)?.modules
            val card = SignedCard(
                facts, receipt.terms(context), ticket.input.flaw, image, shortCode(issued.code.eventHash),
                (check as? ApprovalCheck.Signed)?.kid?.value, qr,
            )
            val folder = File(context.cacheDir, "exports/${order.orderNo}")
            folder.deleteRecursively()
            check(folder.mkdirs())
            val name = "one-last-cut-${shortCode(issued.code.eventHash)}"
            val files = CardFiles(
                File(folder, "$name.png"), File(folder, "$name.pdf"),
                store.proof(id, seq)?.let { bytes -> File(folder, "$name.json").apply { writeBytes(bytes.value) } },
                hasQr = qr != null,
            )
            Stages.time(Stage.CARD) {
                files.picture.outputStream().use { card.writePicture(context, it) }
                files.pdf.outputStream().use { card.writePdf(context, it) }
            }
            image.recycle()
            files
        }

    private suspend fun shown(id: OrderId, hash: Sha256) =
        File(filesDir, (store.read(id, hash) as StoredDoc.Present).file.path)

    /** What [load] gives, checked. Null from it is a file that could not be opened. */
    suspend fun check(scratch: File, load: suspend () -> ByteArray?): CardReading = try {
        load()?.let { read(it, scratch) } ?: CardReading.Unreadable
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        CardReading.Failed
    }

    /** Takes a photo or picture of a card, its PDF, or the signature file shared with it. */
    suspend fun read(file: ByteArray, scratch: File): CardReading = withContext(Dispatchers.IO) {
        when {
            file.startsWith("{") -> {
                val check = checkProof(file)
                CardReading.Proof(check, ownKey = check is ProofCheck.Valid && store.isOwnKey(check))
            }
            file.startsWith("%PDF") -> firstPage(file, scratch)?.let { code(it) } ?: CardReading.Unreadable
            else -> picture(file)?.let { code(it) } ?: CardReading.Unreadable
        }
    }

    private fun ByteArray.startsWith(text: String) = size >= text.length && decodeToString(0, text.length) == text

    private suspend fun code(image: Bitmap): CardReading {
        // The detector misses a sharp code that is very large and a small one that is shrunk, so both sizes are tried.
        for (shrink in 1..3) {
            val at = if (shrink == 1) {
                image
            } else {
                Bitmap.createScaledBitmap(image, image.width / shrink, image.height / shrink, true)
            }
            when (val found = QrCodes.read(at.width, at.height, at.luma())) {
                is QrReading.Text -> return CardReading.Card(card(found.value))
                QrReading.Unavailable -> return CardReading.NoReader
                QrReading.NoCode -> Unit
            }
        }
        return CardReading.NoCode
    }

    /** The code of a card against this phone's record, and against what the tailor has done since. */
    suspend fun card(code: String): CardCheck {
        val check = store.checkCard(code)
        if (check !is CardCheck.Matches || !check.stands) return check
        return check.copy(stands = approvalInUse(check.orderId))
    }

    private fun picture(file: ByteArray): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(file, 0, file.size, options)
        if (options.outWidth < MIN_SIDE || options.outHeight < MIN_SIDE) return null
        var sample = 1
        while (options.outWidth.toLong() * options.outHeight / (sample * sample) > MAX_READ_PIXELS) sample *= 2
        val chosen = BitmapFactory.Options().apply { inSampleSize = sample }
        // A very long strip shrinks to nothing, and the reader scales it down further.
        return BitmapFactory.decodeByteArray(file, 0, file.size, chosen)?.takeIf { minOf(it.width, it.height) >= 3 }
    }

    private fun firstPage(file: ByteArray, scratch: File): Bitmap? = try {
        scratch.writeBytes(file)
        ParcelFileDescriptor.open(scratch, ParcelFileDescriptor.MODE_READ_ONLY).use { open ->
            PdfRenderer(open).use { document ->
                if (document.pageCount == 0) return null
                document.openPage(0).use { page ->
                    if (page.width <= 0 || page.height <= 0) return null
                    val scale = PAGE_LONG_SIDE / maxOf(page.width, page.height)
                    val image = Bitmap.createBitmap(
                        (page.width * scale).toInt().coerceAtLeast(MIN_SIDE),
                        (page.height * scale).toInt().coerceAtLeast(MIN_SIDE), Bitmap.Config.ARGB_8888,
                    )
                    image.eraseColor(Color.WHITE)
                    page.render(image, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    image
                }
            }
        }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        // A PDF with a password.
        null
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: IllegalStateException) {
        // The renderer reports a page it cannot load this way.
        null
    } finally {
        scratch.delete()
    }

    private companion object {
        const val MIN_SIDE = 60
        const val PAGE_LONG_SIDE = 1800f
        val json = Json { ignoreUnknownKeys = true }
    }
}

private fun Bitmap.luma(): ByteArray {
    val pixels = IntArray(width * height)
    getPixels(pixels, 0, width, 0, 0, width, height)
    return ByteArray(pixels.size) { i ->
        val p = pixels[i]
        ((Color.red(p) * 299 + Color.green(p) * 587 + Color.blue(p) * 114) / 1000).toByte()
    }
}
