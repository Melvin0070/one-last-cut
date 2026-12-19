package com.onelastcut.app

import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.SurveyId
import com.onelastcut.core.model.TagId
import com.onelastcut.core.model.Um
import com.onelastcut.orders.MicroDeg
import com.onelastcut.orders.SurveyDocument
import com.onelastcut.orders.SurveyPut
import com.onelastcut.orders.SurveyRead
import com.onelastcut.orders.SurveyRecord
import com.onelastcut.orders.openSurveyStore
import com.onelastcut.vision.capture.AcceptedSurveyAnchor
import com.onelastcut.vision.capture.SurveyAction
import com.onelastcut.vision.capture.SurveyCause
import com.onelastcut.vision.capture.SurveyInput
import com.onelastcut.vision.capture.SurveyResult
import com.onelastcut.vision.capture.SurveySave
import com.onelastcut.vision.capture.SurveyWrite
import com.onelastcut.vision.capture.TagPair
import com.onelastcut.vision.capture.saveSurvey
import com.onelastcut.vision.capture.solveSurvey
import kotlin.math.hypot
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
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
class SurveyStorageRoundTripTest {
    private val centresMm = (0..5).map { it % 3 * 600.0 to it / 3 * 800.0 }

    @Test
    fun `canonical synthetic record survives native SQLite reopen without replacement evidence`() =
        runBlocking<Unit> {
            val input = syntheticReadings()
            val complete = syntheticReadings(extra = true)
            val wrong = TagPair.T0_T4
            val wrongDiagonal = complete.copy(distances = complete.distances + (wrong to Mm(1_000_000.0)))
            val refusal = assertIs<SurveyResult.Refused>(solveSurvey(wrongDiagonal))
            assertIs<SurveyCause.UnreliableLayout>(refusal.cause)
            assertEquals(SurveyAction.ReMeasureReading(wrong), refusal.action)

            val fit = assertIs<SurveyResult.Solved>(solveSurvey(input))
            val id = SurveyId("Synthetic-Table.A")
            val name = "Synthetic table"
            val createdMs = 123L
            val hash = Sha256("0123456789abcdef".repeat(4))
            // Fixture tests conversion and generated Room code, not the verified save entry or a photo audit.
            val rotations = (0..5).associate { TagId(it) to Math.toRadians(if (it == 4) -30.0 else 0.0) }
            val context = RuntimeEnvironment.getApplication()

            val staged = assertIs<SurveySave.Saved>(
                saveSurvey(id, name, createdMs, fit, AcceptedSurveyAnchor(fit, hash, rotations)) { SurveyWrite.Stored },
            )
            val record = assertIs<PreparedSurveyRecord.Ready>(prepareSurveyRecord(staged.record)).record
            val saved = openSurveyStore(context).use { store ->
                assertEquals(SurveyPut.Stored, store.put(record))
                val original = assertIs<SurveyRead.Found>(store.read(id))
                val replacement = record.copy(
                    name = "Replacement", createdMs = 456L,
                    document = record.document.copy(anchorPhotoHash = Sha256("f".repeat(64))),
                )
                assertEquals(SurveyPut.DuplicateId, store.put(replacement))
                original
            }

            openSurveyStore(context).use { store ->
                val reopened = assertIs<SurveyRead.Found>(store.read(SurveyId("missing-table")))
                val expectedCentres = centresMm.mapIndexed { tag, (x, y) ->
                    TagId(tag) to PointUm(Um((x * 1000).toLong()), Um((y * 1000).toLong()))
                }.toMap()
                assertEquals(expectedCentres, reopened.record.document.centres)
                assertEquals(SurveyRecord(id, name, createdMs, expectedDocument(hash)), reopened.record)
                assertEquals(saved.surveyHash, reopened.surveyHash)
                assertFalse(reopened.active)
                assertEquals(SurveyRead.Missing, store.readActive())
            }
        }

    private fun syntheticReadings(extra: Boolean = false) = SurveyInput(
        TagPair.entries.filter { extra || !it.optional }.associateWith { pair ->
            val (ax, ay) = centresMm[pair.first.value]
            val (bx, by) = centresMm[pair.second.value]
            Mm(hypot(ax - bx, ay - by))
        },
        (0..5).associate { TagId(it) to Mm(if (it == 1) 100.125 else 100.0) },
    )

    private fun expectedDocument(hash: Sha256): SurveyDocument {
        val distances = mapOf(
            "0.1" to 600_000L, "0.3" to 800_000L, "0.4" to 1_000_000L, "1.2" to 600_000L,
            "1.3" to 1_000_000L, "1.4" to 800_000L, "1.5" to 1_000_000L, "2.4" to 1_000_000L,
            "2.5" to 800_000L, "3.4" to 600_000L, "4.5" to 600_000L,
        ).mapValues { Um(it.value) }
        return SurveyDocument(
            distances = distances,
            checkBars = (0..5).associate { TagId(it) to Um(if (it == 1) 100_125 else 100_000) },
            centres = (0..5).associate { TagId(it) to PointUm(Um(it % 3 * 600_000L), Um(it / 3 * 800_000L)) },
            rotations = (0..5).associate { TagId(it) to MicroDeg(if (it == 4) -30_000_000 else 0) },
            anchorPhotoHash = hash,
            rms = Um(0),
            residuals = distances.mapValues { Um(0) },
        )
    }
}
