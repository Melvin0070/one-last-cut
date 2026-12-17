package com.onelastcut.core.model

import com.onelastcut.core.model.EventType.APPROVED
import com.onelastcut.core.model.EventType.BOARD_COMPUTED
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
import com.onelastcut.core.model.fakes.FakeClothReader
import com.onelastcut.core.model.fakes.FakeOptionPlanner
import com.onelastcut.core.model.fakes.FakeOrderStore
import com.onelastcut.core.model.fakes.replay
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest

class FakesTest {
    private val decided = listOf(CONSENT_TICKED, INTAKE_CAPTURED, CLOTH_CONFIRMED, ORDER_ENTERED, BOARD_COMPUTED)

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
        val store = FakeOrderStore()
        val id = OrderId("o1")
        val payload = Payload.ConsentTicked(1, Sha256("00"), "en-IN", 12)
        val draft = EventDraft(CONSENT_TICKED, Instant.fromEpochMilliseconds(0), payload)
        val first = store.append(id, draft)
        assertFailsWith<IllegalStateException> { store.append(id, draft) }
        val second = store.append(id, draft.copy(type = INTAKE_CAPTURED))
        assertEquals(first.eventHash, second.prevHash)
        assertEquals(listOf(first, second), store.timeline(id).first())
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
