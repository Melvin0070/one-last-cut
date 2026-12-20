package com.onelastcut.app

import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.LogEntry
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.model.VerdictKind
import com.onelastcut.core.model.fakes.FakeRunLog
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test

class SyntheticSampleTest {
    @Test
    fun `every sample row drafts the real bundled blouse into four pieces`() {
        for (fixture in SyntheticFixture.entries) {
            val problem = assertNotNull(SyntheticSample.problem(fixture), "$fixture drafts")
            assertEquals(
                setOf("front", "back", "sleeve", "sleeve_r").map(::PieceId).toSet(),
                problem.pieces.map { it.id }.toSet(),
            )
            // Real drafted outlines, not rectangles.
            assertTrue(problem.pieces.all { it.cutLine.vertices.size > 4 })
        }
    }

    @Test
    fun `option board shows a verified shorter sleeve and a proven remnant refusal without a capture`() =
        runBlocking<Unit> {
            val log = FakeRunLog()
            val session = OrderId("synthetic-test")
            val results = SyntheticSample.solve(log, session)
            assertEquals(SyntheticFixture.entries, results.map { it.fixture })
            val five = results.single { it.fixture == SyntheticFixture.SLEEVE_5 }
            val fit = assertIs<Verdict.Fits>(five.verdict)
            assertEquals(Proof.SAFE_LAYOUT, fit.basis.proof)
            assertEquals(4, fit.layout.placements.size)
            assertTrue(five.canRehearseApproval)
            fit.layout.placements.forEach { assertEquals(1, it.layers) }

            val remnant = results.single { it.fixture == SyntheticFixture.REMNANT }
            assertEquals(Proof.NONE_ANYWHERE, assertIs<Verdict.NoFit>(remnant.verdict).basis.proof)
            assertFalse(remnant.canRehearseApproval)

            // A row that is neither a verified fit nor a complete refusal must never offer approval.
            for (result in results) {
                when (val verdict = result.verdict) {
                    is Verdict.Fits -> assertEquals(Proof.SAFE_LAYOUT, verdict.basis.proof)
                    is Verdict.NoFit -> assertEquals(Proof.NONE_ANYWHERE, verdict.basis.proof)
                    else -> assertFalse(result.canRehearseApproval)
                }
            }

            val rows = log.forOrder(session).first().map { assertIs<LogEntry.Solve>(it) }
            assertEquals(SyntheticFixture.entries.map { it.variantId }, rows.map { it.variantId })
            assertEquals(VerdictKind.NO_FIT, rows.last().verdict)
            rows.forEach { assertNull(it.captureId) }
        }

    @Test
    fun `zero search budget cannot approve or be relabelled as no fit`() = runBlocking<Unit> {
        val results = SyntheticSample.solve(FakeRunLog(), OrderId("zero-budget"), Budget(0, 0))
        assertEquals(SyntheticFixture.entries.size, results.size)
        results.forEach {
            assertEquals(Proof.INCOMPLETE, assertIs<Verdict.Unresolved>(it.verdict).basis.proof)
            assertFalse(it.canRehearseApproval)
        }
    }
}
