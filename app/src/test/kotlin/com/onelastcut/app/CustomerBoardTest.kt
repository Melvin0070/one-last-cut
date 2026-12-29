package com.onelastcut.app

import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.Um
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test

class CustomerBoardTest {
    private val sample = TapeInput("720", "1200", sampleSizeM + (OrderField.SLEEVE_LENGTH to "24"), "6")
    private val roomy = TapeInput("1800", "1300", sampleSizeM, "6")
    private val at = CustomerVisit("order", "en")

    private fun planned(input: TapeInput) = runBlocking {
        LiveTicket(
            "A", id = "order", tapeOnly = true, consentAt = 1, input = input, step = LiveStep.LAYOUT,
            options = LivePlanning.solve(input),
        )
    }

    private fun LiveTicket.layouts() = options.withIndex().filter { it.value.fit != null }
        .associate { (index, option) -> index to assertNotNull(LivePlanning.replay(input, option)) }

    private fun LiveTicket.visited() = at.copy(ticketId = id, place = CustomerVisit.Place.WITH_CUSTOMER, shownIn = "en")

    @Test
    fun `the sample shows the refused order with its reason beside the shorter sleeve that fits`() {
        val ticket = planned(sample)
        val (asked, shorter) = CustomerBoard.cards(ticket, ticket.layouts())
        assertEquals("24" to null, asked.sleeve to asked.insteadOf)
        assertEquals(CustomerAnswer.NO_FIT, asked.answer)
        assertEquals(LiveDecision.AREA, asked.decision)
        assertEquals("29¼", asked.needs)
        assertFalse(asked.canOpen)
        assertEquals("6" to "24", shorter.sleeve to shorter.insteadOf)
        assertTrue(shorter.canOpen)
        assertEquals("1⅛", shorter.leftOver)
        assertEquals(SizeBasis.TAPE, shorter.basis)
    }

    @Test
    fun `every variant the planner returns gets a card`() {
        val ticket = planned(roomy)
        val more = ticket.copy(options = ticket.options + ticket.options.last().copy(sleeve = "5"))
        assertEquals(listOf("8", "6", "5"), CustomerBoard.cards(more, ticket.layouts()).map { it.sleeve })
    }

    @Test
    fun `each decision is a fit, a no, too tight or undecided, and never more than was proved`() {
        val ticket = planned(roomy)
        val fit = ticket.options.first()
        val expected = mapOf(
            LiveDecision.SHORT to CustomerAnswer.NO_FIT, LiveDecision.NARROW to CustomerAnswer.NO_FIT,
            LiveDecision.AREA to CustomerAnswer.NO_FIT, LiveDecision.NO_FIT to CustomerAnswer.NO_FIT,
            LiveDecision.TIGHT to CustomerAnswer.TOO_TIGHT, LiveDecision.DRAFT to CustomerAnswer.NOT_DECIDED,
            LiveDecision.UNKNOWN to CustomerAnswer.NOT_DECIDED, LiveDecision.ESTIMATE to CustomerAnswer.NOT_DECIDED,
            LiveDecision.BOXED to CustomerAnswer.NOT_DECIDED,
        )
        assertEquals(LiveDecision.entries.toSet(), expected.keys + LiveDecision.ROWS + LiveDecision.GRID)
        for ((decision, answer) in expected) {
            val missed = ticket.copy(options = listOf(fit.copy(fit = null, decision = decision, remainingMm = 40)))
            val card = CustomerBoard.cards(missed, emptyMap()).single()
            assertEquals(answer, card.answer, "$decision")
            assertFalse(card.canOpen, "$decision")
            assertNull(card.leftOver, "$decision")
        }
    }

