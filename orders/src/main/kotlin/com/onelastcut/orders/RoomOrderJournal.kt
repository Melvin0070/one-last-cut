package com.onelastcut.orders

import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteException
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.Insert
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.Transaction
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.Sha256
import java.io.File

internal data class JournalHead(val seq: Int, val hash: Sha256)

/** Opaque bytes and declared metadata, not a decoded event or proof of authenticity. */
internal data class JournalEvent(
    val head: JournalHead,
    val previous: Sha256,
    val body: ByteArray,
    val payload: ByteArray,
    val signature: ByteArray? = null,
) {
    fun detached(): JournalEvent = copy(
        body = body.copyOf(), payload = payload.copyOf(), signature = signature?.copyOf(),
    )
}

internal enum class JournalWrite { Stored, Stale, Invalid, Damaged, Unavailable }

internal sealed interface JournalRead {
    /** Still requires verification against the applicable audit and document records, then semantic replay. */
    class Candidate(val orderId: OrderId, val head: JournalHead, events: List<JournalEvent>) : JournalRead {
        private val snapshot = events.map(JournalEvent::detached)
        val events: List<JournalEvent> get() = snapshot.map(JournalEvent::detached)
    }

    data object Missing : JournalRead
    data object Invalid : JournalRead
    data object Damaged : JournalRead
    data object Unavailable : JournalRead
}

/** Prototype only. No app wiring, automatic repair, destructive migration, or resume decision. */
internal fun openOrderJournal(file: File): RoomOrderJournal = RoomOrderJournal(
    Room.databaseBuilder<OrderJournalDatabase>(file.absolutePath).addCallback(OrderJournalSchema).build(),
)

internal class RoomOrderJournal(private val database: OrderJournalDatabase) : AutoCloseable {
    private val dao = database.journal()

    /** The caller must stabilize input bytes for the call. Null expected head means create, not overwrite. */
    suspend fun appendCandidate(orderId: OrderId, expected: JournalHead?, event: JournalEvent): JournalWrite {
        if (orderId.value.isBlank() || (expected != null && !expected.isValid()) || !event.follows(expected)) {
            return JournalWrite.Invalid
        }
        val row = JournalEventRow(
            orderId.value, event.head.seq.toLong(), event.head.hash.hex, event.previous.hex,
            event.body.copyOf(), event.payload.copyOf(), event.signature?.copyOf(),
        )
        return try {
            dao.admit(row, expected)
        } catch (_: SQLiteDatabaseCorruptException) {
            JournalWrite.Damaged
        } catch (_: SQLiteException) {
            JournalWrite.Unavailable
        }
    }

    suspend fun readCandidate(orderId: OrderId): JournalRead {
        if (orderId.value.isBlank()) return JournalRead.Invalid
        return try {
            dao.read(orderId.value)
        } catch (_: SQLiteDatabaseCorruptException) {
            JournalRead.Damaged
        } catch (_: SQLiteException) {
            JournalRead.Unavailable
        }
    }

    override fun close() = database.close()
}

@Entity(tableName = "journal_head")
internal data class JournalHeadRow(@PrimaryKey val orderId: String, val seq: Long, val hash: String) {
    fun head(): JournalHead? = journalHead(seq, hash)
}

@Entity(tableName = "journal_event", primaryKeys = ["orderId", "seq"])
internal data class JournalEventRow(
    val orderId: String,
    val seq: Long,
    val hash: String,
    val previous: String,
    val body: ByteArray,
    val payload: ByteArray,
    val signature: ByteArray?,
) {
    fun event(): JournalEvent? = journalHead(seq, hash)?.let {
        JournalEvent(it, Sha256(previous), body, payload, signature)
    }
}

@Dao
internal interface OrderJournalDao {
    // Preserve malformed rows as damaged evidence instead of filtering them out or coercing them to genesis.
    @Query(
        "SELECT orderId, CASE WHEN typeof(seq) = 'integer' THEN seq ELSE -1 END AS seq, hash " +
            "FROM journal_head WHERE orderId = :id",
    )
    suspend fun head(id: String): JournalHeadRow?

    @Query(
        """
        SELECT orderId, CASE WHEN typeof(seq) = 'integer' THEN seq ELSE -1 END AS seq,
            hash, previous, body, payload, signature
        FROM journal_event WHERE orderId = :id ORDER BY journal_event.seq
        """,
    )
    suspend fun eventRows(id: String): List<JournalEventRow>

    @Insert
    suspend fun insertHead(row: JournalHeadRow)

    @Query("UPDATE journal_head SET seq = :seq, hash = :hash WHERE orderId = :id")
    suspend fun advanceHead(id: String, seq: Long, hash: String)

