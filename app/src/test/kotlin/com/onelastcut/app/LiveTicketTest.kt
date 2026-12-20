package com.onelastcut.app

import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class LiveTicketTest {
    @get:Rule val directory = TemporaryFolder()

    @Test
    fun `only the reviewed choice resumes and edits require new approval`() = runBlocking<Unit> {
        val input = TapeInput("1800", "1300", sampleSizeM, "6")
        val ticket = LiveTicket(
            "QA", input = input, step = LiveStep.LAYOUT, photo = OrderPhoto("test.jpg", 0, "test"),
            options = LivePlanning.solve(input),
        )
        assertNull(ticket.decide(true))
        assertNull(ticket.copy(options = ticket.options.map { it.copy(fit = null) }).select(0))
        val review = assertNotNull(ticket.select(1))
        assertNull(review.copy(photo = null).decide(true))
        assertEquals(ticket, review.decide(false))
        val approved = assertNotNull(review.decide(true))
        val marking = approved.copy(step = LiveStep.MARK, point = 3)
        val files = TicketFiles(directory.root)
        files.save(marking)
        File(directory.root, "broken").mkdir()
        var warning = false
        val restored = files.list { warning = true }.single().resume()
        assertTrue(warning)
        assertEquals(approved.copy(point = 3), restored)
        assertNotNull(LivePlanning.replay(restored.input, assertNotNull(restored.chosen)))
        val changed = restored.revise(LiveStep.CLOTH)
        assertNull(changed.approved)
        assertNull(changed.chosen)
        assertEquals(0, changed.point)
        files.delete(restored)
        assertTrue(files.list {}.isEmpty())
    }
}
