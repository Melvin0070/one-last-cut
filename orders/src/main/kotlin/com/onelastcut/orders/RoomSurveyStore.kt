package com.onelastcut.orders

import android.content.Context
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteException
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.Transaction
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.SurveyId
import java.io.File

sealed interface SurveyPut {
    data object Stored : SurveyPut
    data object DuplicateId : SurveyPut
    data object Invalid : SurveyPut
    data object Unavailable : SurveyPut
}

sealed interface SurveyRead {
    data class Found(val record: SurveyRecord, val surveyHash: Sha256, val active: Boolean) : SurveyRead
    data object Missing : SurveyRead
    data object Corrupt : SurveyRead
    data object Unavailable : SurveyRead
}

sealed interface SurveyActivate {
    data object Activated : SurveyActivate
    data object Missing : SurveyActivate
    data object Corrupt : SurveyActivate
    data object Unavailable : SurveyActivate
}

internal const val SURVEY_DATABASE_FILE = "survey-prototype.db"

/** Private local database. The owner closes it after outstanding calls finish. */
fun openSurveyStore(context: Context): RoomSurveyStore =
    openSurveyStore(File(context.applicationContext.noBackupFilesDir, SURVEY_DATABASE_FILE))

internal fun openSurveyStore(file: File): RoomSurveyStore = RoomSurveyStore(
    Room.databaseBuilder<SurveyDatabase>(file.absolutePath).addCallback(SurveySchema).build(),
)

/** Persist accepted evidence without refitting, estimating rotation, or changing the active selection on put. */
class RoomSurveyStore internal constructor(private val database: SurveyDatabase) : AutoCloseable {
    private val dao = database.surveys()

    suspend fun put(record: SurveyRecord): SurveyPut {
        if (!record.hasValidMetadata()) return SurveyPut.Invalid
        val document = record.document.snapshot()
        if (!document.isValid()) return SurveyPut.Invalid
        val json = document.canonicalJson()
        val row = SurveyRow(
            record.id.value, record.name, record.createdMs, TAG_FAMILY, TAG_SIZE_UM, json,
            json.surveyDigest().hex, document.rms.value, active = 0,
        )
        return try {
            if (dao.insert(row) == -1L) SurveyPut.DuplicateId else SurveyPut.Stored
        } catch (_: SQLiteException) {
            SurveyPut.Unavailable
        }
    }

    suspend fun read(id: SurveyId): SurveyRead = readResult { dao.byId(id.value)?.verified() ?: SurveyRead.Missing }

    suspend fun readActive(): SurveyRead = readResult {
        val rows = dao.activeRows()
        when (rows.size) {
            0 -> SurveyRead.Missing
            1 -> rows.single().verified()
            else -> SurveyRead.Corrupt
        }
    }

    suspend fun activate(id: SurveyId): SurveyActivate = try {
        dao.activate(id.value)
    } catch (_: SQLiteDatabaseCorruptException) {
        SurveyActivate.Corrupt
    } catch (_: SQLiteException) {
        SurveyActivate.Unavailable
    }

    override fun close() = database.close()

    private suspend inline fun readResult(query: () -> SurveyRead): SurveyRead = try {
        query()
    } catch (_: SQLiteDatabaseCorruptException) {
        SurveyRead.Corrupt
    } catch (_: SQLiteException) {
        SurveyRead.Unavailable
    }
}

@Entity(tableName = "table_survey")
internal data class SurveyRow(
    @PrimaryKey val surveyId: String,
    val name: String,
    val createdMs: Long,
    val tagFamily: String,
    val tagSizeUm: Long,
    val doc: String,
    val surveyHash: String,
    val rmsUm: Long,
    val active: Long,
) {
    fun verified(): SurveyRead {
        if (tagFamily != TAG_FAMILY || tagSizeUm != TAG_SIZE_UM || active !in 0L..1L) return SurveyRead.Corrupt
        val digest = doc.surveyDigest()
        if (digest.hex != surveyHash) return SurveyRead.Corrupt
        val document = parseSurveyDocument(doc) ?: return SurveyRead.Corrupt
        val record = SurveyRecord(SurveyId(surveyId), name, createdMs, document)
        if (document.rms.value != rmsUm || !record.hasValidMetadata()) return SurveyRead.Corrupt
        return SurveyRead.Found(record, digest, active == 1L)
    }
}

