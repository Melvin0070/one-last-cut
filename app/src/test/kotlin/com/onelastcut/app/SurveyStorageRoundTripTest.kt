package com.onelastcut.app

import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.SurveyId
import com.onelastcut.core.model.TagId
import com.onelastcut.core.model.Um
import com.onelastcut.orders.MicroDeg
import com.onelastcut.orders.SurveyDocument
import com.onelastcut.orders.SurveyRead
import com.onelastcut.orders.SurveyRecord
import com.onelastcut.orders.openSurveyStore
import com.onelastcut.vision.capture.AcceptedSurveyAnchor
import com.onelastcut.vision.capture.SurveyCause
import com.onelastcut.vision.capture.SurveyInput
import com.onelastcut.vision.capture.SurveyResult
import com.onelastcut.vision.capture.TagPair
import com.onelastcut.vision.capture.solveSurvey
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
    @Test
    fun `gated synthetic survey survives native SQLite reopen without rejected or replacement evidence`() =
        runBlocking<Unit> {
            val input = syntheticReadings()
            val wrongDiagonal = input.copy(distances = input.distances + (TagPair.T0_T4 to Mm(1040.0)))
            val refusal = assertIs<SurveyResult.Refused>(solveSurvey(wrongDiagonal))
            assertIs<SurveyCause.InconsistentDistances>(refusal.cause)

            val fit = assertIs<SurveyResult.Solved>(solveSurvey(input))
            val otherFit = assertIs<SurveyResult.Solved>(solveSurvey(input))
            val id = SurveyId("Synthetic-Table.A")
            val rejected = SurveyId("Unrelated-anchor")
            val name = "Synthetic table"
            val createdMs = 123L
            val hash = Sha256("0123456789abcdef".repeat(4))
            // Fixture supplies accepted-anchor evidence, not a photograph or an audit of a physical table.
            val rotations = (0..5).associate { TagId(it) to Math.toRadians(if (it == 4) -30.0 else 0.0) }
            val context = RuntimeEnvironment.getApplication()

            val saved = openSurveyStore(context).use { store ->
                val adapter = SurveyStorageAdapter(store)
                assertEquals(
                    SurveyStorageSave.InvalidAnchor,
                    adapter.save(rejected, name, createdMs, fit, AcceptedSurveyAnchor(otherFit, hash, rotations)),
                )
                assertEquals(SurveyRead.Missing, store.read(rejected))
                assertEquals(
                    SurveyStorageSave.Saved(id),
                    adapter.save(id, name, createdMs, fit, AcceptedSurveyAnchor(fit, hash, rotations)),
                )
                val original = assertIs<SurveyRead.Found>(store.read(id))
                val replacement = AcceptedSurveyAnchor(fit, Sha256("f".repeat(64)), rotations)
                assertEquals(SurveyStorageSave.DuplicateId, adapter.save(id, "Replacement", 456L, fit, replacement))
                original
            }

            openSurveyStore(context).use { store ->
                val reopened = assertIs<SurveyRead.Found>(store.read(id))
                assertEquals(SurveyRecord(id, name, createdMs, expectedDocument(hash)), reopened.record)
                assertEquals(saved.surveyHash, reopened.surveyHash)
                assertFalse(reopened.active)
                assertEquals(SurveyRead.Missing, store.readActive())
                assertEquals(SurveyRead.Missing, store.read(rejected))
            }
        }

    private fun syntheticReadings() = SurveyInput(
        // Two adjacent 600 x 800 mm rectangles give 1,000 mm diagonals with no measurement noise.
        mapOf(
            TagPair.T0_T1 to Mm(600.0), TagPair.T1_T4 to Mm(800.0), TagPair.T4_T3 to Mm(600.0),
            TagPair.T3_T0 to Mm(800.0), TagPair.T0_T4 to Mm(1000.0), TagPair.T1_T3 to Mm(1000.0),
            TagPair.T1_T2 to Mm(600.0), TagPair.T2_T5 to Mm(800.0), TagPair.T5_T4 to Mm(600.0),
            TagPair.T1_T5 to Mm(1000.0), TagPair.T2_T4 to Mm(1000.0),
        ),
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
