package com.onelastcut.app

import com.onelastcut.core.model.EventDraft
import com.onelastcut.core.model.EventType
import com.onelastcut.core.model.Payload
import com.onelastcut.core.model.fakes.FakeOrderStore
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

class OrdersTimelineTest {
    private val filesDir = createTempDirectory().toFile()
    private val store = FakeOrderStore(filesDir)
    private val consent =
        EventDraft(EventType.CONSENT_TICKED, Instant.fromEpochMilliseconds(0), Payload.ConsentTicked(1, "en-IN", 12))

    @AfterTest
    fun deleteFiles() {
        filesDir.deleteRecursively()
    }

    // The fake camera keeps its source stills under fakes/; order documents live under the store's folder.
    private fun filesUnder() = filesDir.walk().filter {
        it.isFile && !it.startsWith(filesDir.resolve("fakes"))
    }.toList()

    private fun TestScope.timeline(): OrdersTimeline {
        val scope = kotlinx.coroutines.CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        return OrdersTimeline(store, scope)
    }

    @Test
    fun `delete one asks first and then leaves no row or file for that order only`() = runTest {
        val walkA = OrderWalk(AppGraph(filesDir, orders = store)).also { it.run { } }
        val walkB = OrderWalk(AppGraph(filesDir, orders = store)).also { it.run { } }
        val a = walkA.orderId.value!!
        val b = walkB.orderId.value!!
        assertTrue(filesUnder().any { a.value in it.path })
        val timeline = timeline()
        timeline.select(a)
        assertTrue(timeline.state.value.events.isNotEmpty())

        timeline.askDeleteOne(a)
        assertIs<DeleteRequest.One>(timeline.state.value.confirm)
        assertEquals(2, store.orders().first().size, "nothing deleted before the confirming tap")

        timeline.confirmDelete()!!.join()
        assertEquals(listOf(b), store.orders().first().map { it.id })
        assertTrue(store.timeline(a).first().isEmpty())
        assertFalse(filesUnder().any { a.value in it.path }, "no file of the deleted order remains")
        assertTrue(filesUnder().any { b.value in it.path }, "the other order is intact")
        assertNull(timeline.state.value.selected)
        assertNull(timeline.state.value.confirm)
        assertFalse(timeline.state.value.failed)
    }

    @Test
    fun `cancel keeps every order`() = runTest {
        store.open(consent)
        val timeline = timeline()
        timeline.askDeleteAll()
        timeline.cancelDelete()
        assertNull(timeline.state.value.confirm)
        assertEquals(1, store.orders().first().size)
    }

    @Test
    fun `delete all leaves no order rows and no order files`() = runTest {
        repeat(3) { OrderWalk(AppGraph(filesDir, orders = store)).run { } }
        store.open(consent)
        assertTrue(filesUnder().isNotEmpty())
        val timeline = timeline()
        timeline.askDeleteAll()
        assertEquals(DeleteRequest.All(4), timeline.state.value.confirm)

        timeline.confirmDelete()!!.join()
        assertTrue(store.orders().first().isEmpty())
        assertTrue(filesUnder().isEmpty(), "left: ${filesUnder()}")
        assertTrue(timeline.state.value.orders.isEmpty())
        timeline.askDeleteAll()
        assertNull(timeline.state.value.confirm, "nothing to confirm with no orders")
    }

    @Test
    fun `a failed delete is reported and keeps the dialog`() = runTest {
        val id = store.open(consent)
        val failing = object : com.onelastcut.core.model.OrderStore by store {
            override suspend fun delete(orderId: com.onelastcut.core.model.OrderId) = error("disk")
        }
        val scope = kotlinx.coroutines.CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        val timeline = OrdersTimeline(failing, scope)
        timeline.askDeleteOne(id)
        timeline.confirmDelete()!!.join()
        assertTrue(timeline.state.value.failed)
        assertIs<DeleteRequest.One>(timeline.state.value.confirm)
        assertFalse(timeline.state.value.deleting)
        scope.cancel()
    }
}
