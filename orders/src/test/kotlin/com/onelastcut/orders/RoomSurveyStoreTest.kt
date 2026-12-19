@file:Suppress("DEPRECATION")

package com.onelastcut.orders

import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.SurveyId
import com.onelastcut.core.model.TagId
import com.onelastcut.core.model.Um
import java.io.File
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
class RoomSurveyStoreTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val file get() = File(context.noBackupFilesDir, SURVEY_DATABASE_FILE)

    @Test
    fun `exact records survive close reopen and duplicate ids`() = runBlocking {
        val first = survey("original", optional = true)
        val second = survey("resurvey", optional = false)
        val saved = openSurveyStore(context).use { store ->
            assertEquals(SurveyPut.Stored, store.put(first))
            assertEquals(SurveyPut.DuplicateId, store.put(first.copy(name = "must not overwrite")))
            assertEquals(SurveyPut.Stored, store.put(second))
            assertEquals(SurveyActivate.Activated, store.activate(first.id))
            assertEquals(SurveyActivate.Activated, store.activate(second.id))
            assertEquals(SurveyActivate.Missing, store.activate(SurveyId("missing")))
            assertIs<SurveyRead.Found>(store.read(first.id))
        }
        openSurveyStore(context).use { store ->
            val reopened = assertIs<SurveyRead.Found>(store.read(first.id))
            assertEquals(first, reopened.record)
            assertEquals(saved.surveyHash, reopened.surveyHash)
            assertEquals(false, reopened.active)
            assertEquals(second, assertIs<SurveyRead.Found>(store.readActive()).record)
            assertEquals(true, assertIs<SurveyRead.Found>(store.read(second.id)).active)
            assertEquals(SurveyRead.Missing, store.read(SurveyId("missing")))
        }
    }

    @Test
    fun `concurrent duplicate writes commit exactly one original`() = runBlocking {
        val first = survey("same")
        val second = first.copy(name = "other name")
        openSurveyStore(context).use { store ->
            val a = async { store.put(first) }
            val b = async { store.put(second) }
            val results = listOf(a.await(), b.await())
            assertEquals(setOf(SurveyPut.Stored, SurveyPut.DuplicateId), results.toSet())
            assertEquals(
                if (results[0] ==
                    SurveyPut.Stored
                ) {
                    first
                } else {
                    second
                },
                assertIs<SurveyRead.Found>(store.read(first.id)).record,
            )
        }
    }

    @Test
    fun `invalid evidence and storage failure never look like usable surveys`() = runBlocking {
        val valid = survey("candidate")
        openSurveyStore(context).use { store ->
            assertEquals(SurveyRead.Missing, store.readActive())
            val doc = valid.document
            listOf(
                valid.copy(id = SurveyId(" ")),
                valid.copy(name = ""),
                valid.copy(createdMs = -1),
                valid.copy(document = doc.copy(anchorPhotoHash = Sha256("not a hash"))),
                valid.copy(document = doc.copy(rms = Um(1001))),
                valid.copy(document = doc.copy(rotations = doc.rotations - TagId(0))),
                valid.copy(document = doc.copy(checkBars = doc.checkBars - TagId(0))),
                valid.copy(document = doc.copy(distances = doc.distances - "0.1")),
                valid.copy(document = doc.copy(residuals = emptyMap())),
            ).forEach { assertEquals(SurveyPut.Invalid, store.put(it)) }
            assertEquals(SurveyRead.Missing, store.read(valid.id))
        }
        val obstruction = File(context.noBackupFilesDir, "blocked.db")
        assertTrue(obstruction.mkdir())
        openSurveyStore(obstruction).use { store ->
            assertEquals(SurveyPut.Unavailable, store.put(valid))
            assertEquals(SurveyRead.Unavailable, store.read(valid.id))
        }
    }

    @Test
    fun `SQL protects immutable evidence and rejects a second active row`() = runBlocking {
        val first = survey("first")
        val second = survey("second")
        openSurveyStore(context).use { store ->
            assertEquals(SurveyPut.Stored, store.put(first))
            assertEquals(SurveyPut.Stored, store.put(second))
            assertEquals(SurveyActivate.Activated, store.activate(first.id))
        }
        sqlite {
            assertFailsWith<SQLiteConstraintException> {
                execSQL("UPDATE table_survey SET doc = '{}' WHERE surveyId = 'first'")
            }
            assertFailsWith<SQLiteConstraintException> {
                execSQL("UPDATE table_survey SET active = 1 WHERE surveyId = 'second'")
            }
            assertFailsWith<SQLiteConstraintException> {
                execSQL("UPDATE OR REPLACE table_survey SET active = 1 WHERE surveyId = 'second'")
            }
            assertFailsWith<SQLiteConstraintException> { execSQL("DELETE FROM table_survey WHERE surveyId = 'first'") }
            execSQL(
                """
                INSERT OR REPLACE INTO table_survey
                SELECT surveyId, 'replacement', createdMs, tagFamily, tagSizeUm, doc, surveyHash, rmsUm, 0
                FROM table_survey WHERE surveyId = 'first'
                """.trimIndent(),
            )
        }
        openSurveyStore(context).use { store ->
            assertEquals(first, assertIs<SurveyRead.Found>(store.readActive()).record)
        }
    }

    @Test
    fun `damaged stored document is corrupt not missing or usable`() = runBlocking {
        val row = survey("damaged")
        openSurveyStore(context).use { store ->
            assertEquals(SurveyPut.Stored, store.put(row))
            assertEquals(SurveyActivate.Activated, store.activate(row.id))
        }
        // Bypass the write guard to simulate previously damaged content.
        damageRow {
            execSQL("UPDATE table_survey SET surveyHash = ? WHERE surveyId = ?", arrayOf("0".repeat(64), row.id.value))
        }
        openSurveyStore(context).use { store ->
            assertEquals(SurveyRead.Corrupt, store.read(row.id))
            assertEquals(SurveyRead.Corrupt, store.readActive())
            assertEquals(SurveyActivate.Corrupt, store.activate(row.id))
            assertEquals(SurveyPut.DuplicateId, store.put(row))
        }
    }

    @Test
    fun `reopen refuses an unguarded schema without rewriting it`() = runBlocking {
        val row = survey("original")
        openSurveyStore(context).use { store -> assertEquals(SurveyPut.Stored, store.put(row)) }
        sqlite { execSQL("DROP INDEX table_survey_one_active") }
        openSurveyStore(context).use { store ->
            assertEquals(SurveyRead.Corrupt, store.read(row.id))
            assertEquals(SurveyPut.Unavailable, store.put(survey("new")))
        }
        sqlite {
            rawQuery("SELECT count(*) FROM table_survey", null).use { rows ->
                assertTrue(rows.moveToFirst())
                assertEquals(1L, rows.getLong(0))
            }
        }
    }

    @Test
    fun `canonical bytes ignore map order and reject bad content with a matching hash`() = runBlocking<Unit> {
        val first = survey("canonical")
        val doc = first.document
        val second = first.copy(
            id = SurveyId("permuted"),
            document = doc.copy(distances = doc.distances.entries.reversed().associate { it.toPair() }),
        )
        openSurveyStore(context).use { store ->
            assertEquals(SurveyPut.Stored, store.put(first))
            assertEquals(SurveyPut.Stored, store.put(second))
        }
        sqlite {
            rawQuery("SELECT doc, surveyHash, rmsUm FROM table_survey ORDER BY surveyId", null).use { rows ->
                assertTrue(rows.moveToFirst())
                val bytes = rows.getString(0)
                val hash = rows.getString(1)
                val prefix = "{\"anchorPhotoHash\":\"${doc.anchorPhotoHash.hex}\",\"centresUm\":{\"0\":[0,0],"
                assertTrue(bytes.startsWith(prefix))
                assertTrue(bytes.contains("\"distancesUm\":{\"0.1\":400000,\"0.2\":400011,"))
                assertTrue(bytes.contains("\"rmsUm\":345,\"rotationsMicroDeg\":{\"0\":-2123456,"))
                assertTrue(bytes.endsWith(",\"v\":1}"))
                assertEquals(345L, rows.getLong(2))
                assertTrue(rows.moveToNext())
                assertEquals(bytes, rows.getString(0))
                assertEquals(hash, rows.getString(1))
            }
        }
        damageRow {
            val malformed = "{\"v\":1}"
            execSQL(
                "UPDATE table_survey SET doc = ?, surveyHash = ? WHERE surveyId = 'canonical'",
                arrayOf(malformed, malformed.surveyDigest().hex),
            )
        }
        openSurveyStore(context).use { store ->
            assertEquals(SurveyRead.Corrupt, store.read(first.id))
            assertIs<SurveyRead.Found>(store.read(second.id))
        }
    }

    private fun damageRow(change: SQLiteDatabase.() -> Unit) = sqlite {
        val ddl = rawQuery("SELECT sql FROM sqlite_master WHERE name = 'table_survey_immutable'", null).use { rows ->
            check(rows.moveToFirst())
            rows.getString(0)
        }
        execSQL("DROP TRIGGER table_survey_immutable")
        change()
        execSQL(ddl)
    }

    private fun sqlite(block: SQLiteDatabase.() -> Unit) {
        SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use(block)
    }

    private fun survey(id: String, optional: Boolean = true): SurveyRecord {
        val tags = (0..5).map(::TagId)
        val required = listOf("0.1", "1.4", "3.4", "0.3", "0.4", "1.3", "1.2", "2.5", "4.5", "1.5", "2.4")
        val pairs = if (optional) required + listOf("0.2", "3.5", "0.5", "2.3") else required
        return SurveyRecord(
            SurveyId(id), "Table ₹ $id", 1_798_000_000_123,
            SurveyDocument(
                distances = pairs.mapIndexed { i, key -> key to Um(400_000L + i) }.toMap(),
                checkBars = tags.associateWith { Um(100_000L + it.value) },
                centres = tags.associateWith { PointUm(Um(350_000L * (it.value % 3)), Um(500_000L * (it.value / 3))) },
                rotations = tags.associateWith { MicroDeg(-2_123_456L + it.value * 1_234_567L) },
                anchorPhotoHash = Sha256("0123456789abcdef".repeat(4)),
                rms = Um(345),
                residuals = pairs.mapIndexed { i, key -> key to Um(i.toLong() - 7) }.toMap(),
            ),
        )
    }
}
