package com.onelastcut.orders

import android.database.sqlite.SQLiteDatabaseCorruptException
import androidx.room3.AutoMigration
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.RoomDatabase
import androidx.room3.Transaction
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/** The projection of 06 §2.4. The events are the source; this row is what lists and heads are read from. */
@Entity(tableName = "store_order", indices = [Index(value = ["orderNo"], unique = true)])
internal data class StoreOrderRow(
    @PrimaryKey val orderId: String,
    val orderNo: Int,
    val label: String?,
    val state: String,
    val headSeq: Int,
    val headHash: String,
    val createdMs: Long,
    val updatedMs: Long,
)

@Entity(tableName = "store_event", primaryKeys = ["orderId", "seq"], indices = [Index(value = ["eventHash"])])
internal class StoreEventRow(
    val orderId: String,
    val seq: Int,
    val eventHash: String,
    val body: ByteArray,
    val payload: ByteArray,
    val signature: ByteArray?,
)

/** A document named by an order's events. `prunedMs` is set when compaction removed the file and kept the hash. */
@Entity(tableName = "store_blob", primaryKeys = ["orderId", "hash"])
internal data class StoreBlobRow(
    val orderId: String,
    val hash: String,
    val path: String,
    val createdSeq: Int,
    val prunedMs: Long?,
)

/** The per-install order counter of 06 §2.1, so a deleted order's number is never handed out again. */
@Entity(tableName = "store_counter")
internal data class StoreCounterRow(@PrimaryKey val id: Int, val lastOrderNo: Int)

/** Unsaved input for one order (06 §2.7). Never hashed, and never the source of a choice or an approval. */
@Entity(tableName = "store_draft")
internal data class StoreDraftRow(@PrimaryKey val orderId: String, val json: String, val updatedMs: Long)

/** That a deletion was carried out, with nothing that says what was deleted (06 §2.7). */
@Entity(tableName = "store_deletion")
internal data class StoreDeletionRow(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val deletedMs: Long,
    val scope: String,
    val orderNo: Int?,
    val eventCount: Int,
)

/**
 * The public half of one approval key (06 §2.2). It outlives the key, so earlier approvals still verify. `fallback` is
 * why the key is not in StrongBox, and `retiredBecause` why a later key took over.
 */
@Entity(tableName = "signing_key")
internal class SigningKeyRow(
    @PrimaryKey val kid: String,
    val alias: String,
    val spki: ByteArray,
    val securityLevel: String,
    val fallback: String?,
    val createdMs: Long,
    val retiredMs: Long?,
    val retiredBecause: String?,
)

/** A step and the order that holds it. */
internal data class EventPlace(val orderId: String, val seq: Int)

internal sealed interface Commit {
    data class Stored(val orderNo: Int) : Commit
    data object Stale : Commit
}

@Dao
internal interface OrderStoreDao {
    @Query("SELECT * FROM store_order WHERE orderId = :id")
    suspend fun order(id: String): StoreOrderRow?

    @Query("SELECT * FROM store_order ORDER BY updatedMs DESC, orderNo DESC")
    suspend fun orders(): List<StoreOrderRow>

    @Query("SELECT * FROM store_event WHERE orderId = :id ORDER BY seq")
    suspend fun events(id: String): List<StoreEventRow>

    @Query("SELECT * FROM store_blob WHERE orderId = :id")
    suspend fun blobs(id: String): List<StoreBlobRow>

    @Query("SELECT * FROM store_blob WHERE orderId = :id AND hash = :hash")
    suspend fun blob(id: String, hash: String): StoreBlobRow?

    @Query("SELECT lastOrderNo FROM store_counter WHERE id = 1")
    suspend fun lastOrderNo(): Int?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putCounter(row: StoreCounterRow)

    @Insert
    suspend fun insertOrder(row: StoreOrderRow)

    @Query(
        "UPDATE store_order SET state = :state, headSeq = :seq, headHash = :hash, updatedMs = :at " +
            "WHERE orderId = :id",
    )
    suspend fun advance(id: String, state: String, seq: Int, hash: String, at: Long)

    @Query("UPDATE store_order SET label = :label WHERE orderId = :id")
    suspend fun setLabel(id: String, label: String?): Int

    @Insert
    suspend fun insertEvent(row: StoreEventRow)

    // The same bytes may serve several events; the first row keeps its path and creating step.
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertBlobs(rows: List<StoreBlobRow>)

    @Query("UPDATE store_blob SET prunedMs = :at WHERE orderId = :id AND hash = :hash")
    suspend fun prune(id: String, hash: String, at: Long): Int

    @Query("DELETE FROM store_event WHERE orderId = :id")
    suspend fun deleteEvents(id: String)

