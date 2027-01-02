package com.onelastcut.app

import android.os.Looper
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestApp::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class LiveMarkingTest {
    private val app = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob())
    private val input = TapeInput("1800", "1300", sampleSizeM)

    @After
    fun close() = scope.cancel()

    private fun studio() = StudioStore.open(app, scope)

    private fun approved() = runBlocking {
        val review = LiveTicket(
            "A", tapeOnly = true, consentAt = 1, input = input,
            options = solveUnhurried(input), step = LiveStep.LAYOUT,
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

    private fun reopen(): LiveOrders {
        val model = unhurriedOrders(app, studio())
        model.settle()
        model.open(model.orders.single())
        model.settle()
        return model
    }

    /** Records the order step by step up to a mark at its [LiveTicket.point], then opens it in a new process. */
    private fun reopened(ticket: LiveTicket): LiveOrders {
        runBlocking {
            val studio = studio()
            val id = studio.create(ticket.revise(LiveStep.CLOTH)).id
            studio.save(ticket.revise(LiveStep.SIZE).copy(id = id))
            for (step in listOf(LiveStep.LAYOUT, LiveStep.CUSTOMER, LiveStep.CHECK, LiveStep.MARK)) {
                studio.save(ticket.copy(id = id, step = step))
            }
        }
        return reopen()
    }

    private fun LiveOrders.assertRestartsAndNeedsTheCheck() {
        assertNull(error)
        assertEquals(LiveStep.CHECK, active?.step)
        assertEquals(0, active?.point)
        advance(1)
        settle()
        assertEquals(0, active?.point, "Nothing advances before the cloth is checked again")
        confirm()
        settle()
        assertEquals(LiveStep.MARK, active?.step)
    }

    @Test
    fun `an old order saved at an outline vertex restarts its marks and still needs the check before marking`() {
        reopened(approved().copy(step = LiveStep.MARK, point = 347)).assertRestartsAndNeedsTheCheck()
    }

    @Test
    fun `an old order file saved at an outline vertex also needs its approval again before the check`() {
        val old = approved().copy(step = LiveStep.MARK, point = 347)
        TicketFiles(File(app.noBackupFilesDir, "tape-orders")).save(old)
        val model = reopen()
        assertEquals(old.id, model.active?.id)
        assertEquals(LiveStep.LAYOUT, model.active?.step)
        assertNull(model.active?.approved)
        model.confirm()
        model.settle()
        assertEquals(LiveStep.LAYOUT, model.active?.step)
        model.choose(0)
        model.settle()
        model.respond(true)
        model.settle()
        model.assertRestartsAndNeedsTheCheck()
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
    fun `a pause while a step is worked out keeps the order at the cloth check`() {
        val model = reopened(approved().copy(point = 3))
        model.confirm()
        model.settle()
        assertEquals(LiveStep.MARK to 3, model.active?.let { it.step to it.point })
        model.advance(1)
        model.pause(true)
        model.pause(false)
        model.settle()
        assertEquals(LiveStep.CHECK to 3, model.active?.let { it.step to it.point })
    }

    @Test
    fun `an order changed after approval has no marking steps`() {
        val ticket = approved()
        val wider = input.values + (OrderField.BUST to "38")
        assertNull(markingStepCount(ticket.copy(input = input.copy(values = wider))))
        assertNull(markingStepCount(ticket.copy(selection = null)))
    }
}
