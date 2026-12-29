package com.onelastcut.app

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.net.Uri
import android.os.Looper
import androidx.core.content.IntentCompat
import com.onelastcut.core.model.EventType
import com.onelastcut.core.model.KeyLevel
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.Sha256
import com.onelastcut.orders.ApprovalCheck
import com.onelastcut.orders.CardCheck
import com.onelastcut.orders.ProofCheck
import com.onelastcut.orders.openOrderStore
import com.onelastcut.vision.rectify.QrModules
import java.io.File
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [ShadowPdfDocument::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class SignedCardTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val keys = (app as TestApp).keys
    private val scope = CoroutineScope(SupervisorJob())
    private val input = TapeInput("1800", "1300", sampleSizeM, "6")

    @AfterTest
    fun close() = scope.cancel()

    private fun studio() = LiveOrders(app, StudioStore.open(app, scope)).also { it.settle() }

    private fun LiveOrders.settle() {
        val deadline = System.nanoTime() + 60_000_000_000
        shadowOf(Looper.getMainLooper()).idle()
        while (busy) {
            check(System.nanoTime() < deadline) { "The order never settled" }
            Thread.sleep(5)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun LiveOrders.run(act: LiveOrders.() -> Unit): LiveOrders {
        act()
        settle()
        assertNull(error)
        return this
    }

    private fun LiveOrders.approve() = run { plan(input) }.run { choose(1) }.run { respond(true) }

    private fun approved() = studio().run { create("Meena's silk", true) }
        .run { cloth(input.copy(values = emptyMap(), alternate = "")) }.approve()

    private fun LiveOrders.card(context: Context = app) = runBlocking {
        val ticket = active!!
        assertNotNull(cards.make(context, ticket, layouts.getValue(ticket.selection!!)))
    }

    private fun LiveOrders.approval() = runBlocking { cards.approval(active!!.id) }

    private fun LiveOrders.read(file: ByteArray) = runBlocking { cards.read(file, File(app.cacheDir, "check.pdf")) }

    private fun steps(id: String) = runBlocking {
        openOrderStore(app, {
            null
        }, { "" }, keys).use { assertNotNull(it.history(OrderId(id))).map { e -> e.event.type } }
    }

    /** The store guards its rows with triggers, so an edit has to take them off first. */
    private fun tamper(sql: String) =
        SQLiteDatabase.openDatabase(app.getDatabasePath("olc-orders.db").path, null, SQLiteDatabase.OPEN_READWRITE)
            .use { db ->
                val guards = db.rawQuery("SELECT name, sql FROM sqlite_master WHERE type = 'trigger'", null).use {
                    buildMap { while (it.moveToNext()) put(it.getString(0), it.getString(1)) }
                }
                for (name in guards.keys) db.execSQL("DROP TRIGGER $name")
                db.execSQL(sql)
                for (guard in guards.values) db.execSQL(guard)
            }

    @Test
    fun `a signed approval lets marking start and its card shares only the card files`() {
        val model = approved()
        val signed = assertIs<ApprovalCheck.Signed>(model.approval())
        assertEquals(KeyLevel.TRUSTED_ENVIRONMENT, signed.level)
        val files = model.card()
        assertEquals(1260 to 1785, BitmapFactory.decodeFile(files.picture.path).let { it.width to it.height })
        assertTrue(files.pdf.length() > 0)
        // OpenCV has no JVM build, so the card says there is no QR code instead of carrying a wrong one.
        assertEquals(false, files.hasQr)

        val proof = assertNotNull(files.proof)
        val checked = assertIs<CardReading.Proof>(model.read(proof.readBytes()))
        assertEquals(signed.eventHash, assertIs<ProofCheck.Valid>(checked.check).eventHash)
        assertEquals(CardReading.NoReader, model.read(files.picture.readBytes()))
        assertEquals(CardReading.Unreadable, model.read("notes".toByteArray()))
        assertTrue(listOf(files.picture, files.pdf, proof).none { "Meena" in it.name || "Meena" in it.readText() })

        val share = shareIntent(app, files.picture, "image/png")
        assertEquals(Intent.ACTION_SEND to "image/png", share.action to share.type)
        assertTrue(share.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        val uri = assertNotNull(IntentCompat.getParcelableExtra(share, Intent.EXTRA_STREAM, Uri::class.java))
        assertEquals("content" to "${app.packageName}.cards", uri.scheme to uri.authority)
        val shared = assertNotNull(app.contentResolver.openInputStream(uri)).use { it.readBytes() }
        assertContentEquals(files.picture.readBytes(), shared)

        model.run { confirm() }
        assertEquals(LiveStep.MARK, model.active!!.step)
    }

    @Test
    fun `making a card twice records it once and does not move the order`() {
        val model = approved()
        val id = model.active!!.id
        model.card()
        model.card()
        assertEquals(1, steps(id).count { it == EventType.CARD_ISSUED })
        val again = studio()
        again.run { open(orders.single()) }
        assertEquals(LiveStep.CHECK, again.active!!.step)
        assertNotNull(again.active!!.approved)
        again.run { confirm() }.run { advance(1) }
        assertEquals(1, again.active!!.point)
    }

    @Test
    fun `an unsigned approval is labelled, blocks marking, and a signed one unblocks it`() {
        keys.available = false
        val model = approved()
        assertIs<ApprovalCheck.Unsigned>(model.approval())
        assertNull(model.card().proof)
        model.confirm()
        model.settle()
        assertEquals(R.string.card_mark_unsigned, model.error)
        assertEquals(LiveStep.CHECK, model.active!!.step)
        keys.available = true
        model.run { edit() }.run { cloth(input.copy(values = emptyMap(), alternate = "")) }.approve().run { confirm() }
        assertEquals(LiveStep.MARK, model.active!!.step)
    }

    @Test
    fun `a swapped signature stops marking, the card and the next opening`() {
        val model = approved()
        val ticket = model.active!!
        val shapes = model.layouts.getValue(ticket.selection!!)
        tamper("UPDATE store_event SET signature = x'3006020101020101' WHERE signature IS NOT NULL")
        assertIs<ApprovalCheck.NotVerified>(model.approval())
        assertNull(runBlocking { model.cards.make(app, ticket, shapes) })
        model.confirm()
        model.settle()
        assertEquals(R.string.card_signature_broken, model.error)
        assertEquals(LiveStep.CHECK, model.active!!.step)
        val again = studio()
        again.open(again.orders.single())
        again.settle()
        assertEquals(R.string.card_signature_broken, again.error)
        assertNull(again.active)
    }

    @Test
    fun `the page fits in both languages, with and without a code, whatever the key level`() {
        val plan = Bitmap.createBitmap(1200, 900, Bitmap.Config.ARGB_8888).apply { eraseColor(0xffdddddd.toInt()) }
        val model = approved()
        val ticket = model.active!!
        val receipt = assertNotNull(studioReceipt(ticket, model.layouts.getValue(ticket.selection!!)))
        // A 134-character code is version 8: 49 modules a side.
        val modules = QrModules(49, BooleanArray(49 * 49) { it % 49 == 0 || it / 49 == 48 || it % 3 == 0 })
        for (language in listOf("en", "hi")) {
            val config = Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }
            val context = app.createConfigurationContext(config)
            for (level in KeyLevel.entries) {
                for (qr in listOf(null, modules)) {
                    val facts = CardFacts("#42", 1797502530000, 330, 12, level, Sha256("0".repeat(64)))
                    val kid = "f910152c80be10ee".takeIf { level != KeyLevel.NONE }
                    val flaw = FlawBox("100", "200", "300", "400")
                    val card = SignedCard(facts, receipt.terms(context), flaw, plan, "CD44-8E66-C457", kid, qr)
                    val page = Bitmap.createBitmap(1260, 1785, Bitmap.Config.ARGB_8888)
                    val end = card.draw(context, Canvas(page).apply { scale(3f, 3f) })
                    assertTrue(end.text <= 595f - 14f, "$language $level ends at ${end.text}")
                    assertTrue(end.plan >= 130f, "$language $level leaves ${end.plan} for the layout")
                    assertEquals(language == "hi", card.record(context).any { b -> b.text.any { it in 'ऀ'..'ॿ' } })
                }
            }
        }
    }

    @Test
    fun `a code is checked against this phone's record`() {
        val model = approved()
        model.card()
        val id = OrderId(model.active!!.id)
        runBlocking {
            openOrderStore(app, { null }, { "" }, keys).use { store ->
                val seq = assertIs<ApprovalCheck.Signed>(store.approval(id)).seq
                val issued = store.issueCard(id, seq, "", "#1")
                assertEquals(id, assertIs<CardCheck.Matches>(store.checkCard(issued.code.text)).orderId)
            }
        }
        assertEquals(1, steps(id.value).count { it == EventType.CARD_ISSUED })
    }
}
