package com.onelastcut.app

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Looper
import com.onelastcut.core.model.ClothSizeOutcome
import com.onelastcut.core.model.ClothSizeSource
import com.onelastcut.core.model.EventType
import com.onelastcut.core.model.EventType.APPROVAL_SHOWN
import com.onelastcut.core.model.EventType.APPROVED
import com.onelastcut.core.model.EventType.BOARD_COMPUTED
import com.onelastcut.core.model.EventType.CONSENT_TICKED
import com.onelastcut.core.model.EventType.FLAW_ADDED
import com.onelastcut.core.model.EventType.MANUAL_INTAKE
import com.onelastcut.core.model.EventType.MARKING_PROGRESSED
import com.onelastcut.core.model.EventType.OPTION_CHOSEN
import com.onelastcut.core.model.EventType.ORDER_ENTERED
import com.onelastcut.core.model.EventType.ORDER_IMPORTED
import com.onelastcut.core.model.EventType.REFUSED
import com.onelastcut.core.model.LogEntry
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.Payload
import com.onelastcut.orders.openOrderStore
import com.onelastcut.vision.capture.CameraJpeg
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class StudioStoreTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob())
    private val legacy = File(app.noBackupFilesDir, "tape-orders")
    private val stores = mutableMapOf<LiveOrders, StudioStore>()
    private val input = TapeInput("1800", "1300", sampleSizeM, "6")

    @After
    fun close() = scope.cancel()

    /** A new process: nothing carries over but what is on disk. */
    private fun studio(): LiveOrders {
        val store = StudioStore.open(app, scope)
        return unhurriedOrders(app, store).also {
            stores[it] = store
            it.settle()
        }
    }

    private fun LiveOrders.settle() {
        val deadline = System.nanoTime() + 60_000_000_000
        shadowOf(Looper.getMainLooper()).idle()
        while (busy) {
            check(System.nanoTime() < deadline) { "The order never settled" }
            Thread.sleep(5)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun LiveOrders.run(act: LiveOrders.() -> Unit): LiveOrders {
        act()
        settle()
        assertNull(error)
        return this
    }

    private fun LiveOrders.taped(name: String = "Blue silk", size: TapeInput = input) = run { create(name, true) }
        .run { cloth(size.copy(values = emptyMap(), alternate = "")) }.run { plan(size) }

    private fun LiveOrders.marking() = taped().run { choose(0) }.run { respond(true) }.run { confirm() }

    private fun reopened(): LiveOrders {
        val model = studio()
        assertNull(model.error)
        return model.run { open(orders.single()) }
    }

    private fun events(id: String) = runBlocking {
        openOrderStore(app, { null }, { "" }).use { assertNotNull(it.history(OrderId(id))) }
    }

    private fun types(id: String): List<EventType> = events(id).map { it.event.type }

    // The record holds measurements, not keystrokes, so 5½ comes back as 5.5.
    private fun TapeInput.rounded() = copy(values = values.mapValues { quarterInput(it.value)?.text.orEmpty() })

    /** Waits for the write itself, through the log that makes it. The timeout only stops a hang if none comes. */
    private fun LiveOrders.logged(id: String, count: Int) = runBlocking {
        val log = stores.getValue(this@logged).runLog
        withTimeout(60_000) {
            log.forOrder(OrderId(id)).map { all -> all.filterNot { it is LogEntry.StageTimes } }
                .first { it.size >= count }
        }.map { it as LogEntry.ClothSize }
    }

    private fun photo(): CameraJpeg {
        val image = Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        val out = ByteArrayOutputStream()
        image.compress(Bitmap.CompressFormat.JPEG, 95, out)
        return CameraJpeg::class.java.constructors.single()
            .newInstance(out.toByteArray(), image.width, image.height, 0, 0L) as CameraJpeg
    }

    @Test
    fun `a taped order is written as chained events from consent to the last mark`() {
        val model = studio().marking()
        val id = assertNotNull(model.active).id
        model.run { advance(1) }
        val planned =
            listOf(CONSENT_TICKED, MANUAL_INTAKE, ORDER_ENTERED, BOARD_COMPUTED, OPTION_CHOSEN, APPROVAL_SHOWN)
        assertEquals(planned + APPROVED + MARKING_PROGRESSED + MARKING_PROGRESSED, types(id))
        // Progress counts the tape guide's steps, far fewer than the outline's vertices.
        val total = assertNotNull(markingStepCount(model.active!!))
        assertTrue(total < model.layouts.getValue(0).sumOf { it.outline.vertices.size })
        repeat(total - 2) { model.run { advance(1) } }
        assertEquals(LiveStep.MARK to total - 1, model.active?.let { it.step to it.point })
        model.run { advance(1) }
        assertEquals(LiveStep.DONE, model.active?.step)
        val marks = events(id).mapNotNull { it.payload as? Payload.MarkingProgressed }
        assertEquals((0 until total).toList() + (total - 1), marks.map { it.step })
        assertEquals(listOf(marks.last()), marks.filter { it.finished })
        assertFalse(legacy.resolve(id).resolve("order.json").exists())
        assertEquals(LiveStep.DONE, reopened().active?.step)
    }

    @Test
    fun `the studio is rebuilt at each step after the process dies`() {
        fun same(model: LiveOrders, step: LiveStep) {
            val was = assertNotNull(model.active)
            val now = assertNotNull(reopened().active)
            assertEquals(step, now.step)
            assertEquals(listOf(was.id, was.reference), listOf(now.id, now.reference))
            assertEquals(listOf(was.created, was.consentAt), listOf(now.created, now.consentAt))
            assertEquals(was.input.rounded(), now.input.rounded())
            assertEquals(was.selection, now.selection)
            assertEquals(was.approved, now.approved)
            assertEquals(was.options.map { it.fit?.layout }, now.options.map { it.fit?.layout })
            assertTrue(now.hasSource)
        }
        val model = studio().run { create("Blue silk", true) }
        same(model, LiveStep.CLOTH)
        model.run { cloth(TapeInput("1800", "1300")) }
        same(model, LiveStep.SIZE)
        model.run { plan(input) }
        same(model, LiveStep.LAYOUT)
        model.run { choose(1) }
        same(model, LiveStep.CUSTOMER)
        model.run { respond(true) }
        same(model, LiveStep.CHECK)
        val approved = assertNotNull(model.active)
        val shapes = model.layouts.getValue(1)
        val restored = assertNotNull(reopened().active)
        assertEquals(studioReceipt(approved, shapes)?.code, studioReceipt(restored, shapes)?.code)
    }

    @Test
    fun `an interrupted marking keeps its place and needs a fresh check`() {
        val model = studio().marking().run { advance(1) }.run { advance(1) }
        assertEquals(LiveStep.MARK, model.active?.step)
        val again = reopened()
        assertEquals(LiveStep.CHECK, again.active?.step)
        assertEquals(2, again.active?.point)
        again.run { confirm() }
        assertEquals(LiveStep.MARK, again.active?.step)
        val starts = events(again.active!!.id).mapNotNull { it.payload as? Payload.MarkingProgressed }
        assertEquals(listOf(0, 1, 2, 2), starts.map { it.step })
    }

    @Test
    fun `typed input that was not confirmed comes back`() {
        val typed = input.copy(alternate = "5½")
        studio().run { create("A", true) }.run { cloth(TapeInput("1800", "1300")) }.run { update(typed) }.run { home() }
        val again = reopened()
        assertEquals(LiveStep.SIZE, again.active?.step)
        assertEquals(typed, again.active?.input)
    }

    @Test
    fun `a refusal is recorded only when the customer gives one`() {
        val model = studio().taped().run { choose(0) }.run { back() }
        val id = model.active!!.id
        assertEquals(LiveStep.LAYOUT, model.active?.step)
        assertFalse(REFUSED in types(id))
        assertEquals(LiveStep.LAYOUT, reopened().active?.step)
        model.run { choose(1) }.run { respond(false) }
        assertEquals(REFUSED, types(id).last())
        val again = reopened()
        assertEquals(LiveStep.LAYOUT, again.active?.step)
        assertNull(again.active?.selection)
        again.run { choose(0) }.run { respond(true) }
        assertEquals(APPROVED, types(id).last())
    }

    @Test
    fun `changing the cloth after approval asks for a new approval even if the app dies first`() {
        val model = studio().taped().run { choose(0) }.run { respond(true) }.run { edit() }
        val id = model.active!!.id
        val restarted = reopened()
        assertEquals(LiveStep.CLOTH, restarted.active?.step)
        assertNull(restarted.active?.approved)
        restarted.run { cloth(input.copy(length = "1900")) }
        assertNull(reopened().active?.approved)
        restarted.run { plan(input.copy(length = "1900")) }
        assertEquals(LiveStep.LAYOUT, restarted.active?.step)
        restarted.run { confirm() }
        assertFalse(MARKING_PROGRESSED in types(id))
        restarted.run { choose(0) }.run { respond(true) }.run { confirm() }
        val written = types(id)
        assertEquals(2, written.count { it == APPROVED })
        assertEquals(MARKING_PROGRESSED, written.last())
        val sizes = events(id).mapNotNull { it.payload as? Payload.ManualIntake }.map { it.length.value }
        assertEquals(listOf(1_800_000L, 1_900_000L), sizes)
    }

    @Test
    fun `planning again with other sizes is a new revision and an unusable area is a flaw`() {
        val damaged = input.copy(flaw = FlawBox("0", "200", "0", "1300"))
        val model = studio().taped(size = damaged).run { back() }
        assertEquals(LiveStep.SIZE, model.active?.step)
        model.run { plan(damaged.copy(alternate = "5")) }
        val history = events(model.active!!.id)
        assertEquals(FLAW_ADDED, history[2].event.type)
        assertEquals(listOf(1, 2), history.mapNotNull { it.payload as? Payload.OrderEntered }.map { it.revision })
        val again = assertNotNull(reopened().active)
        assertEquals("5", again.input.alternate)
        assertEquals(damaged.flaw, again.input.flaw)
    }

    @Test
    fun `a photo that gives no size is logged, and the tape size keeps the photo`() {
        val model = studio().run { create("A", false) }.run { capture(photo()) }
        val id = model.active!!.id
        assertEquals(LiveStep.CLOTH, reopened().active?.step)
        val refusal = model.logged(id, 1).single()
        assertEquals(ClothSizeOutcome.REFUSED, refusal.outcome)
        assertEquals(model.active?.scan?.message, refusal.cause)
        model.run { cloth(TapeInput("1800", "1300")) }
        assertEquals(ClothSizeSource.TAPE, model.logged(id, 2).last().source)
        val intake = events(id).last()
        assertEquals(setOf("cloth", "still", "scan"), intake.event.refs.keys)
        assertEquals(ClothSizeSource.TAPE, assertIs<Payload.ManualIntake>(intake.payload).source)
        val again = assertNotNull(reopened().active)
        assertEquals(model.active?.photo, again.photo)
        assertEquals(model.active?.scan, again.scan)
    }

    @Test
    fun `choosing the tape at the camera is logged as a fallback`() {
        val model = studio().run { create("A", false) }.run { switchToTape() }
        val entry = model.logged(model.active!!.id, 1).single()
        assertEquals(ClothSizeOutcome.SWITCHED_TO_TAPE, entry.outcome)
        assertEquals(ClothSizeSource.TAPE, entry.source)
        val again = assertNotNull(reopened().active)
        assertTrue(again.tapeOnly && again.hasSource)
    }

    @Test
    fun `an edited stored payload is noticed on opening and the order is not continued`() {
        val model = studio().marking()
        val id = model.active!!.id
        tamper("UPDATE store_event SET payload = CAST(REPLACE(CAST(payload AS TEXT), '1300000', '1400000') AS BLOB)")
        val again = studio()
        again.open(again.orders.single())
        again.settle()
        assertEquals(R.string.studio_chain_broken, again.error)
        assertNull(again.active)
        again.run { delete(orders.single { it.id == id }) }
        assertEquals(emptyList(), studio().orders)
    }

    @Test
    fun `an order whose record cannot be rebuilt is listed as unreadable and can be deleted`() {
        studio().taped()
        tamper("UPDATE store_event SET payload = CAST('{}' AS BLOB) WHERE seq = 1")
        val again = studio()
        assertEquals(R.string.live_missing, again.error)
        assertEquals(emptyList(), again.orders)
        assertEquals("Blue silk", again.unreadable.single().reference)
        again.run { delete(unreadable.single()) }
        val clean = studio()
        assertNull(clean.error)
        assertEquals(emptyList(), clean.unreadable)
    }

    @Test
    fun `deleting one order takes its rows, files and log entries, and deleting all takes the rest`() {
        val model = studio().run { create("A", false) }.run { capture(photo()) }
        val first = model.active!!.id
        model.logged(first, 1)
        model.run { home() }.taped("B").run { home() }
        val second = model.orders.first { it.id != first }.id
        val blobs = File(app.filesDir, "orders")
        model.run { delete(orders.single { it.id == first }) }
        assertFalse(legacy.resolve(first).exists())
        assertFalse(blobs.resolve(first).exists())
        assertEquals(listOf(second), studio().orders.map { it.id })
        val log = stores.getValue(model).runLog
        assertEquals(emptyList(), runBlocking { log.forOrder(OrderId(first)).first() })
        assertEquals(1, model.logged(second, 1).size)
        model.run { deleteAll() }
        assertFalse(blobs.exists())
        assertFalse(legacy.exists())
        assertEquals(emptyList(), runBlocking { log.forOrder(OrderId(second)).first() })
        assertEquals(emptyList(), studio().orders)
    }

    private fun old(step: LiveStep, change: LiveTicket.() -> LiveTicket = { this }): LiveTicket {
        val planned = LiveTicket(
            "Old", tapeOnly = true, consentAt = 5, created = 4, input = input, step = LiveStep.LAYOUT,
            options = runBlocking { solveUnhurried(input) },
        )
        val ticket = when {
            step < LiveStep.LAYOUT -> planned.revise(step)
            step == LiveStep.LAYOUT -> planned
            else -> planned.copy(step = step, selection = 1, approved = 6, point = 3)
        }.change()
        TicketFiles(legacy).save(ticket)
        return ticket
    }

    @Test
    fun `orders saved before the store are imported once and an old approval is asked for again`() {
        val typed = old(LiveStep.SIZE)
        val marking = old(LiveStep.MARK)
        val finished = old(LiveStep.DONE)
        val raw = legacy.resolve("${marking.id}/order.json").readBytes()
        val model = studio()
        assertNull(model.error)
        assertEquals(1, model.approvalsToRepeat)
        val tickets = model.orders.associateBy { it.id }
        assertEquals(setOf(typed.id, marking.id, finished.id), tickets.keys)
        assertEquals(typed, tickets[typed.id])
        assertEquals(finished, tickets[finished.id])
        val moved = tickets.getValue(marking.id)
        assertEquals(LiveStep.LAYOUT, moved.step)
        assertNull(moved.approved)
        assertEquals(listOf(4L, 5L), listOf(moved.created, moved.consentAt))
        val expected = listOf(ORDER_IMPORTED, MANUAL_INTAKE, ORDER_ENTERED, BOARD_COMPUTED)
        assertEquals(expected, types(marking.id))
        val opening = events(marking.id).first()
        val claim = assertIs<Payload.OrderImported>(opening.payload)
        assertEquals(6, claim.approvedMs)
        assertTrue(claim.layoutsKept)
        val stored = File(app.filesDir, "orders/${marking.id}/blobs/${opening.event.refs.getValue("imported").hex}")
        assertContentEquals(raw, stored.readBytes())
        assertEquals(emptyList(), TicketFiles(legacy).savedIds())
        model.run { open(moved) }.run { choose(1) }.run { respond(true) }.run { confirm() }
        val again = studio()
        assertEquals(0, again.approvalsToRepeat)
        assertEquals(3, again.orders.size)
        assertEquals(expected + OPTION_CHOSEN + APPROVAL_SHOWN + APPROVED + MARKING_PROGRESSED, types(marking.id))
        again.run { open(orders.single { it.id == finished.id }) }
        assertEquals(LiveStep.DONE, again.active?.step)
    }

    @Test
    fun `an import interrupted part way carries on without a second copy`() {
        val ticket = old(LiveStep.LAYOUT)
        val file = legacy.resolve("${ticket.id}/order.json")
        val raw = file.readBytes()
        studio()
        val complete = types(ticket.id)
        // What a crash after the second event leaves: a shorter chain and the file still there.
        tamper(
            "DELETE FROM store_event WHERE seq > 1",
            "UPDATE store_order SET headSeq = 1, state = 'READ', " +
                "headHash = (SELECT eventHash FROM store_event WHERE seq = 1)",
        )
        file.writeBytes(raw)
        val again = studio()
        assertNull(again.error)
        assertEquals(LiveStep.LAYOUT, again.orders.single().step)
        assertEquals(complete, types(ticket.id))
        assertFalse(file.exists())
    }

    @Test
    fun `a saved order that cannot be imported keeps its file and is shown`() {
        val damaged = old(LiveStep.LAYOUT)
        val file = legacy.resolve("${damaged.id}/order.json").apply { writeText("{") }
        val photoGone = old(LiveStep.CLOTH) { copy(tapeOnly = false, photo = OrderPhoto("gone.jpg", 0, "0")) }
        val good = old(LiveStep.LAYOUT)
        repeat(2) {
            val model = studio()
            assertEquals(R.string.live_missing, model.error)
            assertEquals(listOf(good.id), model.orders.map { it.id })
            assertEquals(setOf(damaged.id, photoGone.id), model.unreadable.map { it.id }.toSet())
            assertEquals("{", file.readText())
        }
        assertTrue(legacy.resolve("${photoGone.id}/order.json").exists())
    }

    // Dropping and restoring the guards stands in for someone editing the file directly.
    private fun tamper(vararg sql: String) {
        val file = app.getDatabasePath("olc-orders.db").path
        SQLiteDatabase.openDatabase(file, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            val guards = db.rawQuery("SELECT name, sql FROM sqlite_master WHERE type = 'trigger'", null).use {
                buildMap { while (it.moveToNext()) put(it.getString(0), it.getString(1)) }
            }
            for (name in guards.keys) db.execSQL("DROP TRIGGER $name")
            for (statement in sql) db.execSQL(statement)
            for (guard in guards.values) db.execSQL(guard)
        }
    }
}
