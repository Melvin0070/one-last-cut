package com.onelastcut.app

import android.app.Application
import android.os.Looper
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LiveMarkingTest {
    private val app = RuntimeEnvironment.getApplication()
    private val input = TapeInput("1800", "1300", sampleSizeM)

    private fun approved() = runBlocking {
        val review = LiveTicket(
            "A", tapeOnly = true, consentAt = 1, input = input,
            options = LivePlanning.solve(input), step = LiveStep.LAYOUT,
        ).select(0)
        assertNotNull(review?.decide(true))
    }

    private fun LiveOrders.settle() {
        val deadline = System.nanoTime() + 30_000_000_000
        do {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(2)
        } while (busy && System.nanoTime() < deadline)
        assertFalse(busy)
    }

    private fun reopened(ticket: LiveTicket): LiveOrders {
        TicketFiles(File(app.noBackupFilesDir, "tape-orders")).save(ticket)
        val model = LiveOrders(app)
        model.settle()
        model.open(ticket)
        model.settle()
        return model
    }

    @Test
    fun `an old order saved at an outline vertex restarts its marks and still needs the check before marking`() {
        val model = reopened(approved().copy(step = LiveStep.MARK, point = 347))
        assertNull(model.error)
        assertEquals(LiveStep.CHECK, model.active?.step)
        assertEquals(0, model.active?.point)
        model.advance(1)
        model.settle()
        assertEquals(0, model.active?.point, "Nothing advances before the cloth is checked again")
        model.confirm()
        model.settle()
        assertEquals(LiveStep.MARK, model.active?.step)
    }

    @Test
    fun `a saved step inside the guide is kept`() {
        assertEquals(12, reopened(approved().copy(step = LiveStep.MARK, point = 12)).active?.point)
    }

    @Test
    fun `the last marking step finishes the order`() {
        val ticket = approved()
        val last = assertNotNull(markingStepCount(ticket)) - 1
        val model = reopened(ticket.copy(point = last - 1))
        model.confirm()
        model.settle()
        model.advance(1)
        model.settle()
        assertEquals(LiveStep.MARK to last, model.active?.let { it.step to it.point })
        model.advance(1)
        model.settle()
        assertEquals(LiveStep.DONE, model.active?.step)
    }

    @Test
    fun `an order changed after approval has no marking steps`() {
        val ticket = approved()
        val wider = input.values + (OrderField.BUST to "38")
        assertNull(markingStepCount(ticket.copy(input = input.copy(values = wider))))
        assertNull(markingStepCount(ticket.copy(selection = null)))
    }
}
