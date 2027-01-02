package com.onelastcut.app

import android.graphics.Bitmap
import android.os.Looper
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CustomerApprovalTest {
    private val input = TapeInput("1800", "1300", sampleSizeM, "6")
    private val ticket = runBlocking {
        LiveTicket(
            "A", id = "order", tapeOnly = true, consentAt = 1, input = input, step = LiveStep.LAYOUT,
            options = LivePlanning.solve(input),
        )
    }
    private val layouts = ticket.options.indices.associateWith {
        assertNotNull(LivePlanning.replay(input, ticket.options[it]))
    }
    private var drawings = 0

    private fun approval(draw: () -> LayoutPicture?) = CustomerApproval(Dispatchers.Main) { _, _, _ ->
        drawings++
        draw()
    }

    private fun picture() =
        LayoutPicture(Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888), PictureSource.ENTERED_SIZE, false)

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** Compose keeps one dispatcher for the whole process. A turn left on it here would blank every later screen test. */
    @After
    fun drain() = idle()

    @Test
    fun `each layout is drawn once however often the customer moves between cards`() {
        val customer = approval(::picture)
        customer.arrive(ticket, "en")
        assertIs<CustomerPicture.Drawing>(customer.picture(0))
        repeat(3) {
            customer.prepare(ticket, layouts, null)
            idle()
            customer.look(it % 2)
            customer.look(null)
        }
        assertEquals(2, drawings)
        assertIs<CustomerPicture.Ready>(customer.picture(0))
        assertIs<CustomerPicture.Ready>(customer.picture(1))
    }

    @Test
    fun `a changed cloth is never shown with the old picture`() {
        val customer = approval(::picture)
        customer.arrive(ticket, "en")
        customer.prepare(ticket, layouts, null)
        idle()
        customer.prepare(ticket.copy(input = input.copy(length = "1700")), layouts, null)
        assertIs<CustomerPicture.Drawing>(customer.picture(0))
        idle()
        assertEquals(4, drawings)
    }

    @Test
    fun `a picture that fails says so and can be drawn again`() {
        var works = false
        val customer = approval { if (works) picture() else error("no memory for it") }
        customer.arrive(ticket, "en")
        customer.prepare(ticket, layouts, null)
        idle()
        assertIs<CustomerPicture.Failed>(customer.picture(0))
        works = true
        customer.drawAgain(ticket, layouts, null)
        idle()
        assertIs<CustomerPicture.Ready>(customer.picture(0))
        assertIs<CustomerPicture.Failed>(
            approval { null }.also {
                it.prepare(ticket, layouts, null)
                idle()
            }.picture(0),
        )
    }

    @Test
    fun `leaving the app asks who holds the phone again`() {
        val customer = approval(::picture)
        customer.handOver(ticket, "en")
        customer.arrive(ticket, "hi")
        assertEquals("en", customer.visit?.language, "The tailor's language is the one to go back to")
        customer.look(1)
        customer.interrupted()
        customer.follow(ticket)
        assertEquals(CustomerScreen.HandOver, customerScreen(ticket, customer.visit))
    }

    @Test
    fun `the visit ends with the order or the step it belongs to`() {
        for (next in listOf(null, ticket.copy(id = "another"), ticket.revise(LiveStep.SIZE))) {
            val customer = approval(::picture)
            customer.arrive(ticket, "en")
            customer.follow(ticket)
            assertNotNull(customer.visit)
            customer.follow(next)
            assertNull(customer.visit)
        }
    }
}
