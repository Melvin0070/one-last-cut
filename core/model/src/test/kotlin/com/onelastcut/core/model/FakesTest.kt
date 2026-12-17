package com.onelastcut.core.model

import com.onelastcut.core.model.EventType.APPROVAL_SHOWN
import com.onelastcut.core.model.EventType.APPROVED
import com.onelastcut.core.model.EventType.APPROVED_REMOTELY
import com.onelastcut.core.model.EventType.BOARD_COMPUTED
import com.onelastcut.core.model.EventType.CARD_ISSUED
import com.onelastcut.core.model.EventType.CLOTH_CONFIRMED
import com.onelastcut.core.model.EventType.CONSENT_TICKED
import com.onelastcut.core.model.EventType.CUT_RECORDED
import com.onelastcut.core.model.EventType.INTAKE_CAPTURED
import com.onelastcut.core.model.EventType.ORDER_COMPLETED
import com.onelastcut.core.model.EventType.ORDER_ENTERED
import com.onelastcut.core.model.EventType.ORDER_STOPPED
import com.onelastcut.core.model.EventType.REFUSED
import com.onelastcut.core.model.EventType.REPLANNED
import com.onelastcut.core.model.fakes.Canned
import com.onelastcut.core.model.fakes.FAKE_SHOP
import com.onelastcut.core.model.fakes.FakeClothReader
import com.onelastcut.core.model.fakes.FakeOptionPlanner
import com.onelastcut.core.model.fakes.FakeOrderStore
import com.onelastcut.core.model.fakes.replay
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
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
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest

class FakesTest {
    private val filesDir = createTempDirectory().toFile()

    @AfterTest
    fun deleteFiles() {
        filesDir.deleteRecursively()
    }

    private val decided = listOf(CONSENT_TICKED, INTAKE_CAPTURED, CLOTH_CONFIRMED, ORDER_ENTERED, BOARD_COMPUTED)

    private val consent =
        EventDraft(CONSENT_TICKED, Instant.fromEpochMilliseconds(0), Payload.ConsentTicked(1, "en-IN", 12))

    private fun capture(phase: CapturePhase, refs: Map<String, Sha256> = emptyMap()) = consent.copy(
        type = INTAKE_CAPTURED,
        payload = Payload.IntakeCaptured(
            phase, CaptureId("c1"), CaptureMode.AI, SurveyId("s1"), Um(500), Um(5000),
            accuracyMeasured = true, partial = false, rmsPxMilli = 400, sizeErrPpm = emptyList(), posErr = emptyList(),
            refs = refs,
        ),
    )

    @Test
    fun `cloth and order may arrive in either order`() {
        val intake = listOf(CONSENT_TICKED, INTAKE_CAPTURED)
        assertEquals(OrderState.READ, replay(intake + ORDER_ENTERED))
        assertEquals(OrderState.ORDERED, replay(intake + ORDER_ENTERED + CLOTH_CONFIRMED))
        assertEquals(OrderState.ORDERED, replay(intake + CLOTH_CONFIRMED + ORDER_ENTERED))
    }

    @Test
    fun `a replan needs a new approval`() {
        assertEquals(OrderState.DECIDED, replay(decided + REFUSED))
        assertEquals(OrderState.CUTTING, replay(decided + APPROVED + CUT_RECORDED))
        assertEquals(OrderState.DECIDED, replay(decided + APPROVED + REPLANNED))
        assertNull(replay(decided + APPROVED + REPLANNED + CUT_RECORDED))
    }

    @Test
    fun `closed orders take no more work`() {
        assertEquals(OrderState.STOPPED, replay(decided + ORDER_STOPPED))
        assertNull(replay(decided + ORDER_STOPPED + BOARD_COMPUTED))
        assertNull(replay(decided + APPROVED + ORDER_COMPLETED + ORDER_STOPPED))
        assertNull(replay(listOf(CONSENT_TICKED, ORDER_STOPPED)))
    }

    @Test
    fun `the store chains events and rejects an illegal one without storing it`() = runTest {
        val store = FakeOrderStore(filesDir)
        val id = store.open(consent)
        assertFailsWith<IllegalStateException> { store.append(id, consent) }
        val second = store.append(id, capture(CapturePhase.INTAKE))
        val events = store.timeline(id).first()
        assertEquals(listOf(CONSENT_TICKED, INTAKE_CAPTURED), events.map { it.type })
        assertEquals(events.first().eventHash, second.event.prevHash)
    }

    @Test
    fun `the store lists orders until they are deleted`() = runTest {
        val store = FakeOrderStore(filesDir)
        val ids = listOf(store.open(consent), store.open(consent))
        store.append(ids[1], capture(CapturePhase.INTAKE))
        val listed = store.orders().first()
        val states = listed.map { it.id to it.state }.toSet()
        assertEquals(setOf(ids[0] to OrderState.INTAKE, ids[1] to OrderState.READ), states)
        assertEquals(2, listed.map { it.orderNo }.toSet().size)
        assertEquals(1, store.order(ids[1]).first().headSeq)
        store.delete(ids[0])
        assertEquals(listOf(ids[1]), store.orders().first().map { it.id })
    }

