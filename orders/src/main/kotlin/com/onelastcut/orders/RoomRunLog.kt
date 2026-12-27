package com.onelastcut.orders

import android.content.Context
import android.database.sqlite.SQLiteCantOpenDatabaseException
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteDatabaseLockedException
import android.database.sqlite.SQLiteDiskIOException
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteFullException
import android.database.sqlite.SQLiteReadOnlyDatabaseException
import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.Insert
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.Transaction
import com.onelastcut.core.model.LogEntry
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.RunLog
import java.io.File
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

/** No payload, identifier or exception text is sent to the app's error reporting. */
enum class RunLogWriteFailure { QUEUE_FULL, STORAGE_UNAVAILABLE }

/** A [RunLog] whose entries can die with their order. A delete waits for every entry recorded before it. */
interface DurableRunLog : RunLog {
    suspend fun delete(orderId: OrderId)
    suspend fun deleteAll()
}

/**
 * Open one log per process, owned by the supplied application scope (which must have a Job).
 * [RunLog.record] queues the entry without waiting for disk. Queued but uncommitted entries may be lost on shutdown.
 * [onWriteFailure] can run on the caller or the IO dispatcher and must be thread-safe and non-throwing.
 */
fun openRunLog(context: Context, scope: CoroutineScope, onWriteFailure: (RunLogWriteFailure) -> Unit): DurableRunLog {
    requireNotNull(scope.coroutineContext[Job]) { "The run log requires an owning scope" }
    val file = File(context.applicationContext.noBackupFilesDir, "run-log.db")
    val database = Room.databaseBuilder<RunLogDatabase>(file.absolutePath).build()
    return RoomRunLog(database.log(), scope, onWriteFailure, database::close)
}

@Entity(tableName = "run_log_entry", indices = [Index(value = ["order_id", "sequence"])])
internal data class RunLogRow(
    @PrimaryKey(autoGenerate = true) val sequence: Long = 0,
    @ColumnInfo(name = "order_id") val orderId: String?,
    @ColumnInfo(name = "ts") val timestampMs: Long,
    val payload: String,
)

@Dao
internal interface RunLogDao {
    @Insert
    suspend fun insert(row: RunLogRow)

    @Query("SELECT payload FROM run_log_entry WHERE order_id = :orderId ORDER BY sequence ASC")
    fun forOrder(orderId: String): Flow<List<String>>

    @Query("DELETE FROM run_log_entry WHERE order_id = :orderId")
    suspend fun deleteForOrder(orderId: String)

    @Query("DELETE FROM run_log_entry")
    suspend fun deleteAll()

    @Query("DELETE FROM run_log_entry WHERE order_id IS NULL AND ts < :cutoffMs")
    suspend fun pruneExpiredSessionRows(cutoffMs: Long)

    @Query(
        """
        DELETE FROM run_log_entry WHERE order_id IS NULL AND sequence IN (
            SELECT sequence FROM run_log_entry WHERE order_id IS NULL ORDER BY sequence DESC LIMIT -1 OFFSET 500
        )
        """,
    )
    suspend fun pruneExcessSessionRows()

    @Transaction
    suspend fun insertAndPrune(row: RunLogRow, cutoffMs: Long) {
        insert(row)
        pruneExpiredSessionRows(cutoffMs)
        if (row.orderId == null) pruneExcessSessionRows()
    }
}

@Database(entities = [RunLogRow::class], version = 1)
internal abstract class RunLogDatabase : RoomDatabase() {
    abstract fun log(): RunLogDao
}

internal class RoomRunLog(
    private val dao: RunLogDao,
    scope: CoroutineScope,
    private val onWriteFailure: (RunLogWriteFailure) -> Unit,
    close: () -> Unit,
) : DurableRunLog {
    private sealed interface Work {
        class Write(val entry: LogEntry) : Work
        class Delete(val orderId: OrderId?, val done: CompletableDeferred<Unit>) : Work
    }

    private val pending = Channel<Work>(capacity = 256) { (it as? Work.Delete)?.done?.cancel() }

    init {
        // A single consumer preserves the enqueue order even when the database suspends a write.
        // Enter even for a pre-cancelled owner. The empty queue suspends before any write,
        // and closing in finally keeps the owner alive until the database is closed.
        scope.launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            try {
                ensureActive()
                for (work in pending) {
                    when (work) {
                        is Work.Write -> persist(work.entry)
                        is Work.Delete -> remove(work)
                    }
                }
            } finally {
                pending.cancel()
                close()
            }
        }
    }

    override fun record(entry: LogEntry) {
        val result = pending.trySend(Work.Write(entry))
        if (result.isFailure && !result.isClosed) onWriteFailure(RunLogWriteFailure.QUEUE_FULL)
    }

    override suspend fun delete(orderId: OrderId) = request(orderId)

    override suspend fun deleteAll() = request(null)

    private suspend fun request(orderId: OrderId?) {
        val done = CompletableDeferred<Unit>()
        pending.send(Work.Delete(orderId, done))
        done.await()
    }

    private suspend fun remove(work: Work.Delete) {
        try {
            val id = work.orderId
            if (id == null) dao.deleteAll() else dao.deleteForOrder(id.value)
            work.done.complete(Unit)
        } catch (failure: SQLiteException) {
            work.done.completeExceptionally(failure)
        } catch (cancelled: CancellationException) {
            work.done.cancel(cancelled)
            throw cancelled
        }
    }

    override fun forOrder(orderId: OrderId): Flow<List<LogEntry>> = dao.forOrder(orderId.value)
        .distinctUntilChanged()
        .map { rows -> rows.map { storageJson.decodeFromString<LogEntry>(it) } }

    private suspend fun persist(entry: LogEntry) {
        val row = RunLogRow(
            orderId = entry.orderId?.value,
            timestampMs = entry.time.toEpochMilliseconds(),
            payload = storageJson.encodeToString<LogEntry>(entry),
        )
        try {
            dao.insertAndPrune(row, (Clock.System.now() - 30.days).toEpochMilliseconds())
        } catch (failure: SQLiteException) {
            when (failure) {
                is SQLiteCantOpenDatabaseException,
                is SQLiteDatabaseCorruptException,
                is SQLiteDatabaseLockedException,
                is SQLiteDiskIOException,
                is SQLiteFullException,
                is SQLiteReadOnlyDatabaseException,
                -> onWriteFailure(RunLogWriteFailure.STORAGE_UNAVAILABLE)
                else -> throw failure
            }
        }
    }
}

// Private persistence format, not the flat §11 JSONL export. Preserve model defaults as written.
private val storageJson = Json { encodeDefaults = true }