    @Query("DELETE FROM store_blob WHERE orderId = :id")
    suspend fun deleteBlobs(id: String)

    @Query("DELETE FROM store_order WHERE orderId = :id")
    suspend fun deleteOrderRow(id: String)

    @Query("SELECT json FROM store_draft WHERE orderId = :id")
    suspend fun draft(id: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putDraft(row: StoreDraftRow)

    @Query("DELETE FROM store_draft WHERE orderId = :id")
    suspend fun deleteDraft(id: String)

    @Query("SELECT COUNT(*) FROM store_event WHERE orderId = :id")
    suspend fun eventCount(id: String): Int

    @Query("SELECT * FROM store_deletion ORDER BY id")
    suspend fun deletions(): List<StoreDeletionRow>

    @Insert
    suspend fun insertDeletion(row: StoreDeletionRow)

    @Query("SELECT orderId, seq FROM store_event WHERE eventHash = :hash")
    suspend fun eventByHash(hash: String): EventPlace?

    @Query("SELECT * FROM signing_key")
    suspend fun keys(): List<SigningKeyRow>

    @Insert
    suspend fun insertKey(row: SigningKeyRow)

    @Query("UPDATE signing_key SET retiredMs = :at, retiredBecause = :why WHERE kid = :kid")
    suspend fun retireKey(kid: String, at: Long, why: String)

    @Transaction
    suspend fun deleteOrders(orders: List<StoreOrderRow>, scope: String, at: Long) {
        for (order in orders) {
            insertDeletion(StoreDeletionRow(0, at, scope, order.orderNo, eventCount(order.orderId)))
            deleteDraft(order.orderId)
            deleteEvents(order.orderId)
            deleteBlobs(order.orderId)
            deleteOrderRow(order.orderId)
        }
    }

    /**
     * Step 4 of 06 §8 as one transaction. A null `expected` creates the order, taking the next order number. Otherwise
     * the stored head must still be `expected`, so a writer working from an old head cannot land a fork.
     */
    @Transaction
    suspend fun commit(
        order: StoreOrderRow,
        expected: Pair<Int, String>?,
        event: StoreEventRow,
        blobs: List<StoreBlobRow>,
    ): Commit {
        val current = order(order.orderId)
        val orderNo = if (expected == null) {
            if (current != null) return Commit.Stale
            val next = (lastOrderNo() ?: 0) + 1
            putCounter(StoreCounterRow(1, next))
            insertOrder(order.copy(orderNo = next))
            next
        } else {
            if (current == null || current.headSeq to current.headHash != expected) return Commit.Stale
            advance(order.orderId, order.state, order.headSeq, order.headHash, order.updatedMs)
            current.orderNo
        }
        insertBlobs(blobs)
        insertEvent(event)
        return Commit.Stored(orderNo)
    }
}

@Database(
    entities = [
        StoreOrderRow::class, StoreEventRow::class, StoreBlobRow::class, StoreCounterRow::class, StoreDraftRow::class,
        StoreDeletionRow::class, SigningKeyRow::class,
    ],
    version = 3,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3)],
)
internal abstract class OrderStoreDatabase : RoomDatabase() {
    abstract fun store(): OrderStoreDao
}

internal object OrderStoreSchema : RoomDatabase.Callback() {
    val guards = mapOf(
        "store_event_no_update" to """
            CREATE TRIGGER store_event_no_update BEFORE UPDATE ON store_event
            BEGIN SELECT RAISE(ABORT, 'immutable order event'); END
        """.trimIndent(),
        "store_event_no_replace" to """
            CREATE TRIGGER store_event_no_replace BEFORE INSERT ON store_event
            WHEN EXISTS (SELECT 1 FROM store_event WHERE orderId = NEW.orderId AND seq = NEW.seq)
            BEGIN SELECT RAISE(ABORT, 'immutable order event'); END
        """.trimIndent(),
    )

    override suspend fun onCreate(connection: SQLiteConnection) {
        guards.values.forEach(connection::execSQL)
    }

    override suspend fun onOpen(connection: SQLiteConnection) {
        // Freed pages are overwritten so a deleted order's rows do not linger in the file (06 §9).
        connection.execSQL("PRAGMA secure_delete = ON")
        // A committed step must survive power loss, not only process death (06 §8).
        connection.execSQL("PRAGMA synchronous = FULL")
        // Room's schema identity does not include callback DDL.
        connection.prepare("SELECT sql FROM sqlite_master WHERE tbl_name = 'store_event' AND name = ?").use { query ->
            for ((name, sql) in guards) {
                query.bindText(1, name)
                if (!query.step() || query.getText(0) != sql) {
                    throw SQLiteDatabaseCorruptException("Order store write guard is missing or changed")
                }
                query.reset()
            }
        }
    }
}