    @Test
    fun `a recheck photo is accepted only while cutting`() = runTest {
        val store = FakeOrderStore(filesDir)
        val id = store.open(consent)
        assertFailsWith<IllegalStateException> { store.append(id, capture(CapturePhase.RECHECK)) }
        store.append(id, capture(CapturePhase.INTAKE))
        for (type in listOf(CLOTH_CONFIRMED, ORDER_ENTERED, BOARD_COMPUTED, APPROVED)) {
            store.append(id, consent.copy(type = type))
        }
        assertFailsWith<IllegalStateException> { store.append(id, capture(CapturePhase.INTAKE)) }
        store.append(id, capture(CapturePhase.RECHECK))
        assertEquals(OrderState.CUTTING, store.order(id).first().state)
    }

    @Test
    fun `appending a document returns its hash beside the refs already given`() = runTest {
        val store = FakeOrderStore(filesDir)
        val id = store.open(consent)
        val earlier = Sha256("ab".repeat(32))
        val draft = capture(CapturePhase.INTAKE, refs = mapOf(BlobRole.RASTER to earlier))
        val refs = store.append(
            id,
            draft.copy(docs = mapOf(BlobRole.STILL to BlobSource.InMemory(Bytes("abc".toByteArray())))),
        ).refs
        assertEquals(earlier, refs[BlobRole.RASTER])
        assertEquals(
            Sha256("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"),
            refs[BlobRole.STILL],
        )
    }

    @Test
    fun `a label can be set and cleared without an event`() = runTest {
        val store = FakeOrderStore(filesDir)
        val id = store.open(consent)
        store.setLabel(id, "Blue silk")
        assertEquals("Blue silk", store.order(id).first().label)
        store.setLabel(id, null)
        assertNull(store.order(id).first().label)
        assertEquals(1, store.timeline(id).first().size)
    }

    private suspend fun FakeOrderStore.add(id: OrderId, type: EventType, payload: Payload = consent.payload) =
        append(id, consent.copy(type = type, payload = payload))

    private suspend fun FakeOrderStore.openDecided(): OrderId {
        val id = open(consent)
        append(id, capture(CapturePhase.INTAKE))
        for (type in listOf(CLOTH_CONFIRMED, ORDER_ENTERED, BOARD_COMPUTED)) add(id, type)
        return id
    }

    private suspend fun FakeOrderStore.issue(id: OrderId, forSeq: Int, label: String = "Order 1") =
        add(id, CARD_ISSUED, Payload.CardIssued(forSeq, FAKE_SHOP, label)).refs.getValue(BlobRole.CARD)

    @Test
    fun `a card changes only when the label does`() = runTest {
        val store = FakeOrderStore(filesDir)
        val id = store.openDecided()
        val seq = store.add(id, APPROVED).event.seq
        store.setLabel(id, "Blue silk")
        val first = store.cardDoc(id, seq)
        assertEquals(first.hash, store.issue(id, seq, "Blue silk"))
        assertEquals(first, store.cardDoc(id, seq))

        store.setLabel(id, "Red silk")
        val second = store.cardDoc(id, seq)
        assertNotEquals(first.hash, second.hash)
        assertEquals(second.hash, store.issue(id, seq, "Red silk"))
        val issued = store.timeline(id).first().mapNotNull { it.refs[BlobRole.CARD] }
        assertEquals(listOf(first.hash, second.hash), issued)
    }

    @Test
    fun `only a proposal, an approval or a refusal has a card`() = runTest {
        val store = FakeOrderStore(filesDir)
        val id = store.openDecided()
        for (seq in 0..5) {
            assertFailsWith<IllegalStateException> { store.cardDoc(id, seq) }
            assertFailsWith<IllegalStateException> { store.issue(id, seq) }
        }
        for (type in listOf(APPROVAL_SHOWN, REFUSED, APPROVED)) {
            val seq = store.add(id, type).event.seq
            assertEquals(store.cardDoc(id, seq).hash, store.issue(id, seq))
        }
    }

    @Test
    fun `a remote approval names the proposal card that was sent`() = runTest {
        val store = FakeOrderStore(filesDir)
        val id = store.openDecided()
        val refused = store.issue(id, store.add(id, REFUSED).event.seq)
        val proposal = store.issue(id, store.add(id, APPROVAL_SHOWN).event.seq)
        suspend fun approve(card: Sha256) = store.add(
            id, APPROVED_REMOTELY,
            Payload.ApprovedRemotely("said yes", RemoteChannel.CALL, Sha256("00"), card),
        )
        assertFailsWith<IllegalStateException> { approve(refused) }
        val seq = approve(proposal).event.seq
        assertNotEquals(proposal, store.issue(id, seq))
    }