    @Test
    fun `a stored fit without a verified layout or a finished proof is undecided and cannot be approved`() {
        val ticket = planned(roomy)
        val layouts = ticket.layouts()
        val fit = assertNotNull(ticket.options.first().fit)
        val unproved = ticket.options.first().copy(fit = fit.copy(basis = fit.basis.copy(proof = Proof.INCOMPLETE)))
        val cases = listOf(
            ticket to emptyMap(), ticket to mapOf(0 to emptyList()), ticket.copy(options = listOf(unproved)) to layouts,
        )
        for ((case, shown) in cases) {
            assertEquals(CustomerAnswer.NOT_DECIDED, CustomerBoard.cards(case, shown).first().answer)
            val review = assertNotNull(case.select(0))
            assertFalse(CustomerBoard.canApprove(review, shown, review.visited(), "en", drawn = true, agreed = true))
        }
        val missed = ticket.copy(options = ticket.options.map { it.copy(fit = null) })
        assertNull(missed.select(0))
        val forced = missed.copy(step = LiveStep.CUSTOMER, selection = 0)
        assertFalse(CustomerBoard.canApprove(forced, layouts, forced.visited(), "en", drawn = true, agreed = true))
        assertNull(forced.decide(true))
    }

    @Test
    fun `approval needs the customer, the drawn layout and the tick`() {
        val ticket = planned(roomy)
        val layouts = ticket.layouts()
        val review = assertNotNull(ticket.select(1))
        val visit = review.visited()
        assertTrue(CustomerBoard.canApprove(review, layouts, visit, "en", drawn = true, agreed = true))
        assertFalse(CustomerBoard.canApprove(review, layouts, visit, "en", drawn = false, agreed = true))
        assertFalse(CustomerBoard.canApprove(review, layouts, visit, "en", drawn = true, agreed = false))
        assertFalse(CustomerBoard.canApprove(ticket, layouts, visit, "en", drawn = true, agreed = true))
        assertFalse(CustomerBoard.canApprove(review, layouts, visit, "hi", drawn = true, agreed = true), "Shown in en")
        for (other in listOf(null, at, visit.copy(ticketId = "another"), visit.interrupted())) {
            assertFalse(CustomerBoard.canApprove(review, layouts, other, "en", drawn = true, agreed = true))
        }
    }

    @Test
    fun `the phone goes over and comes back before the tailor sees anything else`() {
        val ticket = planned(roomy)
        assertNull(customerScreen(ticket, null))
        assertEquals(CustomerScreen.HandOver, customerScreen(ticket, at))
        val visit = ticket.visited()
        assertEquals(CustomerScreen.Board, customerScreen(ticket, visit))
        assertEquals(CustomerScreen.Look(1), customerScreen(ticket, visit.copy(looking = 1)))
        val review = assertNotNull(ticket.select(1))
        assertEquals(CustomerScreen.HandOver, customerScreen(review, null), "A reopened order starts at the hand-over")
        assertEquals(CustomerScreen.Terms(1), customerScreen(review, visit))
        assertEquals(CustomerScreen.HandOver, customerScreen(review, visit.interrupted()))
        val approved = assertNotNull(review.decide(true))
        assertEquals(true, assertIs<CustomerScreen.HandBack>(customerScreen(approved, visit)).approved)
        assertEquals(CustomerScreen.HandBack(true), customerScreen(approved, visit.interrupted()))
        assertNull(customerScreen(approved, null))
        assertNull(customerScreen(ticket.revise(LiveStep.SIZE), visit))
    }

    @Test
    fun `a no is marked on its card only once the order is back at the choices`() {
        val asking = at.copy(place = CustomerVisit.Place.WITH_CUSTOMER, refusing = 1)
        assertEquals(asking, asking.settled(LiveStep.CUSTOMER))
        assertEquals(setOf(1), asking.settled(LiveStep.LAYOUT).refused)
        val ticket = planned(roomy)
        val cards = CustomerBoard.cards(ticket, ticket.layouts(), setOf(1))
        assertEquals(listOf(false, true), cards.map { it.refused })
        assertTrue(cards.all { it.canOpen }, "The customer may change their mind")
    }

    @Test
    fun `room to spare is rounded down and a need is rounded up`() {
        assertEquals("1⅛", CustomerBoard.inches(Um(29_000), up = false))
        assertEquals("1¼", CustomerBoard.inches(Um(29_000), up = true))
        assertEquals("1", CustomerBoard.inches(Um(25_400), up = true))
        assertEquals("⅛", CustomerBoard.inches(Um(1), up = true))
        assertEquals("0", CustomerBoard.inches(Um(3_174), up = false))
    }
}
