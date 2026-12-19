package com.onelastcut.app

import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.SurveyId
import com.onelastcut.core.model.TagId
import com.onelastcut.core.model.Um
import com.onelastcut.orders.MicroDeg
import com.onelastcut.orders.SurveyPut
import com.onelastcut.orders.SurveyRecord
import com.onelastcut.vision.capture.AcceptedSurveyAnchor
import com.onelastcut.vision.capture.SurveyInput
import com.onelastcut.vision.capture.SurveyResult
import com.onelastcut.vision.capture.SurveySave
import com.onelastcut.vision.capture.SurveyWrite
import com.onelastcut.vision.capture.TagPair
import com.onelastcut.vision.capture.saveSurvey
import com.onelastcut.vision.capture.solveSurvey
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class SurveyStorageAdapterTest {
    private val id = SurveyId("Shop-Table.A")
    private val hash = Sha256("abc12345".repeat(8))
    private val requiredKeys = setOf("0.1", "0.3", "0.4", "1.2", "1.3", "1.4", "1.5", "2.4", "2.5", "3.4", "4.5")
    private val optionalKeys = setOf("0.2", "0.5", "2.3", "3.5")

    @Test
    fun `real solve and gate preserve 11 or 15 readings and case-sensitive id`() = runBlocking {
        val rows = MemoryRows()
        val caller = Thread.currentThread()
        val adapter = SurveyStorageAdapter {
            assertNotEquals(caller, Thread.currentThread())
            rows.put(it)
        }
        for (extra in listOf(false, true)) {
            val recordId = if (extra) SurveyId("shop-table.a") else id
            val fit = solved(extra = extra, left = 600.0015)
            assertEquals(
                SurveyStorageSave.Saved(recordId),
                adapter.save(recordId, "Tailor's table", 123L, fit, anchor(fit)),
            )
            val row = rows.read(recordId)
            assertEquals(recordId, row.id)
            assertEquals("Tailor's table", row.name)
            assertEquals(123L, row.createdMs)
            val doc = row.document
            val keys = if (extra) requiredKeys + optionalKeys else requiredKeys
            assertEquals(keys, doc.distances.keys)
            assertEquals(keys, doc.residuals.keys)
            assertEquals(Um(600_002), doc.distances.getValue("0.1"))
            assertEquals(Um(800_000), doc.distances.getValue("0.3"))
            assertEquals(Um(600_002), doc.distances.getValue("3.4"))
            assertEquals(Um(650_000), doc.distances.getValue("4.5"))
            assertEquals(Um(100_000), doc.checkBars.getValue(TagId(0)))
            assertEquals(Um(100_002), doc.checkBars.getValue(TagId(1)))
            assertEquals(PointUm(Um(600_002), Um(800_000)), doc.centres.getValue(TagId(4)))
            assertEquals(
                listOf(0L, 2L, -2L, -2L, 35_250_000L, -180_000_000L).map(::MicroDeg),
                (0..5).map { doc.rotations.getValue(TagId(it)) },
            )
            assertEquals(hash, doc.anchorPhotoHash)
            assertEquals(Um(0), doc.rms)
            assertTrue(doc.residuals.values.all { it == Um(0) })
        }
    }

    @Test
    fun `noisy tape evidence stores the original reading and signed fit residuals`() = runBlocking {
        val input = fixture()
        val pair = TagPair.T0_T1
        val fit =
            assertIs<SurveyResult.Solved>(solveSurvey(input.copy(distances = input.distances + (pair to Mm(600.8)))))
        val rows = MemoryRows()
        assertIs<SurveyStorageSave.Saved>(SurveyStorageAdapter(rows::put).save(id, "Table", 123L, fit, anchor(fit)))
        val doc = rows.read(id).document
        assertEquals(Um(600_800), doc.distances.getValue("0.1"))
        assertTrue(doc.residuals.getValue("0.1").value < 0)
        assertTrue(doc.residuals.values.any { it.value > 0 })
        assertTrue(doc.rms.value in 1..1000)
        assertEquals(Um(Math.rint(fit.rms.value * 1000).toLong()), doc.rms)
        assertEquals(Um(Math.rint(fit.residuals.getValue(pair).value * 1000).toLong()), doc.residuals.getValue("0.1"))
    }

    @Test
    fun `wrong diagonal is refused before any accepted survey can be created`() {
        val input = fixture()
        val pair = TagPair.T0_T4
        val wrong = Mm(input.distances.getValue(pair).value + 40.0)
        assertIs<SurveyResult.Refused>(solveSurvey(input.copy(distances = input.distances + (pair to wrong))))
    }

    @Test
    fun `duplicate unavailable and invalid record are distinct and do not overwrite`() = runBlocking {
        val rows = MemoryRows()
        val adapter = SurveyStorageAdapter(rows::put)
        val fit = solved()
        val anchor = anchor(fit)
        assertIs<SurveyStorageSave.Saved>(adapter.save(id, "Original", 123L, fit, anchor))
        val saved = rows.read(id)
        assertEquals(SurveyStorageSave.DuplicateId, adapter.save(id, "Replacement", 456L, fit, anchor))
        assertEquals(saved, rows.read(id))
        assertEquals(
            SurveyStorageSave.Unavailable,
            SurveyStorageAdapter { SurveyPut.Unavailable }.save(id, "Original", 123L, fit, anchor),
        )
        assertEquals(
            SurveyStorageSave.InvalidTable,
            SurveyStorageAdapter { SurveyPut.Invalid }.save(id, "Original", 123L, fit, anchor),
        )
    }

    @Test
    fun `an unrelated anchor never reaches orders`() = runBlocking {
        val fit = solved()
        val adapter = SurveyStorageAdapter { error("Rejected anchor must not write") }
        assertEquals(SurveyStorageSave.InvalidAnchor, adapter.save(id, "Table", 123L, fit, anchor(solved())))
    }

    @Test
    fun `do not report saved before put completes and propagate caller cancellation`() = runBlocking {
        val fit = solved()
        val writing = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val adapter = SurveyStorageAdapter {
            writing.complete(Unit)
            try {
                awaitCancellation()
            } finally {
                cancelled.complete(Unit)
            }
        }
        val saving = async { adapter.save(id, "Table", 123L, fit, anchor(fit)) }
        withTimeout(5_000) { writing.await() }
        assertFalse(saving.isCompleted)
        saving.cancelAndJoin()
        assertTrue(cancelled.isCompleted)
    }

    @Test
    fun `unexpected failure never masquerades as a successful or typed storage outcome`() = runBlocking {
        val fit = solved()
        val failure = IllegalStateException("programmer error")
        assertEquals(
            failure.message,
            assertFailsWith<IllegalStateException> {
                SurveyStorageAdapter { throw failure }.save(id, "Table", 123L, fit, anchor(fit))
            }.message,
        )
    }

    @Test
    fun `refuse half-even centre when different from the geometry the capture gate checked`() = runBlocking {
        val fit = solved(left = 600.0005)
        val anchor = anchor(fit)
        val raw = assertIs<SurveySave.Saved>(saveSurvey(id, "Table", 123L, fit, anchor) { SurveyWrite.Stored })
        assertEquals(600_000.5, fit.centres.getValue(TagId(1)).x.value * 1000)
        assertEquals(Um(600_001), raw.record.centres.getValue(TagId(1)).x)
        val adapter = SurveyStorageAdapter { error("Different centres must not write") }
        assertEquals(SurveyStorageSave.InvalidAnchor, adapter.save(id, "Table", 123L, fit, anchor))
    }

    @Test
    fun `refuse rotation rounding that breaks the capture gate clearance`() = runBlocking {
        val fit = solved(left = 120.002)
        val aligned = (0..5).associate { TagId(it) to 0.0 }
        val accepted = AcceptedSurveyAnchor(fit, hash, aligned + (TagId(1) to Math.toRadians(954.9 / 1e6)))
        val rounded = AcceptedSurveyAnchor(fit, hash, aligned + (TagId(1) to Math.toRadians(955.0 / 1e6)))
        assertIs<SurveySave.Saved>(saveSurvey(id, "Table", 123L, fit, accepted) { SurveyWrite.Stored })
        assertEquals(SurveySave.InvalidAnchor, saveSurvey(id, "Table", 123L, fit, rounded) { error("Not separated") })
        val adapter = SurveyStorageAdapter { error("Unsafe rounded rotation must not write") }
        assertEquals(SurveyStorageSave.InvalidAnchor, adapter.save(id, "Table", 123L, fit, accepted))
    }

    @Test
    fun `refuse finite but unrepresentable rotation without saturating or wrapping`() = runBlocking {
        val fit = solved()
        val huge = AcceptedSurveyAnchor(fit, hash, (0..5).associate { TagId(it) to Double.MAX_VALUE })
        assertIs<SurveySave.Saved>(saveSurvey(id, "Table", 123L, fit, huge) { SurveyWrite.Stored })
        val adapter = SurveyStorageAdapter { error("Unrepresentable angle must not write") }
        assertEquals(SurveyStorageSave.InvalidAnchor, adapter.save(id, "Table", 123L, fit, huge))
    }

    private fun fixture(extra: Boolean = false, left: Double = 600.0): SurveyInput {
        // Synthetic table with exact rectangular geometry and deliberate half ties.
        val xy = listOf(0.0 to 0.0, left to 0.0, left + 650 to 0.0, 0.0 to 800.0, left to 800.0, left + 650 to 800.0)
        val bars = listOf(100.0005, 100.0015, 100.0, 100.0, 100.0, 100.0)
        return SurveyInput(
            TagPair.entries.filter { extra || !it.optional }.associateWith { pair ->
                val (ax, ay) = xy[pair.first.value]
                val (bx, by) = xy[pair.second.value]
                Mm(hypot(ax - bx, ay - by))
            },
            bars.mapIndexed { index, mm -> TagId(index) to Mm(mm) }.toMap(),
        )
    }

    private fun solved(extra: Boolean = false, left: Double = 600.0) =
        assertIs<SurveyResult.Solved>(solveSurvey(fixture(extra, left)))

    private fun anchor(fit: SurveyResult.Solved) = AcceptedSurveyAnchor(
        fit, hash,
        listOf(0.5, 1.5, -1.5, -2.5, 35_250_000.0, -180_000_000.0)
            .mapIndexed { index, angle -> TagId(index) to Math.toRadians(angle / 1e6) }.toMap(),
    )

    private class MemoryRows {
        private val rows = mutableMapOf<SurveyId, SurveyRecord>()

        suspend fun put(record: SurveyRecord): SurveyPut =
            if (rows.putIfAbsent(record.id, record) == null) SurveyPut.Stored else SurveyPut.DuplicateId

        fun read(id: SurveyId): SurveyRecord = rows.getValue(id)
    }
}
