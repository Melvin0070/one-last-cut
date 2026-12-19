package com.onelastcut.app

import com.onelastcut.core.model.PartialDeclaration
import com.onelastcut.core.model.Payload
import com.onelastcut.core.model.TableSide
import com.onelastcut.core.model.fakes.Canned
import com.onelastcut.core.model.fakes.FakeRectifier
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

/** US-107 / T-411: a partial capture stays partial on the intake, the confirmed cloth, the verdict basis and the card. */
class OrderWalkPartialTest {
    private val filesDir = createTempDirectory().toFile()

    @AfterTest
    fun deleteFiles() {
        filesDir.deleteRecursively()
    }

    private suspend fun flags(graph: AppGraph): List<Boolean> {
        val walk = OrderWalk(graph)
        walk.run { }
        val id = checkNotNull(walk.orderId.value)
        val payloads = graph.orders.timeline(id).first().map { graph.orders.payload(id, it.seq) }
        val intake = payloads.filterIsInstance<Payload.IntakeCaptured>()
        val cloth = payloads.filterIsInstance<Payload.ClothConfirmed>().single()
        val chosen = payloads.filterIsInstance<Payload.OptionChosen>().single()
        val approvedSeq = payloads.indexOfFirst { it is Payload.Approved }
        val card = payloads.filterIsInstance<Payload.CardIssued>().single()
        // The card is issued for the approval whose option carries the stated basis.
        assertEquals(approvedSeq, card.forSeq)
        return listOf(intake.first().partial, cloth.partial, chosen.basis.partial)
    }

    @Test
    fun `a full capture is never labelled partial`() = runTest {
        assertEquals(listOf(false, false, false), flags(AppGraph(filesDir)))
    }

    @Test
    fun `a partial rectified plan is carried to cloth, verdict basis and approval`() = runTest {
        val graph = AppGraph(filesDir, rectifier = FakeRectifier(Canned.plan.copy(partial = true)))
        assertEquals(listOf(true, true, true), flags(graph))
    }

    @Test
    fun `any one stage marking partial makes the order partial`() {
        val still = Canned.still
        val declared = still.copy(partial = PartialDeclaration(setOf(TableSide.LEFT)))
        assertFalse(orderPartial(still, Canned.plan, Canned.cloth))
        assertTrue(orderPartial(declared, Canned.plan, Canned.cloth))
        assertTrue(orderPartial(still, Canned.plan.copy(partial = true), Canned.cloth))
        assertTrue(orderPartial(still, Canned.plan, Canned.cloth.copy(partial = true)))
    }
}
