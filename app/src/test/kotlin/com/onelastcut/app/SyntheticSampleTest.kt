package com.onelastcut.app

import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.LogEntry
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.model.VerdictKind
import com.onelastcut.core.model.fakes.FakeRunLog
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test

class SyntheticSampleTest {
    @Test
    fun `packaged geometry gives a verified fit and a proven refusal without a capture`() = runBlocking<Unit> {
        val log = FakeRunLog()
        val session = OrderId("synthetic-test")
        val results = SyntheticSample.solve(FlatSolveRunLog(log), session)
        val wide = results.single { it.fixture == SyntheticFixture.WIDE }
        val narrow = results.single { it.fixture == SyntheticFixture.NARROW }
        val fit = assertIs<Verdict.Fits>(wide.verdict)
        assertEquals(Proof.SAFE_LAYOUT, fit.basis.proof)
        assertEquals(Proof.NONE_ANYWHERE, assertIs<Verdict.NoFit>(narrow.verdict).basis.proof)
        assertTrue(wide.canRehearseApproval)
        assertFalse(narrow.canRehearseApproval)

        // Independent rectangle checks: two fixed 60 mm squares in a 190 × 115 mm rectangle,
        // with a 5 mm edge guard and a 10 mm gap. In the 40 × 115 mm control not even one square fits across.
        val anchors = fit.layout.placements.sortedBy { it.at.x.value }
        assertEquals(setOf("panel-a", "panel-b"), anchors.map { it.pieceId.value }.toSet())
        assertEquals(2, anchors.size)
        for (placement in anchors) {
            assertEquals(Turn.DEG_0, placement.turn)
            assertFalse(placement.mirrored)
            assertEquals(1, placement.layers)
            assertTrue(placement.at.x.value in 5_000..125_000)
            assertTrue(placement.at.y.value in 5_000..50_000)
        }
        assertTrue(anchors[1].at.x.value - anchors[0].at.x.value >= 70_000)
        val rows = log.forOrder(session).first().map { assertIs<LogEntry.Solve>(it) }
        assertEquals(listOf(VerdictKind.FITS, VerdictKind.NO_FIT), rows.map { it.verdict })
        assertEquals(2, rows.map { it.variantId }.toSet().size)
        rows.forEach { assertNull(it.captureId) }
    }

    @Test
    fun `zero search budget cannot approve or be relabelled as no fit`() = runBlocking<Unit> {
        val results = SyntheticSample.solve(FlatSolveRunLog(FakeRunLog()), OrderId("zero-budget"), Budget(0, 0))
        assertEquals(2, results.size)
        results.forEach {
            assertEquals(Proof.INCOMPLETE, assertIs<Verdict.Unresolved>(it.verdict).basis.proof)
            assertFalse(it.canRehearseApproval)
        }
    }
}
