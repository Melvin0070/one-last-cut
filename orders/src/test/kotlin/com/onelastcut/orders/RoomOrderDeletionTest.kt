@file:Suppress("DEPRECATION")

package com.onelastcut.orders

import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import androidx.room3.Room
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.Sha256
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class RoomOrderDeletionTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val first = OrderId("order-one")
    private val other = OrderId("order-two")

    @Test
    fun `delete one removes every owned row and file and preserves other orders and guards`() = runBlocking {
        fixture().use { fixture ->
            fixture.seed(first)
            fixture.seed(other)
            fixture.logs.log().insert(RunLogRow(orderId = null, timestampMs = 1, payload = "session"))
            val otherFile = fixture.blob(other)
            fixture.remove(first)
            fixture.assertRows(first, 0)
            fixture.assertRows(other, 1)
            assertEquals(2, fixture.count(fixture.logFile, "run_log_entry"))
            fixture.assertFilesGone(first)
            assertTrue(otherFile.isFile)
            SQLiteDatabase.openDatabase(fixture.journalFile.path, null, SQLiteDatabase.OPEN_READWRITE).use { sqlite ->
                assertFailsWith<SQLiteConstraintException> {
                    sqlite.execSQL("UPDATE journal_event SET payload = X'00' WHERE orderId = ?", arrayOf(other.value))
                }
            }
            assertEquals("Deleted", fixture.remove(first)?.javaClass?.simpleName)
        }
    }

    @Test
    fun `delete all removes orphan rows directories and session log without touching unrelated files`() = runBlocking {
        fixture().use { fixture ->
            fixture.seed(first)
            fixture.seed(other)
            fixture.logs.log().insert(RunLogRow(orderId = null, timestampMs = 1, payload = "session"))
            fixture.logs.log().insert(RunLogRow(orderId = "orphan", timestampMs = 1, payload = "orphan"))
            val orphan = File(fixture.files, "orders/orphan/tmp/interrupted.part").apply {
                parentFile!!.mkdirs()
                writeText("uncommitted")
            }
            val keep = File(fixture.files, "profiles/survey.json").apply {
                parentFile!!.mkdirs()
                writeText("survey")
            }
            fixture.remove(null)
            for (table in listOf("journal_head", "journal_event")) {
                assertEquals(0, fixture.count(fixture.journalFile, table))
            }
            assertEquals(0, fixture.count(fixture.logFile, "run_log_entry"))
            fixture.assertFilesGone(first)
            fixture.assertFilesGone(other)
            assertFalse(orphan.exists())
            assertEquals("survey", keep.readText())
            assertEquals("Deleted", fixture.remove(null)?.javaClass?.simpleName)
        }
    }

    @Test
    fun `file delete failure reports partial failure and retry cleans remaining files`() = runBlocking {
        fixture().use { fixture ->
            fixture.seed(first)
            val failure = IOException("simulated delete failure")
            val result = fixture.remove(first) { throw failure }
            assertEquals("Failed", result?.javaClass?.simpleName)
            assertEquals(failure, result?.javaClass?.getMethod("getCause")?.invoke(result))
            fixture.assertRows(first, 0)
            assertTrue(fixture.blob(first).isFile)
            assertEquals("Deleted", fixture.remove(first)?.javaClass?.simpleName)
            fixture.assertFilesGone(first)
        }
    }

    @Test
    fun `database failure reports failed and leaves files for retry`() = runBlocking {
        fixture().use { fixture ->
            fixture.seed(first)
            SQLiteDatabase.openDatabase(fixture.journalFile.path, null, SQLiteDatabase.OPEN_READWRITE).use { sqlite ->
                sqlite.execSQL(
                    "CREATE TRIGGER reject_delete BEFORE DELETE ON journal_head " +
                        "BEGIN SELECT RAISE(ABORT, 'test'); END",
                )
            }
            assertEquals("Failed", fixture.remove(first)?.javaClass?.simpleName)
            fixture.assertRows(first, 1)
            assertTrue(fixture.blob(first).isFile)
        }
    }

    @Test
    fun `unsafe raw ids only remove encoded directory and symlinks never delete outside data`() = runBlocking {
        fixture().use { fixture ->
            val unsafe = OrderId("../profiles")
            fixture.seed(unsafe, raw = false)
            val keep = File(fixture.files, "profiles/keep").apply {
                parentFile!!.mkdirs()
                writeText("keep")
            }
            assertEquals("Deleted", fixture.remove(unsafe)?.javaClass?.simpleName)
            fixture.assertRows(unsafe, 0)
            assertFalse(File(fixture.files, "orders/${encoded(unsafe)}").exists())
            assertEquals("keep", keep.readText())
            fixture.seed(first)
            Files.createSymbolicLink(
                File(fixture.files, "orders/${first.value}/outside").toPath(), keep.parentFile!!.toPath(),
            )
            assertEquals("Deleted", fixture.remove(first)?.javaClass?.simpleName)
            assertEquals("keep", keep.readText())
        }
    }

    private fun fixture() = Fixture(temporary.newFolder())

    private inner class Fixture(root: File) : AutoCloseable {
        val journalFile = File(root, "journal.db")
        val logFile = File(root, "run-log.db")
        val files = File(root, "files").apply { mkdir() }
        val cache = File(root, "cache").apply { mkdir() }
        private val journal = Room.databaseBuilder<OrderJournalDatabase>(journalFile.path)
            .addCallback(OrderJournalSchema).build()
        val logs = Room.databaseBuilder<RunLogDatabase>(logFile.path).build()

        suspend fun seed(id: OrderId, raw: Boolean = true) {
            assertEquals(
                JournalWrite.Stored,
                RoomOrderJournal(journal).appendCandidate(
                    id, null,
                    JournalEvent(
                        JournalHead(0, Sha256("1".repeat(64))), Sha256("0".repeat(64)), byteArrayOf(1), byteArrayOf(2),
                    ),
                ),
            )
            logs.log().insert(RunLogRow(orderId = id.value, timestampMs = 1, payload = "private"))
            val names = if (raw) listOf(id.value, encoded(id)) else listOf(encoded(id))
            for (name in names) {
                for (relative in listOf("blobs/hash.json", "tmp/hash.part", "still-capture.jpg")) {
                    File(files, "orders/$name/$relative").apply {
                        parentFile!!.mkdirs()
                        writeText("private")
                    }
                }
                File(cache, "previews/$name/hash.jpg").apply {
                    parentFile!!.mkdirs()
                    writeText("preview")
                }
            }
        }

        fun blob(id: OrderId) = File(files, "orders/${encoded(id)}/blobs/hash.json")

        fun assertFilesGone(id: OrderId) {
            for (name in listOf(id.value, encoded(id))) {
                assertFalse(File(files, "orders/$name").exists())
                assertFalse(File(cache, "previews/$name").exists())
            }
        }

        fun assertRows(id: OrderId, expected: Int) {
            assertEquals(expected, count(journalFile, "journal_head", "orderId", id.value))
            assertEquals(expected, count(journalFile, "journal_event", "orderId", id.value))
            assertEquals(expected, count(logFile, "run_log_entry", "order_id", id.value))
        }

        fun count(file: File, table: String, column: String? = null, id: String? = null): Int =
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { sqlite ->
                val where = column?.let { " WHERE $it = ?" } ?: ""
                sqlite.rawQuery("SELECT COUNT(*) FROM $table$where", id?.let { arrayOf(it) }).use { rows ->
                    check(rows.moveToFirst())
                    rows.getInt(0)
                }
            }

        // Until deletion exists, the executable baseline leaves the existing writers' data untouched.
        suspend fun remove(id: OrderId?, delete: (Path) -> Unit = { Files.delete(it) }): Any? {
            val type = try {
                Class.forName("com.onelastcut.orders.RoomOrderDeletion")
            } catch (_: ClassNotFoundException) {
                return null
            }
            val instance = type.constructors.single().newInstance(journal, logs, files, cache, delete)
            val method = type.methods.single { it.name.startsWith(if (id == null) "deleteAll" else "deleteOrder") }
            return suspendCoroutineUninterceptedOrReturn { continuation ->
                if (id == null) method.invoke(instance, continuation) else method.invoke(instance, id.value, continuation)
            }
        }

        override fun close() {
            journal.close()
            logs.close()
        }
    }

    private fun encoded(id: OrderId): String = id.value.map { it.code.toHexString().takeLast(4) }
        .joinToString(separator = "", prefix = "id-")
}