@Dao
internal interface SurveyDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(row: SurveyRow): Long

    @Query("SELECT * FROM table_survey WHERE surveyId = :id")
    suspend fun byId(id: String): SurveyRow?

    // Include corrupt non-boolean values rather than mistaking them for absence.
    @Query("SELECT * FROM table_survey WHERE active != 0 LIMIT 2")
    suspend fun activeRows(): List<SurveyRow>

    @Query("UPDATE table_survey SET active = 0 WHERE active = 1")
    suspend fun clearActive()

    @Query("UPDATE table_survey SET active = 1 WHERE surveyId = :id")
    suspend fun setActive(id: String)

    @Transaction
    suspend fun activate(id: String): SurveyActivate {
        val row = byId(id) ?: return SurveyActivate.Missing
        if (row.verified() !is SurveyRead.Found) return SurveyActivate.Corrupt
        val active = activeRows()
        if (active.size > 1 || active.any { it.verified() !is SurveyRead.Found }) return SurveyActivate.Corrupt
        if (row.active == 0L) {
            clearActive()
            setActive(id)
        }
        return SurveyActivate.Activated
    }
}

@Database(entities = [SurveyRow::class], version = 1)
internal abstract class SurveyDatabase : RoomDatabase() {
    abstract fun surveys(): SurveyDao
}

/** Room cannot express a partial index or immutable columns in its entity annotations. */
internal object SurveySchema : RoomDatabase.Callback() {
    private val guards = mapOf(
        "table_survey_one_active" to
            "CREATE UNIQUE INDEX table_survey_one_active ON table_survey(active) WHERE active = 1",
        "table_survey_immutable" to """
            CREATE TRIGGER table_survey_immutable
            BEFORE UPDATE OF surveyId, name, createdMs, tagFamily, tagSizeUm, doc, surveyHash, rmsUm ON table_survey
            BEGIN SELECT RAISE(ABORT, 'immutable table survey'); END
        """.trimIndent(),
        "table_survey_no_replace" to """
            CREATE TRIGGER table_survey_no_replace
            BEFORE INSERT ON table_survey WHEN EXISTS (SELECT 1 FROM table_survey WHERE surveyId = NEW.surveyId)
            BEGIN SELECT RAISE(IGNORE); END
        """.trimIndent(),
        "table_survey_no_delete" to """
            CREATE TRIGGER table_survey_no_delete
            BEFORE DELETE ON table_survey
            BEGIN SELECT RAISE(ABORT, 'immutable table survey'); END
        """.trimIndent(),
        "table_survey_inactive_insert" to """
            CREATE TRIGGER table_survey_inactive_insert
            BEFORE INSERT ON table_survey WHEN NEW.active != 0
            BEGIN SELECT RAISE(ABORT, 'new survey must be inactive'); END
        """.trimIndent(),
        "table_survey_active_update" to """
            CREATE TRIGGER table_survey_active_update
            BEFORE UPDATE OF active ON table_survey WHEN NEW.active NOT IN (0, 1) OR
                (NEW.active = 1 AND EXISTS (SELECT 1 FROM table_survey WHERE active = 1 AND surveyId != NEW.surveyId))
            BEGIN SELECT RAISE(ABORT, 'invalid active selection'); END
        """.trimIndent(),
    )

    override suspend fun onCreate(connection: SQLiteConnection) {
        guards.values.forEach(connection::execSQL)
    }

    override suspend fun onOpen(connection: SQLiteConnection) {
        // The Room identity hash does not cover callback DDL. Do not quietly repair or open an unguarded table.
        connection.prepare("SELECT sql FROM sqlite_master WHERE tbl_name = 'table_survey' AND name = ?").use { query ->
            for ((name, sql) in guards) {
                query.bindText(1, name)
                if (!query.step() || query.getText(0) != sql) {
                    throw SQLiteDatabaseCorruptException("Survey schema guard is missing or changed")
                }
                query.reset()
            }
        }
    }
}
