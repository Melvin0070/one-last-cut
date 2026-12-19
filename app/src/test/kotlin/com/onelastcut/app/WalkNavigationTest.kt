package com.onelastcut.app

import android.os.Looper
import com.onelastcut.core.model.EventType
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE, application = OneLastCutApp::class)
class WalkNavigationTest {
    private val model by lazy { WalkViewModel(RuntimeEnvironment.getApplication()) }
    private val state get() = model.state.value

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun respond(step: WalkStep, reply: WalkReply = WalkReply.CONTINUE) {
        model.respond(step, reply)
        // The real option board solves on background threads, so one main-looper pass is not enough.
        val deadline = System.currentTimeMillis() + 60_000
        do {
            idle()
            if (state.next != null || state.closed) return
            Thread.sleep(20)
        } while (System.currentTimeMillis() < deadline)
    }

    @Test
    fun `home and run log are reversible and never act on the current order`() {
        assertEquals(WalkRoute.HOME, state.route)
        model.openKit()
        assertEquals(WalkRoute.KIT, state.route)
        model.back()
        model.openOrder()
        idle()
        assertEquals(WalkStep.CONSENT, state.next)
        respond(WalkStep.CONSENT)
        assertNull(state.orderId)
        model.setConsent(true)
        model.back()
        respond(WalkStep.CONSENT)
        assertNull(state.orderId)
        model.openOrder()
        respond(WalkStep.CONSENT)
        val first = assertNotNull(state.orderId)
        assertEquals(listOf(EventType.CONSENT_TICKED), state.events.map { it.type })
        assertEquals(WalkStep.CAPTURE, state.next)
        respond(WalkStep.CAPTURE)
        respond(WalkStep.READ)
        respond(WalkStep.ENTER_ORDER)
        respond(WalkStep.DECIDE)
        respond(WalkStep.APPROVE)
        assertEquals(WalkStep.CUSTOMER_RESPONSE, state.next)
        val shown = state.events
        assertEquals(EventType.APPROVAL_SHOWN, shown.last().type)
        model.openTimeline()
        model.openLog()
        assertEquals(WalkRoute.LOG, state.route)
        respond(WalkStep.CUSTOMER_RESPONSE)
        model.back()
        assertEquals(WalkRoute.TIMELINE, state.route)
        model.back()
        assertEquals(WalkRoute.ORDER, state.route)
        model.back()
        model.openOrder()
        assertEquals(first, state.orderId)
        assertEquals(shown, state.events)
        respond(WalkStep.CUT)
        assertEquals(shown, state.events)
        respond(WalkStep.CUSTOMER_RESPONSE, WalkReply.REFUSE)
        assertEquals(WalkStep.APPROVE, state.next)
        assertEquals(EventType.REFUSED, state.events.last().type)
        assertFalse(state.events.any { it.type == EventType.APPROVED || it.type == EventType.CUT_RECORDED })
        respond(WalkStep.APPROVE)
        respond(WalkStep.CUSTOMER_RESPONSE)
        assertEquals(WalkStep.CUT, state.next)
        assertEquals(listOf(EventType.APPROVED, EventType.CARD_ISSUED), state.events.takeLast(2).map { it.type })
        respond(WalkStep.CUT)
        respond(WalkStep.FINISH)
        assertEquals(WalkRoute.TIMELINE, state.route)
        model.back()
        model.newOrder()
        idle()
        assertEquals(WalkStep.CONSENT, state.next)
        assertFalse(state.consentChecked)
        respond(WalkStep.CONSENT)
        assertNull(state.orderId)
        model.setConsent(true)
        respond(WalkStep.CONSENT)
        assertNotEquals(first, assertNotNull(state.orderId))
    }
}
