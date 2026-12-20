package com.onelastcut.app

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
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
class LiveWorkflowTest {
    @get:Rule val directory = TemporaryFolder()
    private val input = TapeInput("1800", "1300", sampleSizeM, "6")

    @Test
    fun invalidExclusionsCannotReachPlanning() {
        for (box in listOf(
            FlawBox(), FlawBox("1", "1", "0", "1"), FlawBox("0", "1", "0", "1301"),
            FlawBox("1801", "1900", "10", "11"), FlawBox("-1", "1", "0", "1"),
        )) {
            val damaged = input.copy(flaw = box)
            assertFalse(damaged.measured)
            assertNull(damaged.order(false))
        }
    }

    @Test
    fun exclusionAffectsBothPlanningAndReopening() = runBlocking<Unit> {
        val damaged = input.copy(flaw = FlawBox("0", "200", "0", "1300"))
        val review = LiveTicket(
            "A", tapeOnly = true, consentAt = 1, input = damaged,
            options = LivePlanning.solve(damaged), step = LiveStep.LAYOUT,
        ).select(1)!!
        assertNull(review.copy(consentAt = null).decide(true))
        assertNull(review.copy(tapeOnly = false).decide(true))
        val approved = assertNotNull(review.decide(true))
        val files = TicketFiles(directory.root)
        files.save(approved)
        val restored = files.list { error("Unreadable") }.single()
        assertEquals(approved, restored)
        val choice = assertNotNull(restored.chosen)
        val shapes = assertNotNull(LivePlanning.replay(restored.input, choice))
        assertTrue(shapes.flatMap { it.outline.vertices }.all { it.x.value >= 210_000 })
        val blocked = input.copy(flaw = FlawBox("0", "1800", "0", "1300"))
        assertNull(LivePlanning.replay(blocked, choice))
        assertNull(studioReceipt(restored.copy(input = blocked), shapes))
        assertNotNull(studioReceipt(restored, shapes))
        assertNull(restored.revise(LiveStep.CLOTH).approved)
    }

    @Test
    fun practiceCannotPersistOrExportApproval() = runBlocking<Unit> {
        val practice = LiveTicket(
            "M", practice = true, tapeOnly = true, input = input,
            options = LivePlanning.solve(input), step = LiveStep.LAYOUT,
        )
        val checked = assertNotNull(practice.select(0)?.decide(true))
        val shapes = assertNotNull(LivePlanning.replay(input, assertNotNull(checked.chosen)))
        assertNull(studioReceipt(checked, shapes))
        val files = TicketFiles(directory.root)
        assertFailsWith<IllegalStateException> { files.save(checked) }
        assertTrue(directory.root.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun aPauseDuringStorageRequiresAnotherCheckEvenIfAlreadyResumed() {
        val marking = LiveTicket("A", step = LiveStep.MARK, point = 5)
        assertEquals(marking.resume(), marking.afterSave(paused = false, started = 2, current = 3))
        assertEquals(marking.resume(), marking.afterSave(paused = true, started = 2, current = 2))
        assertEquals(marking, marking.afterSave(paused = false, started = 2, current = 2))
    }

    @Test
    fun devanagariMeasurementsKeepTheirValue() {
        assertEquals("1800", "१८००".asciiDigits())
        assertEquals(quarterInput("14.25"), quarterInput("१४.२५"))
        assertEquals(quarterInput("5½"), quarterInput("५½"))
        assertTrue(input.copy(length = "१८००", width = "१३००").measured)
    }
}
