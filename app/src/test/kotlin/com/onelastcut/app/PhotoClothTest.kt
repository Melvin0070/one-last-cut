package com.onelastcut.app

import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.isSeparatedFrom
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
        // From the real edge: 5 mm of doubt and the 10 mm guard, and on the far side the 5 mm the rectangle is inset.
        val kept = assertNotNull(LivePlanning.sheet(damaged)).avoid.single().vertices
        assertTrue(
            kept.minOf {
                it.x.value
            } in 634_500..635_000 && kept.maxOf { it.x.value } in 680_000..680_500,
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

    @Test
    fun `cuts measured from the real edges clear the real damage wherever an estimate's edges are`() =
        runBlocking<Unit> {
            val plain = input.copy(alternate = "")
            val pieces = assertNotNull(LivePlanning.replay(plain, LivePlanning.solve(plain).single()))
            val beside = pieces.flatMap { piece ->
                val ring = piece.outline.vertices
                val right = ring.maxBy { it.x.value }
                val low = ring.maxBy { it.y.value }
                val left = ring.minBy { it.x.value }
                // Just outside the margin a plan would keep if it trusted the estimated edges.
                listOf(13_000L, 17_000L).flatMap { gap ->
                    listOf(
                        slit(right.x.value + gap, right.y.value - 30_000, 4_000, 60_000),
                        slit(low.x.value - 30_000, low.y.value + gap, 60_000, 4_000),
                        slit(left.x.value - gap - 4_000, left.y.value - 30_000, 4_000, 60_000),
                    )
                }
            }.filter {
                it.left.value > 0 && it.top.value > 0 && it.right.value < 1_800_000 && it.bottom.value < 1_300_000
            }
            assertTrue(beside.size > 12)
            var planned = 0
            for (seen in beside) {
                val onPhoto = slit(seen.left.value + 50_000, seen.top.value + 40_000, seen.wide(), seen.high())
                val scan = estimate.copy(skipped = listOf(ScanGap(emptyList(), onPhoto, true, GapAnswer.DAMAGE)))
                val sized = plain.copy(photo = scan.photoCloth(plain))
                val option = LivePlanning.solve(sized).single()
                val cuts = LivePlanning.replay(sized, option) ?: continue
                planned++
                // The edge is up to the 5 mm inset outside the rectangle, and edge and slit are each read to 2.5 mm.
                for (dx in listOf(-5_000L, 10_000L)) {
                    for (dy in listOf(-5_000L, 10_000L)) {
                        val real = PolygonRegionUm(
                            slit(seen.left.value + dx, seen.top.value + dy, seen.wide(), seen.high()).ring(),
                        )
                        for (cut in cuts) {
                            val clear = PolygonRegionUm(cut.outline).isSeparatedFrom(real, Um(10_000))
                            assertTrue(clear, "${cut.id} on $seen moved by $dx, $dy")
                        }
                    }
                }
            }
            assertTrue(planned > 12)
        }

    private fun slit(left: Long, top: Long, wide: Long, high: Long) =
        PhotoArea(Um(left), Um(top), Um(left + wide), Um(top + high))

    private fun PhotoArea.wide() = right.value - left.value

    private fun PhotoArea.high() = bottom.value - top.value

    @Test
    fun `a corrected size carries no damage over from the photo and needs a confirmed box`() {
        val scan = estimate.copy(skipped = listOf(hole, hole)).answered(GapAnswer.DAMAGE)
        val typed = input.copy(length = "1799")
        assertNull(scan.photoCloth(typed))
        assertEquals(ClothBlock.DAMAGE_NOT_PLACED, scan.hold(typed))
        val boxed = typed.copy(flaw = FlawBox("600", "700", "400", "500"))
        assertEquals(ClothBlock.BOX_NOT_CONFIRMED, scan.hold(boxed))
        val sure = scan.copy(boxed = boxed.flaw)
        assertNull(sure.hold(boxed))
        val other = boxed.copy(flaw = FlawBox("600", "700", "400", "501"))
        assertEquals(ClothBlock.BOX_NOT_CONFIRMED, sure.hold(other), "Another box has to be confirmed again")
    }

    @Test
    fun `a hand-drawn box is kept clear but never proves that nothing fits`() = runBlocking<Unit> {
        val box = FlawBox("5", "1790", "5", "1290")
        val onPhoto = input.copy(photo = estimate.photoCloth(input), flaw = box)
        for (option in LivePlanning.solve(onPhoto)) {
            assertNull(option.fit)
            assertTrue(option.decision !in NO_FIT, "${option.decision}")
        }
        assertEquals(
            listOf(LiveDecision.BOXED, LiveDecision.BOXED),
            LivePlanning.solve(input.copy(flaw = box)).map {
                it.decision
            },
        )
        // Too small without the box as well, so the box is not what proves it.
        val small = TapeInput("950", "800", sampleSizeM, flaw = FlawBox("0", "100", "0", "100"))
        assertEquals(LiveDecision.NO_FIT, LivePlanning.solve(small).single().decision)
    }

    private companion object {
        val NO_FIT = setOf(LiveDecision.NO_FIT, LiveDecision.SHORT, LiveDecision.NARROW, LiveDecision.AREA)
    }

    private fun ClothScan.answered(answer: GapAnswer) = copy(skipped = skipped.map { it.copy(answer = answer) })
}
