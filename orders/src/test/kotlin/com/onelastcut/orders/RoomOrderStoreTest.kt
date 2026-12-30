@file:Suppress("DEPRECATION")

package com.onelastcut.orders

import android.database.sqlite.SQLiteDatabase
import com.onelastcut.core.model.Appended
import com.onelastcut.core.model.ApproverMethod
import com.onelastcut.core.model.BlobRole
import com.onelastcut.core.model.BlobSource
import com.onelastcut.core.model.Bytes
import com.onelastcut.core.model.CaptureId
import com.onelastcut.core.model.CaptureMode
import com.onelastcut.core.model.CapturePhase
import com.onelastcut.core.model.ChainFault
import com.onelastcut.core.model.ChainStatus
import com.onelastcut.core.model.ChainWarning
import com.onelastcut.core.model.ClothSizeSource
import com.onelastcut.core.model.CurveMode
import com.onelastcut.core.model.EnteredOptions
import com.onelastcut.core.model.EntryReason
import com.onelastcut.core.model.EventDraft
import com.onelastcut.core.model.EventType
import com.onelastcut.core.model.FileRef
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.KeyId
import com.onelastcut.core.model.KeyLevel
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.OrderState
import com.onelastcut.core.model.Payload
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.RefusalReason
import com.onelastcut.core.model.RemoteChannel
import com.onelastcut.core.model.RepeatKind
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.StatedBasis
import com.onelastcut.core.model.StopReason
import com.onelastcut.core.model.StoredDoc
import com.onelastcut.core.model.SurveyId
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VariantId
import com.onelastcut.core.model.VecUm
import com.onelastcut.core.model.VerdictKind
import java.io.File
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class RoomOrderStoreTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val root get() = temporary.root
    private val dbFile get() = root.resolve("db/orders.db")
    private val filesDir get() = root.resolve("files").apply { mkdirs() }
    private val cacheDir get() = root.resolve("cache").apply { mkdirs() }

    private var keys: ApprovalKeys = NoKeys

    private fun store() = openOrderStore(
        dbFile, filesDir, cacheDir,
        surveyHash = { if (it == survey) surveyHash else null },
        shopName = { SHOP },
        appVersion = 1,
        keys = keys,
    ) { ClockStamp(boot = 7, elapsedMs = 1000, tzMin = 330) }

    private fun <T> withStore(block: suspend (RoomOrderStore) -> T): T = runBlocking { store().use { block(it) } }

    @Test
    fun `every committed step survives close and reopen and resumes at that step`() {
        val id = withStore { it.open(consent) }
        fun Appended.ref(role: String) = refs.getValue(role)
        val steps = listOf<Pair<(List<Appended>) -> EventDraft, ResumeStep>>(
            { _: List<Appended> -> capture } to ResumeStep.CONFIRM_CLOTH,
            { _: List<Appended> -> cloth } to ResumeStep.ENTER_ORDER,
            { _: List<Appended> -> entry } to ResumeStep.COMPUTE_BOARD,
            { a: List<Appended> -> board(a[1].ref(BlobRole.CLOTH)) } to ResumeStep.REVIEW_OPTIONS,
            { _: List<Appended> -> choice } to ResumeStep.SHOW_APPROVAL,
            { a: List<Appended> -> shown(a[4].ref(BlobRole.LAYOUT)) } to ResumeStep.AWAIT_APPROVAL,
            { a: List<Appended> -> approved(a[5], a[4].ref(BlobRole.LAYOUT)) } to ResumeStep.APPROVED,
            { a: List<Appended> -> cut(a[0].ref(RASTER)) } to ResumeStep.CUTTING,
            { _: List<Appended> -> completed } to ResumeStep.CLOSED,
        )
        val done = mutableListOf<Appended>()
        withStore { assertEquals(ResumeStep.CAPTURE_INTAKE, it.resumeStep(id)) }
        steps.forEachIndexed { index, (draft, expected) ->
            val appended = withStore { it.append(id, draft(done)) }.also(done::add)
            withStore { store ->
                assertEquals(expected, store.resumeStep(id), "after step ${index + 1}")
                val summary = store.order(id).first()
                assertEquals(index + 1, summary.headSeq)
                val timeline = store.timeline(id).first()
                assertEquals(appended.event, timeline.last())
                assertEquals(appended.event.eventHash, timeline.last().eventHash)
                assertIs<ChainStatus.Ok>(store.verify(id, deep = true))
            }
        }
        withStore { assertEquals(OrderState.DONE, it.order(id).first().state) }
    }

    @Test
    fun `hashes are SHA-256 of the stored canonical bytes and link each step to the last`(): Unit = withStore { s ->
        val id = s.open(consent)
        val second = s.append(id, capture)
        val (first, again) = s.timeline(id).first()
        assertEquals(Sha256("0".repeat(64)), first.prevHash)
        assertEquals(first.eventHash, second.event.prevHash)
        assertEquals(second.event, again)
        val bytes = EventCodec.encodePayload(s.payload(id, 1))
        assertTrue(Canon.isCanonical(bytes))
        assertEquals(sha256(bytes), again.payloadHash)
        assertEquals(surveyHash, assertIs<Payload.IntakeCaptured>(s.payload(id, 1)).surveyHash)
        assertEquals(ChainStatus.Ok(again.eventHash, 0, emptyList()), s.verify(id, deep = true))
    }

    @Test
    fun `an illegal event is rejected without writing anything`(): Unit = withStore { s ->
        val id = s.open(consent)
        assertFailsWith<IllegalStateException> { s.append(id, consent) }
        assertFailsWith<IllegalStateException> { s.append(id, capture.copy(payload = recheck)) }
        assertFailsWith<IllegalStateException> { s.open(capture) }
        assertFailsWith<IllegalStateException> { s.open(consent.copy(docs = emptyMap())) }
        val unknownRef = capture.copy(payload = (capture.payload as Payload.IntakeCaptured).copy(refs = refs(RASTER)))
        assertFailsWith<IllegalStateException> { s.append(id, unknownRef.copy(docs = docs(STILL))) }
        val unknownSurvey = (capture.payload as Payload.IntakeCaptured).copy(surveyId = SurveyId("other"))
        assertFailsWith<IllegalStateException> { s.append(id, capture.copy(payload = unknownSurvey)) }
        assertEquals(listOf(EventType.CONSENT_TICKED), s.timeline(id).first().map { it.type })
        assertEquals(1, s.orders().first().size)
        val blobs = filesDir.resolve("orders/${id.value}/blobs").list().orEmpty()
        assertEquals(1, blobs.size, "only the notice is stored")
    }

    @Test
    fun `orders are listed until deleted and a number is never reused`(): Unit = withStore { s ->
        val ids = listOf(s.open(consent), s.open(consent))
        s.append(ids[1], capture)
        val states = s.orders().first().map { it.id to it.state }.toSet()
        assertEquals(setOf(ids[0] to OrderState.INTAKE, ids[1] to OrderState.READ), states)
        assertEquals(1, s.order(ids[1]).first().headSeq)
        s.delete(ids[1])
        assertEquals(listOf(ids[0]), s.orders().first().map { it.id })
        val third = s.open(consent)
        assertEquals(3, s.order(third).first().orderNo)
    }

    @Test
    fun `appending a document returns its hash beside the refs already given`(): Unit = withStore { s ->
        val id = s.open(consent)
        val raster = s.append(id, capture).refs.getValue(BlobRole.RASTER)
        val clothHash = s.append(id, cloth).refs.getValue(BlobRole.CLOTH)
        s.append(id, entry)
        val refs = s.append(id, board(clothHash)).refs
        assertEquals(clothHash, refs[BlobRole.CLOTH])
        assertEquals(sha256("pieces".toByteArray()), refs[BlobRole.PIECES])
        val abc = Sha256("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
        assertEquals(abc, sha256("abc".toByteArray()))
        assertNotEquals(raster, refs[BlobRole.BOARD])
        assertTrue(assertIs<Payload.BoardComputed>(s.payload(id, 4)).inputsHash != null)
    }

    @Test
    fun `a label is set and cleared without an event and survives reopening`() {
        val id = withStore { s ->
            s.open(consent).also { s.setLabel(it, "Blue silk") }
        }
        withStore { s ->
            assertEquals("Blue silk", s.order(id).first().label)
            s.setLabel(id, null)
            assertNull(s.order(id).first().label)
            assertEquals(1, s.timeline(id).first().size)
        }
    }

    @Test
    fun `a card changes only when the label does`(): Unit = withStore { s ->
        val (id, walk) = s.openDecided()
        val shown = s.append(id, shown(walk.layout))
        val seq = s.append(id, approved(shown, walk.layout)).event.seq
        s.setLabel(id, "Blue silk")
        val first = s.cardDoc(id, seq)
        assertEquals(first.hash, s.issue(id, seq, "Blue silk"))
        assertEquals(first, s.cardDoc(id, seq))
        s.setLabel(id, "Red silk")
        val second = s.cardDoc(id, seq)
        assertNotEquals(first.hash, second.hash)
        assertEquals(second.hash, s.issue(id, seq, "Red silk"))
        val issued = s.timeline(id).first().mapNotNull { it.refs[BlobRole.CARD] }
        assertEquals(listOf(first.hash, second.hash), issued)
        val text = first.canonical.value.decodeToString()
        assertTrue("\"kind\":\"APPROVAL\"" in text && "\"keyLevel\":\"NONE\"" in text, text)
        assertTrue(Canon.isCanonical(first.canonical.value))
    }

    @Test
    fun `only a proposal, an approval or a refusal has a card`(): Unit = withStore { s ->
        val (id, walk) = s.openDecided()
        for (seq in 0..5) {
            assertFailsWith<IllegalStateException> { s.cardDoc(id, seq) }
            assertFailsWith<IllegalStateException> { s.issue(id, seq) }
        }
        val proposal = s.append(id, shown(walk.layout))
        assertEquals(s.cardDoc(id, proposal.event.seq).hash, s.issue(id, proposal.event.seq))
        val refusal = s.append(id, refused(proposal)).event.seq
        assertEquals(s.cardDoc(id, refusal).hash, s.issue(id, refusal))
    }

    @Test
    fun `a remote approval names the proposal card that was sent`(): Unit = withStore { s ->
        val (id, walk) = s.openDecided()
        val first = s.append(id, shown(walk.layout))
        val refusedCard = s.issue(id, s.append(id, refused(first)).event.seq)
        s.append(id, choice)
        val again = s.append(id, shown(walk.layout))
        val proposal = s.issue(id, again.event.seq)
        assertFailsWith<IllegalStateException> { s.append(id, remote(walk.layout, refusedCard)) }
        val seq = s.append(id, remote(walk.layout, proposal)).event.seq
        assertNotEquals(proposal, s.issue(id, seq))
    }

    @Test
    fun `signed payloads get key level NONE and verify warns they are unsigned`(): Unit = withStore { s ->
        val (id, walk) = s.openDecided()
        val shown = s.append(id, shown(walk.layout))
        assertNull(s.payload(id, shown.event.seq).keyLevel)
        val signed = listOf(
            s.append(id, refused(shown)),
            s.append(id, choice),
            s.append(id, shown(walk.layout)).let { s.append(id, approved(it, walk.layout)) },
            s.append(id, cut(walk.raster)),
            s.append(id, completed),
        ).filter { it.event.type in setOf(EventType.REFUSED, EventType.APPROVED, EventType.ORDER_COMPLETED) }
        for (appended in signed) {
            assertEquals(KeyLevel.NONE, s.payload(id, appended.event.seq).keyLevel, "${appended.event.type}")
            assertNull(appended.event.signature)
        }
        val (other, _) = s.openDecided()
        val stop = Payload.OrderStopped(StopReason.ABANDONED, null, null)
        val stopped = s.append(other, EventDraft(EventType.ORDER_STOPPED, t, stop)).event.seq
        assertEquals(KeyLevel.NONE, s.payload(other, stopped).keyLevel)
        val status = assertIs<ChainStatus.Ok>(s.verify(id))
        assertEquals(listOf(ChainWarning.UNSIGNED_APPROVAL), status.warnings)
        assertEquals(0, status.signed)
    }

    private suspend fun RoomOrderStore.approve(): Pair<OrderId, Appended> {
        val (id, walk) = openDecided()
        return id to append(id, approved(append(id, shown(walk.layout)), walk.layout))
    }

    private fun <T> column(sql: String, read: (android.database.Cursor) -> T): List<T> =
        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery(sql, null).use { rows -> buildList { while (rows.moveToNext()) add(read(rows)) } }
        }

    @Test
    fun `the signed bytes of the worked example do not change`() {
        val body = EventBody(
            1, ClockStamp(57, 412345678, 330), KeyId("f910152c80be10ee"),
            OrderId("5f3c2a9e-8b1d-4c7a-9e02-6d41b7a0c3f8"),
            Sha256("b8090064711c1653bfa8bfe165bd7cbf34eff589696ab55f3468330e3cb0b655"),
            Sha256("1c5ffdb8c322386db78069364a5c533d50bdaa610a09d50a897ebfb74b52cc64"), 11, 1797502530000,
            EventType.APPROVED,
        )
        val bytes = EventCodec.encodeBody(body)
        assertEquals("cd448e66c4570a4d06cd362c87bbdde32340287e8648cf5179c7aee0b2ed5e4d", sha256(bytes).hex)
        assertEquals("CD44-8E66-C457", shortCode(sha256(bytes)))
        val keys = SoftwareKeys()
        val key = assertIs<KeyCreation.Created>(keys.create(1, null))
        val signature = assertIs<Signing.Signed>(keys.sign(key.alias, bytes)).der
        assertTrue(signatureMatches(key.spki, bytes, signature))
        assertFalse(signatureMatches(key.spki, bytes + 0, signature))
        assertFalse(signatureMatches(key.spki, bytes, signature.dropLast(1).toByteArray()))
        assertFalse(signatureMatches("no key".toByteArray(), bytes, signature))
    }

    @Test
    fun `an approval is signed over the bytes that name its order, layout and chain head`() {
        keys = SoftwareKeys()
        val (id, approval) = withStore { it.approve() }
        withStore { s ->
            val check = assertIs<ApprovalCheck.Signed>(s.approval(id))
            assertEquals(approval.event.seq to approval.event.eventHash, check.seq to check.eventHash)
            assertEquals(KeyLevel.TRUSTED_ENVIRONMENT, s.payload(id, check.seq).keyLevel)
            val status = assertIs<ChainStatus.Ok>(s.verify(id, deep = true))
            assertEquals(1 to emptyList(), status.signed to status.warnings)
            assertNull(s.signingFault)
        }
        val body = column("SELECT body FROM store_event WHERE signature IS NOT NULL") { it.getBlob(0).decodeToString() }
        val bound = listOf(id.value, approval.event.payloadHash.hex, approval.event.prevHash.hex, "\"kid\":")
        for (part in bound) assertTrue(part in body.single(), part)
        // The key's record keeps why it is not in StrongBox.
        val row = column("SELECT fallback, securityLevel FROM signing_key") { it.getString(0) to it.getString(1) }
        assertEquals(listOf<Pair<String?, String>>("StrongBox unavailable" to "TRUSTED_ENVIRONMENT"), row)
    }

    @Test
    fun `an approval with no key is recorded as unsigned and is not one to mark from`() {
        val (id, approval) = withStore { s ->
            assertEquals(ApprovalCheck.None, s.approval(s.openDecided().first))
            s.approve().also { assertEquals("No keystore", s.signingFault) }
        }
        keys = SoftwareKeys()
        withStore { s ->
            assertEquals(ApprovalCheck.Unsigned(approval.event.seq), s.approval(id))
            assertNull(s.proof(id, approval.event.seq))
            assertIs<ApprovalCheck.Signed>(s.approval(s.approve().first))
        }
    }

    @Test
    fun `a software key signs and is warned about`() {
        keys = SoftwareKeys(KeyLevel.SOFTWARE)
        withStore { s ->
            val id = s.approve().first
            assertEquals(KeyLevel.SOFTWARE, assertIs<ApprovalCheck.Signed>(s.approval(id)).level)
            assertEquals(listOf(ChainWarning.SOFTWARE_KEY), assertIs<ChainStatus.Ok>(s.verify(id)).warnings)
        }
    }

    @Test
    fun `a missing, invalidated or swapped key is replaced and earlier approvals still verify`() {
        val phone = SoftwareKeys()
        keys = phone
        val losses = listOf<() -> Unit>(
            { phone.pairs.remove("key.1") },
            { phone.refuse = { alias -> Signing.KeyInvalidated.takeIf { alias == "key.2" } } },
            { phone.pairs["key.3"] = phone.pairs.getValue("key.2") },
        )
        withStore { s ->
            val first = s.approve().first
            val ids = losses.map { lose ->
                lose()
                s.approve().first
            }
            val kids = (listOf(first) + ids).map { assertIs<ApprovalCheck.Signed>(s.approval(it)).kid }
            assertEquals(4, kids.toSet().size)
        }
        val retired = column("SELECT retiredBecause FROM signing_key ORDER BY alias") { it.getString(0) }
        assertEquals(listOf("KeyMissing", "KeyInvalidated", "KeyInvalidated", null), retired)
    }

    @Test
    fun `a keystore that fails to sign leaves the approval unsigned and keeps the key`() {
        val phone = SoftwareKeys()
        keys = phone
        withStore { s ->
            s.approve()
            phone.refuse = { Signing.Failed("busy") }
            assertIs<ApprovalCheck.Unsigned>(s.approval(s.approve().first))
            assertTrue("busy" in assertNotNull(s.signingFault))
            phone.refuse = { null }
            assertIs<ApprovalCheck.Signed>(s.approval(s.approve().first))
            assertNull(s.signingFault)
        }
        assertEquals(1, column("SELECT kid FROM signing_key") { it.getString(0) }.size)
    }

    @Test
    fun `a StrongBox key that cannot sign is replaced once by an ordinary one`() {
        val phone = SoftwareKeys(KeyLevel.STRONGBOX, fallback = null)
        phone.refuse = { alias -> Signing.Failed("no such device").takeIf { alias == "key.1" } }
        keys = phone
        withStore { s ->
            val signed = assertIs<ApprovalCheck.Signed>(s.approval(s.approve().first))
            assertEquals(KeyLevel.TRUSTED_ENVIRONMENT, signed.level)
            assertEquals("StrongBox could not sign: no such device", signed.fallback)
            assertEquals(SigningKey(signed.kid, signed.level, signed.fallback), s.signingKey())
            assertNull(s.signingFault)
            // The ordinary key goes missing: StrongBox is not tried again.
            phone.pairs.remove("key.2")
            val next = assertIs<ApprovalCheck.Signed>(s.approval(s.approve().first))
            assertEquals(KeyLevel.TRUSTED_ENVIRONMENT to signed.fallback, next.level to next.fallback)
        }
    }

    @Test
    fun `an approval is unsigned only after the ordinary key fails as well`() {
        val phone = SoftwareKeys(KeyLevel.STRONGBOX, fallback = null)
        phone.refuse = { Signing.Failed("dead") }
        keys = phone
        withStore { s ->
            repeat(2) { assertIs<ApprovalCheck.Unsigned>(s.approval(s.approve().first)) }
            assertTrue("dead" in assertNotNull(s.signingFault))
        }
        assertEquals(setOf("key.1", "key.2"), phone.pairs.keys)
    }

    /** Edits a step and every hash after it, as someone with the database but not the key would. */
    private fun rewrite(id: OrderId, seq: Int, from: String, to: String) {
        val rows = column("SELECT body, payload FROM store_event WHERE orderId = '${id.value}' ORDER BY seq") {
            it.getBlob(0) to it.getBlob(1)
        }
        var prev = Sha256("0".repeat(64))
        for ((i, row) in rows.withIndex()) {
            val payload = if (i == seq) row.second.decodeToString().replace(from, to).toByteArray() else row.second
            if (i == seq) assertFalse(payload.contentEquals(row.second), "nothing to change at $seq")
            val body = assertNotNull(EventCodec.decodeBody(row.first)).copy(payloadHash = sha256(payload), prev = prev)
            val bytes = EventCodec.encodeBody(body)
            prev = sha256(bytes)
            tamper(
                "UPDATE store_event SET body = CAST('${bytes.decodeToString()}' AS BLOB), eventHash = '${prev.hex}', " +
                    "payload = CAST('${payload.decodeToString()}' AS BLOB) WHERE orderId = '${id.value}' AND seq = $i",
            )
        }
        tamper("UPDATE store_order SET headHash = '${prev.hex}' WHERE orderId = '${id.value}'")
    }

    private fun assertNotVerified(id: OrderId, seq: Int, code: ChainFault) = withStore { s ->
        val fault = assertIs<ApprovalCheck.NotVerified>(s.approval(id)).fault
        assertEquals(seq to code, fault.seq to fault.code, fault.message)
    }

    @Test
    fun `rebuilding every hash around a changed option or layout still fails the signature`() {
        keys = SoftwareKeys()
        val (first, approval) = withStore { it.approve() }
        val second = withStore { it.approve().first }
        val seq = approval.event.seq
        rewrite(first, seq - 2, "as_ordered", "other")
        assertNotVerified(first, seq, ChainFault.SIGNATURE)
        rewrite(second, seq, "\"joinAcknowledged\":false", "\"joinAcknowledged\":true")
        assertNotVerified(second, seq, ChainFault.SIGNATURE)
    }

    @Test
    fun `a signature from another order, a stripped one and an unknown key are named`() {
        keys = SoftwareKeys()
        val (ids, seq) = withStore { s ->
            val (_, approval) = s.approve()
            List(4) { s.approve().first } to approval.event.seq
        }
        fun where(id: OrderId) = "WHERE orderId = '${id.value}' AND seq = $seq"
        tamper(
            "UPDATE store_event SET signature = (SELECT signature FROM store_event ${where(ids[1])}) ${where(ids[0])}",
        )
        assertNotVerified(ids[0], seq, ChainFault.SIGNATURE)
        tamper("UPDATE store_event SET signature = NULL ${where(ids[1])}")
        assertNotVerified(ids[1], seq, ChainFault.SIGNATURE)
        tamper("UPDATE store_event SET eventHash = '${"0".repeat(64)}' WHERE orderId = '${ids[2].value}' AND seq = 2")
        assertNotVerified(ids[2], 2, ChainFault.EVENT_HASH)
        tamper("DELETE FROM signing_key")
        assertNotVerified(ids[3], seq, ChainFault.KEY_UNKNOWN)
    }

    @Test
    fun `a card is found again by its code and says what it stands for`() {
        keys = SoftwareKeys()
        val (id, approval) = withStore { it.approve() }
        val code = withStore { s ->
            s.issueCard(id, approval.event.seq, SHOP, "Order 1").code.also {
                assertEquals(it, s.issueCard(id, approval.event.seq, SHOP, "Order 1").code)
                assertEquals(1, s.timeline(id).first().count { step -> step.type == EventType.CARD_ISSUED })
            }
        }
        assertEquals(134, code.text.length)
        assertEquals(code, CardCode.parse(code.text))
        withStore { s ->
            val card = assertIs<CardCheck.Matches>(s.checkCard(code.text))
            assertEquals(id to 1, card.orderId to card.orderNo)
            assertEquals(EventType.APPROVED to t, card.type to card.time)
            assertTrue(card.stands)
            assertEquals(KeyLevel.TRUSTED_ENVIRONMENT, card.level)
            assertEquals(CardCheck.NotACard, s.checkCard("https://example.com"))
            assertEquals(CardCheck.NotFound, s.checkCard(code.copy(eventHash = Sha256("a".repeat(64))).text))
            assertEquals(CardCheck.DetailsDiffer(1), s.checkCard(code.copy(cardHash = Sha256("a".repeat(64))).text))
            s.append(id, manual)
            assertFalse(assertIs<CardCheck.Matches>(s.checkCard(code.text)).stands)
        }
        tamper(replace("payload", 1, "\"partial\":false", "\"partial\":true"))
        withStore { s ->
            val broken = assertIs<CardCheck.NotVerified>(s.checkCard(code.text))
            assertEquals(1 to ChainFault.PAYLOAD_HASH, broken.fault.seq to broken.fault.code)
        }
    }

    @Test
    fun `a proof file shows another phone who signed, and any change to it shows`() {
        keys = SoftwareKeys()
        val file = withStore { s ->
            val (id, approval) = s.approve()
            val file = assertNotNull(s.proof(id, approval.event.seq)).value
            val valid = assertIs<ProofCheck.Valid>(checkProof(file))
            assertEquals(approval.event.eventHash to approval.event.kid, valid.eventHash to valid.kid)
            val approved = assertIs<Payload.Approved>(s.payload(id, approval.event.seq))
            assertEquals(approved.chosenLayoutHash, valid.layoutHash)
            assertTrue(s.isOwnKey(valid))
            file.decodeToString()
        }
        fun fault(from: String, to: String): ProofFault {
            assertTrue(from in file, from)
            return assertIs<ProofCheck.Invalid>(checkProof(file.replace(from, to).toByteArray())).fault
        }
        assertEquals(ProofFault.PAYLOAD, fault("joinAcknowledged\\\":false", "joinAcknowledged\\\":true"))
        assertEquals(ProofFault.SIGNATURE, fault("\\\"seq\\\":7", "\\\"seq\\\":8"))
        val other = assertIs<KeyCreation.Created>(SoftwareKeys().create(1, null)).spki
        val spki = file.substringAfter("\"spki\":\"").substringBefore('"')
        assertEquals(ProofFault.KEY_ID, fault(spki, java.util.Base64.getEncoder().encodeToString(other)))
        val short = file.replace(Regex("""\\"ph\\":\\"[0-9a-f]+"""), """\\\\"ph\\\\":\\\\"00""")
        assertTrue(short != file)
        for (text in listOf("", "{}", "[1]", "photo", short)) {
            assertEquals(ProofCheck.NotAProof, checkProof(text.toByteArray()))
        }
    }

    /** What anyone with a key of their own can write. */
    private fun forged(body: ByteArray, payload: ByteArray): ByteArray {
        val phone = SoftwareKeys()
        val key = assertIs<KeyCreation.Created>(phone.create(1, null))
        val named = EventCodec.encodeBody(
            assertNotNull(EventCodec.decodeBody(body)).copy(kid = keyId(key.spki), payloadHash = sha256(payload)),
        )
        val signature = assertIs<Signing.Signed>(phone.sign(key.alias, named)).der
        return writeProof(keyId(key.spki), key.spki, named, payload, signature)
    }

    @Test
    fun `a file signed by another key is not this phone's, and a signed step that is no approval is refused`() {
        keys = SoftwareKeys()
        val (id, approval) = withStore { it.approve() }
        val rows = column("SELECT body, payload FROM store_event WHERE orderId = '${id.value}' ORDER BY seq") {
            it.getBlob(0) to it.getBlob(1)
        }
        withStore { s ->
            val (body, payload) = rows[approval.event.seq]
            assertFalse(s.isOwnKey(assertIs<ProofCheck.Valid>(checkProof(forged(body, payload)))))
        }
        for ((body, payload) in rows.dropLast(1)) {
            val fault = assertIs<ProofCheck.Invalid>(checkProof(forged(body, payload))).fault
            assertEquals(ProofFault.NOT_AN_APPROVAL, fault)
        }
    }

    @Test
    fun `an order written by database version 2 opens unsigned and takes a signed approval`() {
        val (id, approval) = withStore { it.approve() }
        val schema = File("schemas/com.onelastcut.orders.OrderStoreDatabase/2.json").readText()
        val old = Json.parseToJsonElement(schema).jsonObject.getValue("database").jsonObject
        tamper("DROP TABLE signing_key")
        for (query in old.getValue("setupQueries").jsonArray) tamper(query.jsonPrimitive.content)
        tamper("PRAGMA user_version = 2")
        keys = SoftwareKeys()
        withStore { s ->
            assertEquals(ApprovalCheck.Unsigned(approval.event.seq), s.approval(id))
            assertIs<ApprovalCheck.Signed>(s.approval(s.approve().first))
        }
    }

    @Test
    fun `a resumed order reads back its hashes, payloads and documents`() {
        val source = filesDir.resolve("still.jpg").apply { writeText("still") }
        val (id, appended) = withStore { s ->
            val id = s.open(consent)
            val photo = capture.copy(docs = docs(RASTER) + (STILL to BlobSource.OnDisk(FileRef(source.name))))
            id to s.append(id, photo)
        }
        source.delete()
        withStore { s ->
            val (opened, captured) = s.timeline(id).first()
            assertEquals(appended.refs, captured.refs)
            val payload = assertIs<Payload.IntakeCaptured>(s.payload(id, captured.seq))
            assertEquals(captured.refs, payload.refs)
            suspend fun text(hash: Sha256) =
                filesDir.resolve(assertIs<StoredDoc.Present>(s.read(id, hash)).file.path).readText()
            assertEquals("notice", text(opened.refs.getValue(NOTICE)))
            assertEquals("still", text(captured.refs.getValue(STILL)))
            assertFailsWith<IllegalStateException> { s.read(id, Sha256("00")) }
        }
    }

    @Test
    fun `a pruned document keeps its hash, loses its file and is reported as pruned`(): Unit = withStore { s ->
        val id = s.open(consent)
        val hash = s.timeline(id).first().single().refs.getValue(NOTICE)
        val file = filesDir.resolve(assertIs<StoredDoc.Present>(s.read(id, hash)).file.path)
        val at = Instant.fromEpochMilliseconds(5)
        s.prune(id, hash, at)
        assertEquals(StoredDoc.Pruned(at), s.read(id, hash))
        assertFalse(file.exists())
        assertEquals(listOf(ChainWarning.PRUNED), assertIs<ChainStatus.Ok>(s.verify(id, deep = true)).warnings)
    }

    @Test
    fun `editing any stored payload is detected at that step`() {
        val id = seeded()
        tamper(replace("payload", 0, "\"en\"", "\"hi\""))
        assertBroken(id, 0, ChainFault.PAYLOAD_HASH)
    }

    @Test
    fun `editing a payload byte in the middle of the chain names that step`() {
        val id = seeded()
        tamper(replace("payload", 2, "\"corrections\":0", "\"corrections\":1"))
        assertBroken(id, 2, ChainFault.PAYLOAD_HASH)
    }

    @Test
    fun `editing an event body is detected`() {
        val id = seeded()
        tamper(replace("body", 1, "\"tzMin\":330", "\"tzMin\":0"))
        assertBroken(id, 1, ChainFault.EVENT_HASH)
    }

    @Test
    fun `editing a stored event hash is detected`() {
        val id = seeded()
        tamper("UPDATE store_event SET eventHash = '${"0".repeat(64)}' WHERE seq = 2")
        assertBroken(id, 2, ChainFault.EVENT_HASH)
    }

    @Test
    fun `a forged step with a recomputed hash no longer links to the next one`() {
        val id = seeded()
        val forged = SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT body FROM store_event WHERE seq = 1", null).use {
                it.moveToFirst()
                it.getBlob(0).decodeToString().replace("\"tzMin\":330", "\"tzMin\":0")
            }
        }
        val hash = sha256(forged.toByteArray()).hex
        tamper("UPDATE store_event SET body = CAST('$forged' AS BLOB), eventHash = '$hash' WHERE seq = 1")
        assertBroken(id, 2, ChainFault.CHAIN_LINK)
    }

    @Test
    fun `a removed middle step or a removed last step is detected`() {
        val id = seeded()
        tamper("DELETE FROM store_event WHERE seq = 3")
        assertBroken(id, 3, ChainFault.HEAD_MISMATCH)
        tamper("DELETE FROM store_event WHERE seq = 1")
        assertBroken(id, 1, ChainFault.SEQ_GAP)
    }

    @Test
    fun `a changed or missing document fails deep verification only`() {
        val id = seeded()
        val path = withStore { s ->
            val still = s.timeline(id).first()[1].refs.getValue(STILL)
            filesDir.resolve(assertIs<StoredDoc.Present>(s.read(id, still)).file.path)
        }
        path.writeText("edited")
        withStore { s ->
            assertIs<ChainStatus.Ok>(s.verify(id))
            assertEquals(ChainFault.BLOB_HASH, assertIs<ChainStatus.Broken>(s.verify(id, deep = true)).code)
        }
        path.delete()
        withStore { s -> assertEquals(ChainFault.BLOB_MISSING, assertIs<ChainStatus.Broken>(s.verify(id, true)).code) }
    }

    @Test
    fun `a damaged order takes no more events`() {
        val id = seeded()
        tamper("DELETE FROM store_event WHERE seq = 3")
        withStore { s -> assertFailsWith<IllegalStateException> { s.append(id, entry) } }
    }

    @Test
    fun `deleting an order leaves no row, file or trace of its id`() {
        val (gone, kept) = withStore { s ->
            val gone = s.open(consent)
            s.append(gone, capture)
            s.setLabel(gone, "Customer label")
            val kept = s.open(consent)
            gone to kept
        }
        val previews = cacheDir.resolve("previews/${gone.value}/p.jpg").also { it.parentFile?.mkdirs() }
        previews.writeText("p")
        val export = cacheDir.resolve("exports/1").apply { mkdirs() }.resolve("card.png").apply { writeText("c") }
        withStore { s -> s.delete(gone) }
        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            for (table in listOf("store_order", "store_event", "store_blob")) {
                db.rawQuery("SELECT COUNT(*) FROM $table WHERE orderId = ?", arrayOf(gone.value)).use {
                    it.moveToFirst()
                    assertEquals(0, it.getInt(0), table)
                }
            }
        }
        assertFalse(filesDir.resolve("orders/${gone.value}").exists())
        assertFalse(previews.exists())
        assertFalse(export.exists())
        for (file in dbFile.parentFile!!.listFiles().orEmpty()) {
            val bytes = file.readBytes().decodeToString()
            assertFalse(gone.value in bytes, "${file.name} still holds the order id")
            assertFalse("Customer label" in bytes, "${file.name} still holds the label")
        }
        withStore { s ->
            assertEquals(listOf(kept), s.orders().first().map { it.id })
            assertIs<ChainStatus.Ok>(s.verify(kept, deep = true))
        }
    }

    @Test
    fun `a taped order runs to marking, and a new cloth size needs a new approval`(): Unit = withStore { s ->
        val id = s.open(consent)
        suspend fun approve() {
            val clothHash = s.append(id, manual).refs.getValue(BlobRole.CLOTH)
            s.append(id, entry)
            s.append(id, board(clothHash))
            val layout = s.append(id, choice).refs.getValue(BlobRole.LAYOUT)
            s.append(id, approved(s.append(id, shown(layout)), layout))
        }
        approve()
        s.append(id, marking)
        assertEquals(OrderState.CUTTING, s.order(id).first().state)
        s.append(id, manual)
        assertEquals(ResumeStep.ENTER_ORDER, s.resumeStep(id))
        assertFailsWith<IllegalStateException> { s.append(id, marking) }
        val changed = (entry.payload as Payload.OrderEntered).copy(revision = 2, reason = EntryReason.CHANGED)
        s.append(id, entry.copy(payload = changed))
        assertFailsWith<IllegalStateException> { s.append(id, marking) }
        assertIs<ChainStatus.Ok>(s.verify(id, deep = true))
        val history = s.history(id)!!
        assertEquals(s.timeline(id).first(), history.map { it.event })
        assertEquals(s.payload(id, 1), history[1].payload)
    }

    @Test
    fun `a card for a taped order states the size and where it came from`(): Unit = withStore { s ->
        val id = s.open(consent)
        val clothHash = s.append(id, manual).refs.getValue(BlobRole.CLOTH)
        s.append(id, entry)
        s.append(id, board(clothHash))
        val layout = s.append(id, choice).refs.getValue(BlobRole.LAYOUT)
        val seq = s.append(id, shown(layout)).event.seq
        val text = s.cardDoc(id, seq).canonical.value.decodeToString()
        assertTrue("\"clothSizeSource\":\"TAPE\"" in text && "\"clothLengthUm\":1800000" in text, text)
        val (photographed, walk) = s.openDecided()
        val other = s.cardDoc(photographed, s.append(photographed, shown(walk.layout)).event.seq)
        assertFalse("clothSizeSource" in other.canonical.value.decodeToString())
    }

    @Test
    fun `an import keeps its id, opens once and records what the old file claimed`(): Unit = withStore { s ->
        val id = OrderId("0b8f7a52-6a53-4c53-9d0e-0d8f5a1b2c3d")
        s.openImported(id, imported)
        assertFailsWith<IllegalStateException> { s.openImported(id, imported) }
        assertFailsWith<IllegalStateException> { s.openImported(OrderId(UUID.randomUUID().toString()), consent) }
        assertFailsWith<IllegalArgumentException> { s.openImported(OrderId("../x"), imported) }
        assertFailsWith<IllegalStateException> { s.append(s.open(consent), imported) }
        s.append(id, manual)
        val opened = assertIs<Payload.OrderImported>(s.payload(id, 0))
        assertEquals(listOf(1L, null, 3L), listOf(opened.createdMs, opened.consentMs, opened.approvedMs))
        assertNull(s.history(id)!!.map { it.payload }.filterIsInstance<Payload.Approved>().firstOrNull())
        assertIs<ChainStatus.Ok>(s.verify(id, deep = true))
    }

    @Test
    fun `a draft survives reopening, is not an event and goes with its order`() {
        val id = withStore { s -> s.open(consent).also { s.setDraft(it, "typed", t) } }
        withStore { s ->
            assertEquals("typed", s.draft(id))
            assertEquals(1, s.timeline(id).first().size)
            s.setDraft(id, "typed again", t)
            assertEquals("typed again", s.draft(id))
            s.delete(id)
            assertNull(s.draft(id))
            assertFailsWith<IllegalStateException> { s.setDraft(id, "late", t) }
        }
    }

    @Test
    fun `deleting every order leaves receipts that name no order or customer`() {
        val ids = withStore { s ->
            val ids = listOf(s.open(consent), s.open(consent))
            s.append(ids[1], capture)
            s.setLabel(ids[0], "Customer label")
            s.deleteAll()
            assertEquals(emptyList(), s.orders().first())
            ids
        }
        assertFalse(filesDir.resolve("orders").exists())
        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT scope, orderNo, eventCount FROM store_deletion ORDER BY orderNo", null).use {
                val rows = buildList {
                    while (it.moveToNext()) add(Triple(it.getString(0), it.getInt(1), it.getInt(2)))
                }
                assertEquals(listOf(Triple("ALL", 1, 1), Triple("ALL", 2, 2)), rows)
            }
        }
        for (file in dbFile.parentFile!!.listFiles().orEmpty()) {
            val bytes = file.readBytes().decodeToString()
            for (id in ids) assertFalse(id.value in bytes, file.name)
            assertFalse("Customer label" in bytes, file.name)
        }
        withStore { s -> assertEquals(3, s.order(s.open(consent)).first().orderNo) }
    }

    @Test
    fun `an order written by database version 1 opens, verifies and takes new events`() {
        val id = seeded()
        val schema = File("schemas/com.onelastcut.orders.OrderStoreDatabase/1.json").readText()
        val old = Json.parseToJsonElement(schema).jsonObject.getValue("database").jsonObject
        // Rebuild the file as version 1 left it: no table or identity that a later version added.
        tamper("DROP TABLE store_draft")
        tamper("DROP TABLE store_deletion")
        tamper("DROP TABLE signing_key")
        for (query in old.getValue("setupQueries").jsonArray) tamper(query.jsonPrimitive.content)
        tamper("PRAGMA user_version = 1")
        withStore { s ->
            assertIs<ChainStatus.Ok>(s.verify(id, deep = true))
            s.setDraft(id, "typed", t)
            s.append(id, manual)
            assertEquals("typed", s.draft(id))
            assertIs<ChainStatus.Ok>(s.verify(id, deep = true))
        }
        tamper(replace("payload", 2, "\"corrections\":0", "\"corrections\":1"))
        assertBroken(id, 2, ChainFault.PAYLOAD_HASH)
    }

    @Test
    fun `recovery removes only what no committed step owns`() {
        val id = withStore { it.open(consent) }
        val orphanOrder = filesDir.resolve("orders/orphan").apply { mkdirs() }.resolve("x").apply { writeText("x") }
        val part = filesDir.resolve("orders/${id.value}/tmp/a.part").also { it.parentFile?.mkdirs() }
        part.writeText("a")
        val stray = filesDir.resolve("orders/${id.value}/blobs/${"f".repeat(64)}").apply { writeText("s") }
        val export = cacheDir.resolve("exports/1").apply { mkdirs() }.resolve("card.pdf").apply { writeText("c") }
        withStore { s ->
            s.recover()
            assertFalse(orphanOrder.parentFile!!.exists())
            assertFalse(part.exists())
            assertFalse(stray.exists())
            assertFalse(export.exists())
            assertIs<ChainStatus.Ok>(s.verify(id, deep = true))
        }
    }

    private fun seeded(): OrderId = withStore { s ->
        val id = s.open(consent)
        s.append(id, capture)
        s.append(id, cloth)
        s.append(id, entry)
        assertIs<ChainStatus.Ok>(s.verify(id, deep = true))
        id
    }

    // The guards forbid edits; dropping and restoring them stands in for someone editing the file directly.
    private fun tamper(sql: String) {
        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            OrderStoreSchema.guards.keys.forEach { db.execSQL("DROP TRIGGER $it") }
            db.execSQL(sql)
            OrderStoreSchema.guards.values.forEach(db::execSQL)
        }
    }

    private fun replace(column: String, seq: Int, from: String, to: String) =
        "UPDATE store_event SET $column = CAST(REPLACE(CAST($column AS TEXT), '$from', '$to') AS BLOB) WHERE seq = $seq"

    private fun assertBroken(id: OrderId, seq: Int, code: ChainFault) = withStore { s ->
        val broken = assertIs<ChainStatus.Broken>(s.verify(id))
        assertEquals(seq to code, broken.seq to broken.code, broken.message)
    }

    private class Walk(val raster: Sha256, val layout: Sha256)

    private suspend fun RoomOrderStore.openDecided(): Pair<OrderId, Walk> {
        val id = open(consent)
        val raster = append(id, capture).refs.getValue(RASTER)
        val clothHash = append(id, cloth).refs.getValue(BlobRole.CLOTH)
        append(id, entry)
        append(id, board(clothHash))
        return id to Walk(raster, append(id, choice).refs.getValue(BlobRole.LAYOUT))
    }

    private suspend fun RoomOrderStore.issue(id: OrderId, forSeq: Int, label: String = "Order 1") =
        append(id, EventDraft(EventType.CARD_ISSUED, t, Payload.CardIssued(forSeq, SHOP, label)))
            .refs.getValue(BlobRole.CARD)

    private val t = Instant.fromEpochMilliseconds(1_797_502_530_000)
    private val survey = SurveyId("survey")
    private val surveyHash = Sha256("5".repeat(64))
    private val front = PieceId("front")

    private fun docs(vararg roles: String) = roles.associateWith { BlobSource.InMemory(Bytes(it.toByteArray())) }
    private fun refs(vararg roles: String) = roles.associateWith { Sha256("e".repeat(64)) }

    private val consent = EventDraft(EventType.CONSENT_TICKED, t, Payload.ConsentTicked(1, "en", 12), docs(NOTICE))
    private val intake = Payload.IntakeCaptured(
        CapturePhase.INTAKE, CaptureId("capture"), CaptureMode.MANUAL, survey, Um(500), Um(6000), true, false, 500,
        emptyList(), emptyList(),
    )
    private val recheck = intake.copy(phase = CapturePhase.RECHECK)
    private val capture = EventDraft(EventType.INTAKE_CAPTURED, t, intake, docs(STILL, RASTER))
    private val cloth = EventDraft(
        EventType.CLOTH_CONFIRMED, t, Payload.ClothConfirmed(CaptureMode.MANUAL, 0, false, RepeatKind.NONE),
        docs(BlobRole.CLOTH),
    )
    private val entry = EventDraft(
        EventType.ORDER_ENTERED, t,
        Payload.OrderEntered(
            1, EntryReason.INITIAL, "blouse", mapOf("B" to Um(920000)),
            EnteredOptions(
                Um(100000), emptyList(), emptySet(), emptySet(), setOf(FoldScheme.FLAT), false, CurveMode.ENVELOPE,
                emptySet(), emptyList(),
            ),
            emptyMap(), emptySet(),
        ),
    )

    private fun board(clothHash: Sha256) = EventDraft(
        EventType.BOARD_COMPUTED, t,
        Payload.BoardComputed(VerdictKind.FITS, Proof.SAFE_LAYOUT, 1, "1", refs = mapOf(BlobRole.CLOTH to clothHash)),
        docs(BlobRole.PIECES, BlobRole.BOARD),
    )

    private val basis = StatedBasis(
        Um(5000), setOf(Turn.DEG_0), Um(6000), Um(3000), Proof.SAFE_LAYOUT, 0, FoldScheme.FLAT, Um(800),
        CaptureMode.MANUAL, false, true,
    )
    private val choice = EventDraft(
        EventType.OPTION_CHOSEN, t,
        Payload.OptionChosen(VariantId("as_ordered"), VerdictKind.FITS, null, Um(900), basis, null),
        docs(BlobRole.LAYOUT),
    )

    private fun shown(layout: Sha256) =
        EventDraft(EventType.APPROVAL_SHOWN, t, Payload.ApprovalShown(layout, "en"), docs(BlobRole.IMAGE))

    private fun approved(shown: Appended, layout: Sha256) = EventDraft(
        EventType.APPROVED, t,
        Payload.Approved(
            shown.event.seq, shown.refs.getValue(BlobRole.IMAGE), layout, ApproverMethod.TAP, false, null,
        ),
    )

    private fun refused(shown: Appended) = EventDraft(
        EventType.REFUSED, t, Payload.RefusedByCustomer(shown.event.seq, RefusalReason.OTHER, null),
    )

    private fun remote(layout: Sha256, card: Sha256) = EventDraft(
        EventType.APPROVED_REMOTELY, t, Payload.ApprovedRemotely("said yes", RemoteChannel.CALL, layout, card),
    )

    private fun cut(raster: Sha256) = EventDraft(
        EventType.CUT_RECORDED, t,
        Payload.CutRecorded(
            setOf(front), false, VecUm(Um(0), Um(0)), 0, mapOf(front to Um(0)), mapOf(RASTER to raster),
        ),
        mapOf(
            BlobRole.CLOTH to BlobSource.InMemory(Bytes("cloth after".toByteArray())),
            BlobRole.LAYOUT to BlobSource.InMemory(Bytes("remainder".toByteArray())),
        ),
    )

    private val manual = EventDraft(
        EventType.MANUAL_INTAKE, t,
        Payload.ManualIntake(ClothSizeSource.TAPE, Um(1_800_000), Um(1_300_000)), docs(BlobRole.CLOTH),
    )
    private val marking = EventDraft(EventType.MARKING_PROGRESSED, t, Payload.MarkingProgressed(0, false))
    private val imported = EventDraft(
        EventType.ORDER_IMPORTED, t, Payload.OrderImported(1, null, 3, false), docs(BlobRole.IMPORTED),
    )

    private val completed =
        EventDraft(EventType.ORDER_COMPLETED, t, Payload.OrderCompleted(setOf(front), null))

    private companion object {
        const val SHOP = "Shop"
        const val NOTICE = BlobRole.NOTICE
        const val STILL = BlobRole.STILL
        const val RASTER = BlobRole.RASTER
    }
}
