@file:Suppress("DEPRECATION")

package com.onelastcut.orders

import android.database.sqlite.SQLiteDatabase
import com.onelastcut.core.model.ApproverMethod
import com.onelastcut.core.model.BlobRole
import com.onelastcut.core.model.Bytes
import com.onelastcut.core.model.CaptureId
import com.onelastcut.core.model.CaptureMode
import com.onelastcut.core.model.CapturePhase
import com.onelastcut.core.model.CurveMode
import com.onelastcut.core.model.EnteredOptions
import com.onelastcut.core.model.EntryReason
import com.onelastcut.core.model.EventType
import com.onelastcut.core.model.EventType.APPROVAL_SHOWN
import com.onelastcut.core.model.EventType.APPROVED_REMOTELY
import com.onelastcut.core.model.EventType.BOARD_COMPUTED
import com.onelastcut.core.model.EventType.CARD_ISSUED
import com.onelastcut.core.model.EventType.CLOTH_CONFIRMED
import com.onelastcut.core.model.EventType.CONSENT_TICKED
import com.onelastcut.core.model.EventType.CUT_RECORDED
import com.onelastcut.core.model.EventType.FLAW_ADDED
import com.onelastcut.core.model.EventType.INTAKE_CAPTURED
import com.onelastcut.core.model.EventType.OPTION_CHOSEN
import com.onelastcut.core.model.EventType.ORDER_COMPLETED
import com.onelastcut.core.model.EventType.ORDER_ENTERED
import com.onelastcut.core.model.EventType.ORDER_STOPPED
import com.onelastcut.core.model.EventType.REFUSED
import com.onelastcut.core.model.EventType.REPLANNED
import com.onelastcut.core.model.EventType.STALE_PLAN_REFUSED
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.KeyId
import com.onelastcut.core.model.KeyLevel
import com.onelastcut.core.model.OrderEvent
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.Payload
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.RepeatKind
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.StatedBasis
import com.onelastcut.core.model.SurveyId
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VariantId
import com.onelastcut.core.model.VecUm
import com.onelastcut.core.model.VerdictKind
import com.onelastcut.orders.ResumeStep.APPROVED
import com.onelastcut.orders.ResumeStep.AWAIT_APPROVAL
import com.onelastcut.orders.ResumeStep.CAPTURE_INTAKE
import com.onelastcut.orders.ResumeStep.CLOSED
import com.onelastcut.orders.ResumeStep.COMPUTE_BOARD
import com.onelastcut.orders.ResumeStep.CONFIRM_CLOTH
import com.onelastcut.orders.ResumeStep.CUTTING
import com.onelastcut.orders.ResumeStep.ENTER_ORDER
import com.onelastcut.orders.ResumeStep.REVIEW_OPTIONS
import com.onelastcut.orders.ResumeStep.SHOW_APPROVAL
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ReplayCheckpointTest {

    private val file get() = File(RuntimeEnvironment.getApplication().noBackupFilesDir, "checkpoint-test.db")
    private val steps get() = listOf(consent, capture, cloth, entry, board, choice, shown, approval, cut, completion)

    @Test
    fun `reopen resumes each committed step without an in-memory projection`() = runBlocking {
        val expected = listOf(
            CAPTURE_INTAKE, CONFIRM_CLOTH, ENTER_ORDER, COMPUTE_BOARD, REVIEW_OPTIONS,
            SHOW_APPROVAL, AWAIT_APPROVAL, APPROVED, CUTTING, CLOSED,
        )
        val events = chain(steps)
        for ((index, row) in events.withIndex()) {
            val projected = assertIs<ReplayResult.Projected>(replayOrder(order, events.take(index + 1))).order
            UnauditedReplayCheckpoint(file).use { store ->
                assertEquals(CheckpointResult.Projected(projected), store.append(order, row))
            }
            UnauditedReplayCheckpoint(file).use { store ->
                val reopened = assertIs<CheckpointResult.Projected>(store.read(order)).order
                assertEquals(projected, reopened)
                assertEquals(expected[index], reopened.resume)
            }
        }
    }

    @Test
    fun `reopened checkpoint selection is only a candidate and disappears at the new head`() = runBlocking {
        val events = chain(steps)
        UnauditedReplayCheckpoint(file).use { store ->
            events.take(8).forEach { assertIs<CheckpointResult.Projected>(store.append(order, it)) }
        }
        UnauditedReplayCheckpoint(file).use { store ->
            val current = assertIs<CheckpointResult.Projected>(store.read(order)).order
            val selected = assertIs<ReplayMarkingSelection>(current.markingSelection)
            assertEquals(JournalHead(7, hash(8)), selected.approval)
            assertEquals(layout, selected.layoutHash)
            assertIs<CheckpointResult.Projected>(store.append(order, events[8]))
        }
        UnauditedReplayCheckpoint(file).use { store ->
            val current = assertIs<CheckpointResult.Projected>(store.read(order)).order
            assertEquals(remaining, current.layoutHash)
            assertNull(current.markingSelection)
        }
    }

    @Test
    fun `invalid consent never creates an order and valid intake survives reopen`() = runBlocking {
        val invalid = listOf(
            consent.copy(noticeVersion = 0), consent.copy(locale = " "), consent.copy(retentionMonths = 0),
        )
        UnauditedReplayCheckpoint(file).use { store ->
            for (payload in invalid) {
                assertEquals(
                    CheckpointResult.Rejected(0, ReplayFault.TRANSITION),
                    store.append(order, chain(listOf(payload)).single()),
                )
                assertEquals(CheckpointResult.Missing, store.read(order))
            }
            chain(listOf(consent, capture)).forEach { assertIs<CheckpointResult.Projected>(store.append(order, it)) }
        }
        UnauditedReplayCheckpoint(file).use { store ->
            assertEquals(CONFIRM_CLOTH, assertIs<CheckpointResult.Projected>(store.read(order)).order.resume)
        }
    }

    @Test
    fun `illegal transitions are sealed refusals and never committed`() = runBlocking {
        val rows = chain(listOf(consent, completion))
        UnauditedReplayCheckpoint(file).use { store ->
            assertEquals(CheckpointResult.Missing, store.read(order))
            val saved = assertIs<CheckpointResult.Projected>(store.append(order, rows.first()))
            assertEquals(CheckpointResult.Rejected(1, ReplayFault.TRANSITION), store.append(order, rows.last()))
            assertEquals(saved, store.read(order))
            assertEquals(
                CheckpointResult.Rejected(1, ReplayFault.ORDER_ID),
                store.append(order, rows.last().copy(event = rows.last().event.copy(orderId = OrderId("other")))),
            )
        }
        UnauditedReplayCheckpoint(file).use { store ->
            assertEquals(CAPTURE_INTAKE, assertIs<CheckpointResult.Projected>(store.read(order)).order.resume)
        }
    }

    @Test
    fun `truncated committed history is damaged and cannot accept another event`() = runBlocking {
        val rows = chain(listOf(consent, capture, cloth))
        UnauditedReplayCheckpoint(file).use { store ->
            rows.take(2).forEach { assertIs<CheckpointResult.Projected>(store.append(order, it)) }
        }
        sqlite { execSQL("DELETE FROM journal_event WHERE seq = 1") }
        UnauditedReplayCheckpoint(file).use { store ->
            assertEquals(CheckpointResult.Damaged, store.read(order))
            assertEquals(CheckpointResult.Damaged, store.append(order, rows.last()))
        }
    }

    @Test
    fun `undecodable payload and inconsistent encoded envelope are explicit damage`() = runBlocking {
        for (column in listOf("payload", "body")) {
            val id = OrderId(column)
            val row = chain(listOf(consent)).single().let { it.copy(event = it.event.copy(orderId = id)) }
            UnauditedReplayCheckpoint(file).use { store ->
                assertIs<CheckpointResult.Projected>(store.append(id, row))
            }
            sqlite {
                val guard = rawQuery("SELECT sql FROM sqlite_master WHERE name = 'journal_event_no_update'", null).use {
                    check(it.moveToFirst())
                    it.getString(0)
                }
                execSQL("DROP TRIGGER journal_event_no_update")
                val bytes = if (column == "payload") byteArrayOf(-1) else "{}".encodeToByteArray()
                execSQL("UPDATE journal_event SET $column = ? WHERE orderId = ?", arrayOf(bytes, id.value))
                execSQL(guard)
            }
            UnauditedReplayCheckpoint(file).use { store ->
                assertEquals(CheckpointResult.Damaged, store.read(id))
                assertEquals(CheckpointResult.Damaged, store.append(id, row))
            }
        }
    }

    private fun sqlite(block: SQLiteDatabase.() -> Unit) {
        SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use(block)
    }
    private fun chain(payloads: List<Payload>): List<ReplayInput> = payloads.mapIndexed { seq, payload ->
        val type = when (payload) {
            is Payload.ConsentTicked -> CONSENT_TICKED
            is Payload.IntakeCaptured -> INTAKE_CAPTURED
            is Payload.FlawAdded -> FLAW_ADDED
            is Payload.ClothConfirmed -> CLOTH_CONFIRMED
            is Payload.OrderEntered -> ORDER_ENTERED
            is Payload.BoardComputed -> BOARD_COMPUTED
            is Payload.OptionChosen -> OPTION_CHOSEN
            is Payload.ApprovalShown -> APPROVAL_SHOWN
            is Payload.Approved -> EventType.APPROVED
            is Payload.RefusedByCustomer -> REFUSED
            is Payload.ApprovedRemotely -> APPROVED_REMOTELY
            is Payload.CardIssued -> CARD_ISSUED
            is Payload.CutRecorded -> CUT_RECORDED
            is Payload.Replanned -> REPLANNED
            is Payload.StalePlanRefused -> STALE_PLAN_REFUSED
            is Payload.OrderCompleted -> ORDER_COMPLETED
            is Payload.OrderStopped -> ORDER_STOPPED
            is Payload.ManualIntake -> EventType.MANUAL_INTAKE
            is Payload.MarkingProgressed -> EventType.MARKING_PROGRESSED
            is Payload.CutChecked -> EventType.CUT_CHECKED
            is Payload.CutDisputed -> EventType.CUT_DISPUTED
            is Payload.RemnantIntake -> EventType.REMNANT_INTAKE
            is Payload.OrderImported -> EventType.ORDER_IMPORTED
        }
        // Test placeholders model opaque identifiers only. They are not canonical hashes or verified signatures.
        val event = OrderEvent(
            order, seq, type, Instant.fromEpochMilliseconds(1000L - seq), hash(50 + seq), hash(seq), hash(seq + 1),
            payload.keyLevel?.let { KeyId("0000000000000001") }, payload.keyLevel?.let { Bytes(byteArrayOf(0)) },
            payload.refs.toMap(),
        )
        ReplayInput(event, payload)
    }

    private val order = OrderId("checkpoint-fixture")
    private val front = PieceId("front")
    private val key = KeyLevel.TRUSTED_ENVIRONMENT
    private val raster = hash(21)
    private val clothHash = hash(22)
    private val newCloth = hash(23)
    private val layout = hash(24)
    private val remaining = hash(25)
    private val image = hash(26)
    private val cardHash = hash(27)
    private val basis = StatedBasis(
        Um(5000), setOf(Turn.DEG_0), Um(6000), Um(3000), Proof.SAFE_LAYOUT, 0, FoldScheme.FLAT, Um(800),
        CaptureMode.MANUAL, false, true,
    )
    private val consent = Payload.ConsentTicked(1, "en", 12, mapOf(BlobRole.NOTICE to hash(28)))
    private val capture = Payload.IntakeCaptured(
        CapturePhase.INTAKE, CaptureId("capture"), CaptureMode.MANUAL,
        SurveyId("survey"), Um(500), Um(6000), true, false, 500, emptyList(), emptyList(), hash(29),
        mapOf(BlobRole.STILL to hash(30), BlobRole.RASTER to raster),
    )
    private val cloth = Payload.ClothConfirmed(
        CaptureMode.MANUAL, 0, false, RepeatKind.NONE, mapOf(BlobRole.CLOTH to clothHash),
    )
    private val options = EnteredOptions(
        Um(100000), emptyList(), emptySet(), emptySet(), setOf(FoldScheme.FLAT), false, CurveMode.ENVELOPE, emptySet(),
        emptyList(),
    )
    private val entry = Payload.OrderEntered(
        1, EntryReason.INITIAL, "blouse", mapOf("B" to Um(920000)), options, emptyMap(), emptySet(),
    )
    private val board = Payload.BoardComputed(
        VerdictKind.FITS, Proof.SAFE_LAYOUT, 1, "1", hash(31),
        mapOf(BlobRole.CLOTH to clothHash, BlobRole.PIECES to hash(32), BlobRole.BOARD to hash(33)),
    )
    private val choice = Payload.OptionChosen(
        VariantId("as_ordered"), VerdictKind.FITS, null, Um(900), basis, null, mapOf(BlobRole.LAYOUT to layout),
    )
    private val shown = Payload.ApprovalShown(layout, "en", mapOf(BlobRole.IMAGE to image))
    private val approval = Payload.Approved(6, image, layout, ApproverMethod.TAP, false, null, key)
    private val card = Payload.CardIssued(7, "Shop", "Order 42", mapOf(BlobRole.CARD to cardHash))
    private val cut = Payload.CutRecorded(
        setOf(front), false, VecUm(Um(0), Um(0)), 0, mapOf(front to Um(0)),
        mapOf(BlobRole.RASTER to raster, BlobRole.CLOTH to newCloth, BlobRole.LAYOUT to remaining),
    )
    private val replanRefs = mapOf(BlobRole.CLOTH to newCloth, BlobRole.BOARD to hash(44))
    private val completion = Payload.OrderCompleted(setOf(front), null, key)
    private val intake = listOf(consent, capture)
    private val decided = intake + listOf(cloth, entry, board)
    private val presented = decided + listOf(choice, shown)
    private val approved = presented + approval

    private fun hash(i: Int) = Sha256(i.toString(16).padStart(64, '0'))
}
