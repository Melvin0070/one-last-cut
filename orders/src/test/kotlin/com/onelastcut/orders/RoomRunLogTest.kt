package com.onelastcut.orders

import android.database.sqlite.SQLiteDatabase
import androidx.room3.Room
import com.onelastcut.core.model.CaptureMode
import com.onelastcut.core.model.ClothSizeOutcome
import com.onelastcut.core.model.ClothSizeSource
import com.onelastcut.core.model.LogEntry
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.RepeatKind
import com.onelastcut.core.model.SessionEvent
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class RoomRunLogTest {
    @Test
    fun `owner cannot finish while close is blocked`() = runBlocking {
        val owner = SupervisorJob()
        val closeEntered = CompletableDeferred<Unit>()
        val allowClose = CountDownLatch(1)
        val database = Room.inMemoryDatabaseBuilder<RunLogDatabase>().build()
        RoomRunLog(database.log(), CoroutineScope(owner), { error("Unexpected failure: $it") }) {
            closeEntered.complete(Unit)
            check(allowClose.await(15, TimeUnit.SECONDS))
            database.close()
        }
        try {
            owner.cancel()
            withTimeout(15_000) { closeEntered.await() }
            assertFalse(owner.isCompleted)
        } finally {
            allowClose.countDown()
            withTimeout(15_000) { owner.join() }
        }
    }

    @Test
    fun `opening with an already cancelled owner closes before returning`() {
        val owner = SupervisorJob().also { it.cancel() }
        val closeCalls = AtomicInteger()
        val database = Room.inMemoryDatabaseBuilder<RunLogDatabase>().build()
        RoomRunLog(database.log(), CoroutineScope(owner), { error("Unexpected failure: $it") }) {
            database.close()
            closeCalls.incrementAndGet()
        }
        assertEquals(1, closeCalls.get())
    }

    @Test
    fun `retention removes only expired or excess unscoped rows`() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val file = File(context.noBackupFilesDir, "retention.db")
        val database = Room.databaseBuilder<RunLogDatabase>(file.absolutePath).build()
        try {
            val dao = database.log()
            dao.insert(RunLogRow(orderId = "keep", timestampMs = 0, payload = "order"))
            repeat(501) {
                dao.insert(RunLogRow(orderId = null, timestampMs = 100, payload = it.toString()))
            }
            dao.insertAndPrune(RunLogRow(orderId = null, timestampMs = 99, payload = "expired"), cutoffMs = 100)
        } finally {
            database.close()
        }
        SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { sqlite ->
            sqlite.rawQuery("SELECT payload FROM run_log_entry ORDER BY sequence", null).use { rows ->
                val payloads = buildList { while (rows.moveToNext()) add(rows.getString(0)) }
                assertEquals(listOf("order") + (1..500).map(Int::toString), payloads)
            }
        }
    }

    @Test
    fun `unopenable database reports a payload-free write failure`() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val obstruction = File(context.noBackupFilesDir, "run-log.db")
        assertTrue(obstruction.mkdir())
        val scope = SupervisorJob()
        val failure = CompletableDeferred<RunLogWriteFailure>()
        val log = openRunLog(context, CoroutineScope(scope + Dispatchers.IO)) { failure.complete(it) }
        val order = OrderId("order-one")
        val session = LogEntry.Session(Clock.System.now(), order, null, SessionEvent.START, "debug", null)
        try {
            log.record(session)
            assertEquals(RunLogWriteFailure.STORAGE_UNAVAILABLE, withTimeout(15_000) { failure.await() })
            assertTrue(obstruction.delete())
            val next = session.copy(event = SessionEvent.STOP)
            log.record(next)
            assertEquals(listOf(next), withTimeout(15_000) { log.forOrder(order).first { it.isNotEmpty() } })
        } finally {
            scope.cancelAndJoin()
        }
    }

    @Test
    fun `invalid payload is not treated as unavailable storage`() = runBlocking<Unit> {
        val context = RuntimeEnvironment.getApplication()
        val scope = SupervisorJob()
        val failure = CompletableDeferred<Throwable>()
        val handler = CoroutineExceptionHandler { _, error -> failure.complete(error) }
        val log = openRunLog(context, CoroutineScope(scope + Dispatchers.IO + handler)) {
            failure.complete(AssertionError("Unexpected storage failure: $it"))
        }
        try {
            log.record(
                LogEntry.Reading(
                    Clock.System.now(), OrderId("order-one"), null, CaptureMode.MANUAL,
                    0, 2, 1, Double.NaN, RepeatKind.NONE, null, 0.5,
                ),
            )
            assertIs<IllegalArgumentException>(withTimeout(15_000) { failure.await() })
        } finally {
            scope.cancelAndJoin()
        }
    }

    @Test
    fun `order entries keep insertion order and exact values after reopening`() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val order = OrderId("order-one")
        val other = OrderId("order-two")
        val first = LogEntry.Session(Instant.fromEpochSeconds(2, 123), order, null, SessionEvent.START, "debug", null)
        val second = LogEntry.Reading(
            Instant.fromEpochSeconds(1), order, null, CaptureMode.MANUAL, 0, 2, 1, 0.125, RepeatKind.NONE, null, 0.5,
        )
        val writes = SupervisorJob()
        val writer = openRunLog(context, CoroutineScope(writes + Dispatchers.IO)) { error("Unexpected failure: $it") }
        try {
            writer.record(first)
            writer.record(first.copy(orderId = other))
            writer.record(first.copy(orderId = null, time = Clock.System.now()))
            writer.record(second)
            writer.record(second)
            withTimeout(15_000) { writer.forOrder(order).first { it.size == 3 } }
        } finally {
            writes.cancelAndJoin()
        }
        val reads = SupervisorJob()
        val reader = openRunLog(context, CoroutineScope(reads + Dispatchers.IO)) { error("Unexpected failure: $it") }
        try {
            assertEquals(listOf(first, second, second), reader.forOrder(order).first())
            assertEquals(listOf(first.copy(orderId = other)), reader.forOrder(other).first())
            assertEquals(emptyList(), reader.forOrder(OrderId("unknown")).first())
        } finally {
            reads.cancelAndJoin()
        }
    }

    @Test
    fun `deleting an order's entries includes those still waiting to be written`() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val gone = OrderId("order-one")
        val kept = OrderId("order-two")
        val entry = LogEntry.ClothSize(
            Instant.fromEpochSeconds(1), gone, null, ClothSizeSource.PHOTO_ESTIMATE, ClothSizeOutcome.REFUSED,
            "No scale",
        )
        val scope = SupervisorJob()
        val log = openRunLog(context, CoroutineScope(scope + Dispatchers.IO)) { error("Unexpected failure: $it") }
        try {
            repeat(20) { log.record(entry) }
            log.record(entry.copy(orderId = kept))
            withTimeout(15_000) { log.delete(gone) }
            assertEquals(emptyList(), log.forOrder(gone).first())
            assertEquals(listOf(entry.copy(orderId = kept)), log.forOrder(kept).first { it.isNotEmpty() })
            withTimeout(15_000) { log.deleteAll() }
            assertEquals(emptyList(), log.forOrder(kept).first())
        } finally {
            scope.cancelAndJoin()
        }
    }
}
