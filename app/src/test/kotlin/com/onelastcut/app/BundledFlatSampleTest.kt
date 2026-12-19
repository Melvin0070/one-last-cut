package com.onelastcut.app

import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.EventType
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.OptionBoard
import com.onelastcut.core.model.OptionPlanner
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.planning.RestrictedFlatOptionPlanner
import com.onelastcut.core.solver.BitLayoutSolver
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Test

class BundledFlatSampleTest {
    private val filesDir = createTempDirectory().toFile()
    private val guard = Mm(5.0)

    @AfterTest
    fun deleteFiles() {
        filesDir.deleteRecursively()
    }

    @Test
    fun `app graph names the real planner and solver by default`() {
        val graph = AppGraph(filesDir)
        assertIs<RestrictedFlatOptionPlanner>(graph.planner)
        assertIs<BitLayoutSolver>(graph.solver)
        assertNotEquals("fake", graph.plannerVersion)
    }

    @Test
    fun `bundled cloth gets a real verified fit only for the shorter sleeve`() = runBlocking<Unit> {
        val board = BundledFlatSample.planner().board(BundledFlatSample.cloth(), BundledFlatSample.order, guard)
            .toList().last()
        // The full order is not proven impossible here, so it must never read as NO FIT.
        assertTrue(board.asOrdered !is Verdict.NoFit)
        val row = board.variants.single()
        val fit = assertIs<Verdict.Fits>(row.verdict)
        assertEquals(Proof.SAFE_LAYOUT, fit.basis.proof)
        assertEquals(FoldScheme.FLAT, fit.scheme)
        assertEquals(BundledFlatSample.grid, fit.basis.grid)
        assertEquals(BundledFlatSample.pieceGap, fit.basis.pieceGap)
        assertEquals(setOf("body", "sleeve"), fit.layout.placements.map { it.pieceId.value }.toSet())
    }

    @Test
    fun `longer bundled cloth fits as ordered`() = runBlocking<Unit> {
        val longer = BundledFlatSample.cloth(lengthMm = 760.0)
        val board = BundledFlatSample.planner().board(longer, BundledFlatSample.order, guard).toList().last()
        assertEquals(Proof.SAFE_LAYOUT, assertIs<Verdict.Fits>(board.asOrdered).basis.proof)
    }

    @Test
    fun `order walk decides on a real board and approves only a real fit`() = runBlocking<Unit> {
        val real = BundledFlatSample.planner()
        val boards = mutableListOf<OptionBoard>()
        val planner = object : OptionPlanner {
            override fun board(cloth: ClothRecord, order: Order, guard: Mm) =
                real.board(cloth, order, guard).onEach { boards += it }
        }
        val graph = AppGraph(filesDir, planner = planner)
        val walk = OrderWalk(graph)
        walk.run {}
        val last = boards.last()
        assertTrue(last.asOrdered !is Verdict.NoFit)
        assertEquals(Proof.SAFE_LAYOUT, assertIs<Verdict.Fits>(last.variants.single().verdict).basis.proof)
        val types = graph.orders.timeline(checkNotNull(walk.orderId.value)).first().map { it.type }
        assertTrue(EventType.BOARD_COMPUTED in types)
        assertTrue(EventType.APPROVED in types)
    }
}
