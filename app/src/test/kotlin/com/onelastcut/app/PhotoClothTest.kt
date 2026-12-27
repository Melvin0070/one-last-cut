package com.onelastcut.app

import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Um
import com.onelastcut.core.planning.replayFit
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PhotoClothTest {
    private fun area(left: Int, top: Int, right: Int, bottom: Int) =
        PhotoArea(Um(left * 1000L), Um(top * 1000L), Um(right * 1000L), Um(bottom * 1000L))

    private val hole = ScanGap(emptyList(), area(700, 500, 710, 510), slit = false)
    private val estimate = ClothScan(
        "Camera estimate", grain = 1800, width = 1300, skipped = listOf(hole), origin = PointUm(Um(50_000), Um(40_000)),
    )
    private val input = TapeInput("1800", "1300", sampleSizeM, "6")

    @Test
    fun `every opening needs an answer whatever size is typed`() {
        assertEquals(ClothBlock.UNANSWERED, estimate.block(input))
        assertEquals(ClothBlock.UNANSWERED, estimate.block(input.copy(length = "900")))
        assertNull(estimate.answered(GapAnswer.NOT_A_HOLE).block(input))
        assertNull(estimate.answered(GapAnswer.DAMAGE).block(input))
    }

    @Test
    fun `damage on a photo without a size has to be boxed in by hand`() {
        val unsized = estimate.copy(grain = null, width = null, origin = null)
        val damaged = unsized.answered(GapAnswer.DAMAGE)
        assertEquals(ClothBlock.DAMAGE_NOT_PLACED, damaged.block(input))
        assertNull(damaged.block(input.copy(flaw = FlawBox("600", "700", "400", "500"))))
        assertNull(unsized.answered(GapAnswer.NOT_A_HOLE).block(input))
        assertNull(damaged.photoCloth(input))
    }

    @Test
    fun `a scan from before openings were kept is not trusted`() {
        val old = ClothScan("Camera estimate", grain = 1800, width = 1300)
        assertEquals(ClothBlock.SCAN_OUTDATED, old.block(input))
        val audited = estimate.answered(GapAnswer.NOT_A_HOLE).copy(basis = ScanBasis.AUDITED)
        assertEquals(ClothBlock.SCAN_OUTDATED, audited.block(input))
    }

    @Test
    fun `an unanswered opening counts as damage and an estimate without any is a plain rectangle`() {
        assertEquals(1, estimate.photoCloth(input)?.avoid?.size)
        assertEquals(estimate.answered(GapAnswer.DAMAGE).photoCloth(input), estimate.photoCloth(input))
        assertNull(estimate.answered(GapAnswer.NOT_A_HOLE).photoCloth(input))
        assertNull(estimate.copy(skipped = emptyList()).photoCloth(input))
    }

    @Test
    fun `damage on an estimate is kept clear and stays labelled as an estimate`() = runBlocking<Unit> {
        val damaged = input.copy(photo = estimate.photoCloth(input))
        val ticket = LiveTicket(
            "A", photo = OrderPhoto("p.jpg", 0, "hash"), consentAt = 1, input = damaged, scan = estimate,
            step = LiveStep.LAYOUT, options = LivePlanning.solve(damaged),
        )
        assertEquals(SizeBasis.ESTIMATE, ticket.basis)
        // From the rectangle's corner: the opening, 2.5 mm of doubt and the 10 mm guard.
        val kept = assertNotNull(LivePlanning.sheet(damaged)).avoid.single().vertices
        assertTrue(
            kept.minOf {
                it.x.value
            } in 637_000..637_500 && kept.maxOf { it.x.value } in 672_500..673_000,
            "$kept",
        )
        val approved = assertNotNull(ticket.select(0)?.decide(true))
        val shapes = assertNotNull(LivePlanning.replay(damaged, assertNotNull(approved.chosen)))
        val receipt = assertNotNull(studioReceipt(approved, shapes))
        val lines = receipt.lines(RuntimeEnvironment.getApplication()).map { it.text }
        assertEquals(
            2,
            lines.count {
                "Photo estimate, not audited" in it || "photo estimate, not audited" in it
            },
            "$lines",
        )
        val marking = assertNotNull(StudioMarker.marking(approved))
        assertTrue(!marking.chalked && marking.steps.none { it.chalks })
        val other = damaged.copy(photo = damaged.photo?.copy(avoid = listOf(area(0, 0, 1790, 1290))))
        assertNull(LivePlanning.replay(other, assertNotNull(approved.chosen)), "Another cloth refuses the stored fit")
    }

    @Test
    fun `a tape order is planned exactly as before`() = runBlocking<Unit> {
        val option = LivePlanning.solve(input).first()
        val problem = assertNotNull(LivePlanning.problem(input, false))
        val placed = assertNotNull(replayFit(problem, assertNotNull(option.fit)))
        assertEquals(placed.map { it.cutLine }, LivePlanning.replay(input, option)?.map { it.outline })
        assertEquals(1_800_000L, problem.cloth.vertices.maxOf { it.x.value })
    }

    private fun ClothScan.answered(answer: GapAnswer) = copy(skipped = skipped.map { it.copy(answer = answer) })
}
