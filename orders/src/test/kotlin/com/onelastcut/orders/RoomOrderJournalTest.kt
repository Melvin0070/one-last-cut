@file:Suppress("DEPRECATION")

package com.onelastcut.orders

import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.Sha256
import java.io.File
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class RoomOrderJournalTest {
    private val file get() = File(RuntimeEnvironment.getApplication().noBackupFilesDir, "journal-test.db")
    private val first = OrderId("order-one")
    private val other = OrderId("order-two")

    @Test
    fun `close reopen returns the exact committed bytes for only the requested order`() = runBlocking {
        val start = candidate(0)
        val second = candidate(1)
        val original = start.payload.copyOf()
        openOrderJournal(file).use { store ->
            assertEquals(JournalWrite.Stored, store.appendCandidate(first, null, start))
            start.payload.fill(0)
            assertEquals(JournalWrite.Stored, store.appendCandidate(first, start.head, second))
            assertEquals(JournalWrite.Stored, store.appendCandidate(other, null, candidate(0)))
        }
        assertTrue(file.isFile)
        openOrderJournal(file).use { store ->
            val reopened = assertIs<JournalRead.Candidate>(store.readCandidate(first))
            assertEquals(second.head, reopened.head)
            assertEquals(listOf(0, 1), reopened.events.map { it.head.seq })
            assertContentEquals(original, reopened.events.first().payload)
            assertContentEquals(second.body, reopened.events.last().body)
            assertContentEquals(second.payload, reopened.events.last().payload)
            assertEquals(null, reopened.events.first().signature)
            assertContentEquals(second.signature, reopened.events.last().signature)
            reopened.events.first().payload.fill(9)
            assertContentEquals(original, reopened.events.first().payload)
            assertEquals(start.head.hash, reopened.events.last().previous)
            assertEquals(1, assertIs<JournalRead.Candidate>(store.readCandidate(other)).events.size)
            assertEquals(JournalRead.Missing, store.readCandidate(OrderId("absent")))
        }
    }

    @Test
    fun `stale duplicate and malformed writes do not change the head or create another order`() = runBlocking {
        val start = candidate(0)
        val second = candidate(1)
        openOrderJournal(file).use { store ->
            assertEquals(JournalWrite.Invalid, store.appendCandidate(other, null, second))
            assertEquals(JournalWrite.Invalid, store.appendCandidate(other, null, start.copy(body = byteArrayOf())))
            assertEquals(JournalWrite.Invalid, store.appendCandidate(other, null, start.copy(previous = hash(8))))
            val invalidHead = start.copy(head = JournalHead(0, Sha256("invalid")))
            assertEquals(JournalWrite.Invalid, store.appendCandidate(other, null, invalidHead))
            assertEquals(JournalWrite.Stored, store.appendCandidate(first, null, start))
            assertEquals(JournalWrite.Stale, store.appendCandidate(first, null, start))
            val wrongHead = JournalHead(0, hash(8))
            assertEquals(JournalWrite.Stale, store.appendCandidate(first, wrongHead, candidate(1, previous = hash(8))))
            assertEquals(JournalWrite.Invalid, store.appendCandidate(first, start.head, candidate(2)))
            assertEquals(JournalWrite.Stored, store.appendCandidate(first, start.head, second))
            assertEquals(JournalWrite.Stale, store.appendCandidate(first, start.head, second))
        }
        openOrderJournal(file).use { store ->
            assertEquals(JournalRead.Missing, store.readCandidate(other))
            assertEquals(second.head, assertIs<JournalRead.Candidate>(store.readCandidate(first)).head)
        }
    }

    @Test
    fun `two writers using one observed head cannot overwrite one another`() = runBlocking {
        val start = candidate(0)
        val left = candidate(1)
        val right = candidate(1, headHash = hash(9))
        openOrderJournal(file).use { store ->
            assertEquals(JournalWrite.Stored, store.appendCandidate(first, null, start))
            val a = async { store.appendCandidate(first, start.head, left) }
            val b = async { store.appendCandidate(first, start.head, right) }
            val results = listOf(a.await(), b.await())
            assertEquals(setOf(JournalWrite.Stored, JournalWrite.Stale), results.toSet())
            val winner = if (results.first() == JournalWrite.Stored) left else right
            assertEquals(winner.head, assertIs<JournalRead.Candidate>(store.readCandidate(first)).head)
        }
    }

    @Test
    fun `lost event or orphaned rows are damaged not usable history or a missing order`() = runBlocking {
        val start = candidate(0)
        val second = candidate(1)
        openOrderJournal(file).use { store ->
            assertEquals(JournalWrite.Stored, store.appendCandidate(first, null, start))
            assertEquals(JournalWrite.Stored, store.appendCandidate(first, start.head, second))
            assertEquals(JournalWrite.Stored, store.appendCandidate(other, null, start))
        }
        sqlite {
            assertFailsWith<SQLiteConstraintException> {
                execSQL("UPDATE journal_event SET payload = X'0012' WHERE orderId = ?", arrayOf(first.value))
            }
            execSQL("DELETE FROM journal_event WHERE orderId = ? AND seq = 0", arrayOf(first.value))
            execSQL("DELETE FROM journal_head WHERE orderId = ?", arrayOf(other.value))
        }
        openOrderJournal(file).use { store ->
            assertEquals(JournalRead.Damaged, store.readCandidate(first))
            assertEquals(JournalRead.Damaged, store.readCandidate(other))
            assertEquals(JournalWrite.Damaged, store.appendCandidate(first, second.head, candidate(2)))
            assertEquals(JournalWrite.Damaged, store.appendCandidate(other, null, start))
        }
    }

    @Test
    fun `failed event insert rolls back the head write including genesis`() = runBlocking {
        val start = candidate(0)
        openOrderJournal(file).use { store ->
            assertEquals(JournalWrite.Stored, store.appendCandidate(first, null, start))
        }
        sqlite {
            execSQL(
                "CREATE TRIGGER reject_insert BEFORE INSERT ON journal_event BEGIN SELECT RAISE(ABORT, 'test'); END",
            )
        }
        openOrderJournal(file).use { store ->
            assertEquals(JournalWrite.Unavailable, store.appendCandidate(first, start.head, candidate(1)))
            assertEquals(JournalWrite.Unavailable, store.appendCandidate(other, null, start))
        }
        openOrderJournal(file).use { store ->
            assertEquals(start.head, assertIs<JournalRead.Candidate>(store.readCandidate(first)).head)
            assertEquals(JournalRead.Missing, store.readCandidate(other))
        }
    }

    @Test
    fun `metadata outside the model range is damaged instead of truncated to an existing head`() = runBlocking {
        val start = candidate(0)
        openOrderJournal(file).use { store ->
            assertEquals(JournalWrite.Stored, store.appendCandidate(first, null, start))
        }
        sqlite { execSQL("UPDATE journal_head SET seq = 4294967296 WHERE orderId = ?", arrayOf(first.value)) }
        openOrderJournal(file).use { store ->
            assertEquals(JournalRead.Damaged, store.readCandidate(first))
            assertEquals(JournalWrite.Damaged, store.appendCandidate(first, start.head, candidate(1)))
        }
    }

    @Test
    fun `real and text head sequence values cannot masquerade as genesis`() = runBlocking {
        val start = candidate(0)
        openOrderJournal(file).use { store ->
            assertEquals(JournalWrite.Stored, store.appendCandidate(first, null, start))
            assertEquals(JournalWrite.Stored, store.appendCandidate(other, null, start))
        }
        sqlite {
            execSQL("UPDATE journal_head SET seq = 0.5 WHERE orderId = ?", arrayOf(first.value))
            execSQL("UPDATE journal_head SET seq = 'oops' WHERE orderId = ?", arrayOf(other.value))
        }
        assertDamagedGenesis(first)
        assertDamagedGenesis(other)
    }

    @Test
    fun `real and text event sequence values cannot masquerade as genesis`() = runBlocking {
        val start = candidate(0)
        openOrderJournal(file).use { store ->
            assertEquals(JournalWrite.Stored, store.appendCandidate(first, null, start))
            assertEquals(JournalWrite.Stored, store.appendCandidate(other, null, start))
        }
        sqlite {
            val trigger = rawQuery(
                "SELECT sql FROM sqlite_master WHERE name = 'journal_event_no_update'", null,
            ).use { rows ->
                check(rows.moveToFirst())
                rows.getString(0)
            }
            execSQL("DROP TRIGGER journal_event_no_update")
            execSQL("UPDATE journal_event SET seq = 0.5 WHERE orderId = ?", arrayOf(first.value))
            execSQL("UPDATE journal_event SET seq = 'oops' WHERE orderId = ?", arrayOf(other.value))
            execSQL(trigger)
        }
        assertDamagedGenesis(first)
        assertDamagedGenesis(other)
    }

    private suspend fun assertDamagedGenesis(id: OrderId) {
        openOrderJournal(file).use { store ->
            assertEquals(JournalRead.Damaged, store.readCandidate(id))
            assertEquals(JournalWrite.Damaged, store.appendCandidate(id, candidate(0).head, candidate(1)))
            assertEquals(JournalWrite.Damaged, store.appendCandidate(id, null, candidate(0)))
        }
    }

    @Test
    fun `missing write guard fails closed without silently recreating it`() = runBlocking {
        val start = candidate(0)
        openOrderJournal(file).use { store ->
            assertEquals(JournalWrite.Stored, store.appendCandidate(first, null, start))
        }
        sqlite { execSQL("DROP TRIGGER journal_event_no_update") }
        openOrderJournal(file).use { store ->
            assertEquals(JournalRead.Damaged, store.readCandidate(first))
            assertEquals(JournalWrite.Damaged, store.appendCandidate(first, start.head, candidate(1)))
        }
        sqlite {
            rawQuery("SELECT COUNT(*) FROM journal_event", null).use { rows ->
                assertTrue(rows.moveToFirst())
                assertEquals(1, rows.getInt(0))
            }
        }
    }

    private fun sqlite(block: SQLiteDatabase.() -> Unit) {
        SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use(block)
    }

    // Storage fixtures, deliberately not encoded workflow events or valid audit evidence.
    private fun candidate(seq: Int, headHash: Sha256 = hash(seq + 1), previous: Sha256 = hash(seq)) = JournalEvent(
        JournalHead(seq, headHash), previous, body = byteArrayOf(0, seq.toByte(), -1), payload = byteArrayOf(1, -7),
        signature = if (seq == 0) null else byteArrayOf(-17, 0),
    )

    private fun hash(digit: Int) = Sha256(digit.toString().repeat(64))
}