    @Insert
    suspend fun insertEvent(row: JournalEventRow)

    @Query("DELETE FROM journal_head WHERE orderId = :id")
    suspend fun deleteHead(id: String)

    @Query("DELETE FROM journal_event WHERE orderId = :id")
    suspend fun deleteEvents(id: String)

    @Query("DELETE FROM journal_head")
    suspend fun deleteHeads()

    @Query("DELETE FROM journal_event")
    suspend fun deleteAllEvents()

    @Transaction
    suspend fun deleteOrder(id: String) {
        deleteEvents(id)
        deleteHead(id)
    }

    @Transaction
    suspend fun deleteAll() {
        deleteAllEvents()
        deleteHeads()
    }

    @Transaction
    suspend fun admit(row: JournalEventRow, expected: JournalHead?): JournalWrite {
        val storedHead = head(row.orderId)
        val current = storedHead?.head()
        if (storedHead != null && current == null) return JournalWrite.Damaged
        val events = eventRows(row.orderId).map { it.event() ?: return JournalWrite.Damaged }
        if (!matchesHead(current, events)) return JournalWrite.Damaged
        if (current != expected) return JournalWrite.Stale
        if (current == null) {
            insertHead(JournalHeadRow(row.orderId, row.seq, row.hash))
        } else {
            advanceHead(row.orderId, row.seq, row.hash)
        }
        insertEvent(row)
        return JournalWrite.Stored
    }

    @Transaction
    suspend fun read(id: String): JournalRead {
        val storedHead = head(id)
        val current = storedHead?.head()
        if (storedHead != null && current == null) return JournalRead.Damaged
        val events = eventRows(id).map { it.event() ?: return JournalRead.Damaged }
        if (!matchesHead(current, events)) return JournalRead.Damaged
        if (current == null) return JournalRead.Missing
        return JournalRead.Candidate(OrderId(id), current, events)
    }
}

private val hashShape = Regex("[0-9a-f]{64}")
private val genesisPrevious = Sha256("0".repeat(64))

private fun JournalHead.isValid(): Boolean = seq >= 0 && hashShape.matches(hash.hex)

private fun JournalEvent.follows(prior: JournalHead?): Boolean =
    head.isValid() && head.seq.toLong() == (prior?.seq?.toLong() ?: -1L) + 1L &&
        previous == (prior?.hash ?: genesisPrevious) && body.isNotEmpty() && payload.isNotEmpty() &&
        (signature == null || signature.isNotEmpty())

private fun journalHead(seq: Long, hash: String): JournalHead? =
    if (seq in 0..Int.MAX_VALUE.toLong()) JournalHead(seq.toInt(), Sha256(hash)) else null

private fun matchesHead(head: JournalHead?, events: List<JournalEvent>): Boolean {
    if (events.isEmpty()) return head == null
    if (head == null) return false
    var prior: JournalHead? = null
    for (event in events) {
        if (!event.follows(prior)) return false
        prior = event.head
    }
    return head == prior
}

@Database(entities = [JournalHeadRow::class, JournalEventRow::class], version = 1)
internal abstract class OrderJournalDatabase : RoomDatabase() {
    abstract fun journal(): OrderJournalDao
}

internal object OrderJournalSchema : RoomDatabase.Callback() {
    private val guards = mapOf(
        "journal_event_no_update" to """
            CREATE TRIGGER journal_event_no_update BEFORE UPDATE ON journal_event
            BEGIN SELECT RAISE(ABORT, 'immutable journal event'); END
        """.trimIndent(),
        "journal_event_no_replace" to """
            CREATE TRIGGER journal_event_no_replace BEFORE INSERT ON journal_event
            WHEN EXISTS (SELECT 1 FROM journal_event WHERE orderId = NEW.orderId AND seq = NEW.seq)
            BEGIN SELECT RAISE(ABORT, 'immutable journal event'); END
        """.trimIndent(),
    )

    override suspend fun onCreate(connection: SQLiteConnection) {
        guards.values.forEach(connection::execSQL)
    }

    override suspend fun onOpen(connection: SQLiteConnection) {
        // Room's schema identity does not include callback DDL.
        connection.prepare("SELECT sql FROM sqlite_master WHERE tbl_name = 'journal_event' AND name = ?").use { query ->
            for ((name, sql) in guards) {
                query.bindText(1, name)
                if (!query.step() || query.getText(0) != sql) {
                    throw SQLiteDatabaseCorruptException("Order journal write guard is missing or changed")
                }
                query.reset()
            }
        }
    }
}
