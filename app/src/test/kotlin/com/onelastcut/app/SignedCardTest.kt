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
import com.onelastcut.app.design.OlcTone
import com.onelastcut.core.model.BlobRole
import com.onelastcut.core.model.BlobSource
import com.onelastcut.core.model.Bytes
import com.onelastcut.core.model.ChainFault
import com.onelastcut.core.model.EventDraft
import com.onelastcut.core.model.EventType
import com.onelastcut.core.model.KeyLevel
import com.onelastcut.core.model.LogEntry
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.Payload
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.StoredDoc
import com.onelastcut.orders.ApprovalCheck
import com.onelastcut.orders.CardCheck
import com.onelastcut.orders.ProofCheck
import com.onelastcut.orders.ProofFault
import com.onelastcut.orders.openOrderStore
import com.onelastcut.orders.openRunLog
import com.onelastcut.vision.rectify.QrModules
import java.io.File
import java.util.Locale
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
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

    @After
    fun close() = scope.cancel()

    private fun studio() = unhurriedOrders(app, StudioStore.open(app, scope)).also { it.settle() }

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
        val place = assertIs<ApprovalCheck.Signed>(model.approval()).seq to ChainFault.SIGNATURE
        fun LiveOrders.place() = fault?.let { it.seq to it.code }
        tamper("UPDATE store_event SET signature = x'3006020101020101' WHERE signature IS NOT NULL")
        assertEquals(place, assertIs<ApprovalCheck.NotVerified>(model.approval()).fault.let { it.seq to it.code })
        assertNull(runBlocking { model.cards.make(app, ticket, shapes) })
        model.confirm()
        model.settle()
        assertEquals(R.string.studio_chain_broken to place, model.error to model.place())
        assertEquals(LiveStep.CHECK, model.active!!.step)
        val again = studio()
        again.open(again.orders.single())
        again.settle()
        assertEquals(R.string.studio_chain_broken to place, again.error to again.place())
        assertEquals("The signature on step ${place.first + 1} does not match the record.", again.fault!!.text(app))
        assertNull(again.active)
        again.run { delete(orders.single()) }
        assertNull(again.fault)
    }

    @Test
    fun `an unknown key is reported as one, not as a signature that does not match`() {
        val seq = assertIs<ApprovalCheck.Signed>(approved().approval()).seq
        tamper("DELETE FROM signing_key")
        val again = studio()
        again.open(again.orders.single())
        again.settle()
        assertEquals(seq to ChainFault.KEY_UNKNOWN, again.fault?.let { it.seq to it.code })
        assertEquals("Step ${seq + 1} was signed with a key this phone does not know.", again.fault!!.text(app))
    }

    @Test
    fun `a signature file is never headed verified, and says whose key it is`() {
        val model = approved()
        val file = assertNotNull(model.card().proof).readBytes()
        fun said() = cardResult(app, model.read(file))
        assertEquals(R.string.card_proof_matches to OlcTone.Neutral, said().heading to said().tone)
        assertEquals(app.getString(R.string.card_proof_own_key), said().lines.first())
        tamper("DELETE FROM signing_key")
        assertEquals(R.string.card_proof_matches to OlcTone.Neutral, said().heading to said().tone)
        assertEquals(app.getString(R.string.card_proof_unknown_key), said().lines.first())

        val other = CardReading.Proof(ProofCheck.Invalid(ProofFault.NOT_AN_APPROVAL), ownKey = false)
        val result = cardResult(app, other)
        assertEquals(R.string.card_not_verified to OlcTone.Negative, result.heading to result.tone)
        assertEquals(listOf(app.getString(R.string.card_proof_other_step)), result.lines)
    }

    @Test
    fun `a card is verified until the tailor changes the order or the customer approves again`() {
        val model = approved()
        val id = OrderId(model.active!!.id)
        fun code() = runBlocking {
            openOrderStore(app, { null }, { "" }, keys).use { store ->
                val seq = assertIs<ApprovalCheck.Signed>(store.approval(id)).seq
                store.issueCard(id, seq, "", "#1").code.text
            }
        }
        fun LiveOrders.said(code: String) = cardResult(app, CardReading.Card(runBlocking { cards.card(code) }))
        val first = code()
        assertEquals(R.string.card_verified to OlcTone.Positive, model.said(first).let { it.heading to it.tone })
        model.run { edit() }
        val lapsed = R.string.card_signed_not_standing to OlcTone.Warning
        for (phone in listOf(model, studio())) {
            val said = phone.said(first)
            assertEquals(lapsed, said.heading to said.tone)
            assertTrue(app.getString(R.string.card_replaced) in said.lines)
        }
        model.run { cloth(input.copy(values = emptyMap(), alternate = "")) }.approve()
        assertEquals(lapsed, model.said(first).let { it.heading to it.tone })
        assertEquals(R.string.card_verified, model.said(code()).heading)
    }

    @Test
    fun `a StrongBox key that cannot sign is replaced, and the run log says so`() {
        keys.brokenStrongBox = true
        // The customer's first answer is a no, so the refusal is the step that meets the broken StrongBox.
        val model = studio().run { create("Meena's silk", true) }
            .run { cloth(input.copy(values = emptyMap(), alternate = "")) }
            .run { plan(input) }.run { choose(1) }.run { respond(false) }.run { choose(1) }.run { respond(true) }
        val signed = assertIs<ApprovalCheck.Signed>(model.approval())
        val cause = "StrongBox could not sign: no such device"
        assertEquals(KeyLevel.TRUSTED_ENVIRONMENT to cause, signed.level to signed.fallback)
        val entry = model.keyEntry()
        assertEquals(Triple(signed.kid, signed.level, cause), Triple(entry.keyId, entry.level, entry.cause))
        model.run { confirm() }
        assertEquals(LiveStep.MARK, model.active!!.step)
    }

    @Test
    fun `an unsigned approval is logged with its cause`() {
        keys.available = false
        val entry = approved().keyEntry()
        assertEquals(Triple(null, KeyLevel.NONE, "No keystore"), Triple(entry.keyId, entry.level, entry.cause))
    }

    private fun LiveOrders.keyEntry() = runBlocking {
        val log = openRunLog(app, scope) { error("Unexpected failure: $it") }
        withTimeout(60_000) {
            log.forOrder(OrderId(active!!.id)).first { all -> all.any { it is LogEntry.ApprovalKey } }
        }.filterIsInstance<LogEntry.ApprovalKey>().single()
    }

    @Test
    fun `the notice names what a shared card holds, and earlier orders keep the notice they had`() {
        val old = "It stays on this phone until the shop deletes it."
        val before = runBlocking {
            openOrderStore(app, { null }, { "" }, keys).use { store ->
                val text = BlobSource.InMemory(Bytes(old.toByteArray()))
                store.open(
                    EventDraft(
                        EventType.CONSENT_TICKED, Clock.System.now(), Payload.ConsentTicked(1, "en", 12),
                        mapOf(BlobRole.NOTICE to text),
                    ),
                )
            }
        }
        fun notice(id: OrderId) = runBlocking {
            openOrderStore(app, { null }, { "" }, keys).use { store ->
                val (event, payload) = assertNotNull(store.history(id)).first()
                val file = assertIs<StoredDoc.Present>(store.read(id, event.refs.getValue(BlobRole.NOTICE))).file
                assertIs<Payload.ConsentTicked>(payload).noticeVersion to File(app.filesDir, file.path).readText()
            }
        }
        val settings = app.getSharedPreferences("studio", Context.MODE_PRIVATE)
        val words = mapOf(
            "en" to listOf("shares", "cloth size", "sleeve length"),
            "hi" to listOf("साझा", "माप", "आस्तीन"),
        )
        for ((language, expected) in words) {
            settings.edit().putString("language", language).commit()
            val (version, text) = notice(OrderId(studio().run { create("Blue", true) }.active!!.id))
            assertEquals(2, version)
            for (word in expected) assertTrue(word in text, "$word is missing from: $text")
        }
        assertEquals(1 to old, notice(before))
    }

    @Test
    fun `a damaged or empty file is one the app could not read`() {
        val model = studio()
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 13, 10, 26, 10)
        for (file in listOf(byteArrayOf(), png, "{".toByteArray())) {
            assertEquals(R.string.card_not_verified, cardResult(app, model.read(file)).heading)
            assertEquals(listOf(app.getString(R.string.card_unreadable)), cardResult(app, model.read(file)).lines)
        }
    }

    @Test
    @Config(shadows = [ShadowPdfRenderer::class])
    fun `a PDF with no page, or one that fails to open or draw, is one the app could not read`() {
        val model = studio()
        for (kind in ShadowPdfRenderer.Kind.entries) {
            ShadowPdfRenderer.kind = kind
            assertEquals(CardReading.Unreadable, model.read("%PDF-".toByteArray()), "$kind")
        }
    }

    @Test
    fun `a check that breaks off says nothing about the card`() = runBlocking {
        val cards = studio().cards
        val scratch = File(app.cacheDir, "check.pdf")
        assertEquals(CardReading.Failed, cards.check(scratch) { error("The provider died") })
        assertEquals(CardReading.Unreadable, cards.check(scratch) { null })
        assertEquals(R.string.card_not_verified, cardResult(app, CardReading.Failed).heading)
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
                    val names = listOf("front", "back", "sleeve").map { context.getString(pieceText(it)!!) }
                    val rest = context.getString(R.string.card_cut_before, names.joinToString(", "))
                    val card =
                        SignedCard(facts, receipt.terms(context) + rest, flaw, plan, "CD44-8E66-C457", kid, qr)
                    assertTrue(card.agreed(context).any { it.text == rest })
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