    @Test
    fun `the store fills the key level on signed payloads only`() = runTest {
        val store = FakeOrderStore(filesDir)
        val hash = Sha256("00")
        val id = store.openDecided()
        val shown = store.add(id, APPROVAL_SHOWN, Payload.ApprovalShown(hash, "en-IN")).event.seq
        assertNull(store.payload(id, shown).keyLevel)
        val remote = store.openDecided()
        val sent = store.issue(remote, store.add(remote, APPROVAL_SHOWN).event.seq)
        val signed = listOf(
            id to store.add(id, REFUSED, Payload.RefusedByCustomer(shown, RefusalReason.OTHER, null)),
            id to store.add(id, APPROVED, Payload.Approved(shown, hash, hash, ApproverMethod.TAP, false, null)),
            id to store.add(id, ORDER_COMPLETED, Payload.OrderCompleted(emptySet(), null)),
            remote to store.add(
                remote, APPROVED_REMOTELY, Payload.ApprovedRemotely("said yes", RemoteChannel.CALL, hash, sent),
            ),
            remote to store.add(remote, ORDER_STOPPED, Payload.OrderStopped(StopReason.ABANDONED, null, null)),
        )
        for ((order, appended) in signed) {
            assertEquals(KeyLevel.NONE, store.payload(order, appended.event.seq).keyLevel, "${appended.event.type}")
        }
    }

    @Test
    fun `a resumed order reads back its hashes, payloads and documents`() = runTest {
        val store = FakeOrderStore(filesDir)
        val notice = mapOf(BlobRole.NOTICE to BlobSource.InMemory(Bytes("notice".toByteArray())))
        val id = store.open(consent.copy(docs = notice))
        val source = filesDir.resolve("still.jpg").apply { writeText("still") }
        val photo = capture(CapturePhase.INTAKE)
            .copy(docs = mapOf(BlobRole.STILL to BlobSource.OnDisk(FileRef(source.name))))
        val appended = store.append(id, photo)
        source.delete()

        val (opened, captured) = store.timeline(id).first()
        assertEquals(appended.refs, captured.refs)
        val payload = assertIs<Payload.IntakeCaptured>(store.payload(id, captured.seq))
        assertEquals(captured.refs, payload.refs)
        assertNotNull(payload.surveyHash)
        suspend fun text(hash: Sha256) =
            filesDir.resolve(assertIs<StoredDoc.Present>(store.read(id, hash)).file.path).readText()
        assertEquals("notice", text(opened.refs.getValue(BlobRole.NOTICE)))
        assertEquals("still", text(captured.refs.getValue(BlobRole.STILL)))
        assertFailsWith<IllegalStateException> { store.read(id, Sha256("00")) }
    }

    @Test
    fun `a pruned document keeps its hash and loses its file`() = runTest {
        val store = FakeOrderStore(filesDir)
        val notice = mapOf(BlobRole.NOTICE to BlobSource.InMemory(Bytes("notice".toByteArray())))
        val id = store.open(consent.copy(docs = notice))
        val hash = store.timeline(id).first().single().refs.getValue(BlobRole.NOTICE)
        val file = filesDir.resolve(assertIs<StoredDoc.Present>(store.read(id, hash)).file.path)
        val at = Instant.fromEpochMilliseconds(5)
        store.prune(id, hash, at)
        assertEquals(StoredDoc.Pruned(at), store.read(id, hash))
        assertFalse(file.exists())
        assertEquals(hash, store.timeline(id).first().single().refs[BlobRole.NOTICE])
    }

    @Test
    fun `recovery removes only files that no order owns`() = runTest {
        val notice = mapOf(BlobRole.NOTICE to BlobSource.InMemory(Bytes("notice".toByteArray())))
        FakeOrderStore(filesDir).open(consent.copy(docs = notice))
        val store = FakeOrderStore(filesDir)
        val id = store.open(consent.copy(docs = notice))
        store.recover()
        assertEquals(listOf(id.value), filesDir.resolve("fake-orders").list().orEmpty().toList())
    }

    @Test
    fun `the board streams rows and shows all five verdicts`() = runTest {
        val boards = FakeOptionPlanner().board(Canned.cloth, Canned.order, Mm(5.0)).toList()
        assertEquals(Canned.board, boards.last())
        assertTrue(boards.zipWithNext().all { (a, b) -> a.variants.size <= b.variants.size })
        val verdicts = listOf(Canned.board.asOrdered) + Canned.board.variants.map { it.verdict }
        assertEquals(5, verdicts.map { it::class }.toSet().size)
    }

    @Test
    fun `an edit counts as a correction`() = runTest {
        val session = FakeClothReader(CaptureMode.MANUAL)
            .open(Canned.plan, ReadHints(CaptureMode.MANUAL, null, matPresent = true, plannedLayout = null))
        val edited = assertIs<ClothRecord>(session.apply(ReadEdit.SetOneWay(true)))
        assertEquals(1, edited.corrections)
        assertTrue(edited.oneWay)
        assertEquals(CaptureMode.MANUAL, edited.captureMode)
        assertEquals(edited, session.result.value)
    }
}
