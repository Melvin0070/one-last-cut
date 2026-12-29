package com.onelastcut.app

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.core.content.IntentCompat
import com.onelastcut.orders.ApprovalCheck
import com.onelastcut.orders.CardCheck
import com.onelastcut.orders.ProofCheck
import java.io.File
import kotlinx.coroutines.runBlocking

private const val WAIT_MS = 120_000L

/**
 * One taped order through approval to a shared card, on the real Keystore, PDF writer, OpenCV and FileProvider. It
 * makes its own order and deletes it again. Nothing is sent to another app.
 */
class SignedCardInstrumentation : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val result = runCatching { exerciseCard() }
        val report = result.fold({ "Signed card checks passed: $it" }, { it.stackTraceToString() })
        val code = if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED
        finish(code, Bundle().apply { putString(REPORT_KEY_STREAMRESULT, "$report\n") })
    }

    private fun LiveOrders.step(act: LiveOrders.() -> Unit) {
        runOnMainSync { act() }
        val deadline = System.currentTimeMillis() + WAIT_MS
        while (busy) {
            check(System.currentTimeMillis() < deadline) { "The order never settled" }
            Thread.sleep(20)
        }
        waitForIdleSync()
        check(error == null) { targetContext.getString(error!!) }
    }

    private fun exerciseCard(): String {
        val app = targetContext.applicationContext as OneLastCutApp
        lateinit var model: LiveOrders
        runOnMainSync { model = LiveOrders(app, app.studio) }
        model.step {}
        model.step { create("Card check", true) }
        val id = model.active!!.id
        try {
            val size = TapeInput("1800", "1300", sampleSizeM, "6")
            model.step { cloth(size.copy(values = emptyMap(), alternate = "")) }
            model.step { plan(size) }
            model.step { choose(0) }
            model.step { respond(true) }
            return checkCard(app, model).also {
                model.step { confirm() }
                check(model.active!!.step == LiveStep.MARK)
            }
        } finally {
            runOnMainSync { model.home() }
            model.step { delete(orders.single { it.id == id }) }
        }
    }

    private fun checkCard(app: OneLastCutApp, model: LiveOrders): String = runBlocking {
        val ticket = model.active!!
        val signed = model.cards.approval(ticket.id)
        check(signed is ApprovalCheck.Signed) { "$signed, ${model.cards.signingFault}" }
        val files = checkNotNull(model.cards.make(app, ticket, model.layouts.getValue(ticket.selection!!)))
        val scratch = File(app.cacheDir, "card-check.pdf")
        val proof = model.cards.read(checkNotNull(files.proof).readBytes(), scratch)
        check(proof is CardReading.Proof && proof.check is ProofCheck.Valid) { "$proof" }
        for ((file, type) in listOf(files.picture to "image/png", files.pdf to "application/pdf")) {
            val uri = IntentCompat.getParcelableExtra(
                shareIntent(app, file, type), Intent.EXTRA_STREAM, Uri::class.java,
            )!!
            val sent = app.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
            check(sent.contentEquals(file.readBytes()))
            val read = model.cards.read(sent, scratch)
            if (files.hasQr) {
                val found = (read as? CardReading.Card)?.check
                check(found is CardCheck.Matches && found.stands && found.eventHash == signed.eventHash) { "$read" }
            } else {
                check(read == CardReading.NoReader) { "$read" }
            }
        }
        val qr = if (files.hasQr) "QR code read back from the picture and the PDF" else "no QR code on this device"
        "${signed.level}, $qr"
    }
}
