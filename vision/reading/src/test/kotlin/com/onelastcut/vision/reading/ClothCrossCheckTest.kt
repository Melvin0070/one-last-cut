package com.onelastcut.vision.reading

import com.onelastcut.vision.reading.CrossCheckResult.Compared
import com.onelastcut.vision.reading.CrossCheckResult.NotChecked
import com.onelastcut.vision.reading.DifferenceKind.MODEL_BEYOND
import com.onelastcut.vision.reading.DifferenceKind.MODEL_OPENING
import com.onelastcut.vision.reading.DifferenceKind.MODEL_PIECE
import com.onelastcut.vision.reading.DifferenceKind.MODEL_SHORT
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class ClothCrossCheckTest {
    /** 1024 px, so one crop pixel is one encoder pixel and a mask cell is 4 crop pixels, 2 mm. */
    private val side = 1024
    private val mat = 0x286e46
    private val cloth = 0xb45a78

    /** The cloth lies at 200..800 by 240..760 unless [paint] says otherwise. */
    private fun crop(paint: (Int, Int) -> Int? = { _, _ -> null }) = IntArray(side * side) {
        val (x, y) = it % side to it / side
        paint(x, y) ?: if (x in 200 until 800 && y in 240 until 760) cloth else mat
    }

    /** What MobileSAM does: one filled shape. [inside] is in crop pixels, positive on cloth. */
    private fun sam(slope: Float = 6f, inside: (Int, Int) -> Int = ::rectangle) = FakeSam { candidate, u, v ->
        val cells = Math.floorDiv(inside(4 * u + 2, 4 * v + 2), 4)
        if (candidate == 2) (slope * (cells + 0.5f)).coerceIn(-12f, 12f) else -9f
    }

    private fun rectangle(x: Int, y: Int) = minOf(minOf(x - 200, 799 - x), minOf(y - 240, 759 - y))

    private suspend fun check(rgb: IntArray, fake: FakeSam = sam()): CrossCheckResult {
        val colour = ClassicMatSegmenter.segment(side, side, rgb, matPresent = true)
        return ClothCrossCheck(fake, fakeAbi) {}
            .check(side, side, rgb, assertIs<ClassicMatResult.Outline>(colour))
    }

    private suspend fun compared(rgb: IntArray, fake: FakeSam = sam()) = assertIs<Compared>(check(rgb, fake))

    /** The box of the place in millimetres from the cloth's upper-left corner: left, top, width, height. */
    private fun OutlineDifference.box() = listOf(left, top, width, height).map { it.value }

    private fun assertPlace(expected: OutlineDifference, kind: DifferenceKind, box: List<Double>, depth: Double) {
        assertEquals(kind, expected.kind)
        val near = expected.box().zip(box).all { (a, b) -> abs(a - b) <= 3 } && abs(expected.depth.value - depth) <= 3
        assertTrue(near, "$expected is not at $box, $depth deep")
    }

    @Test
    fun matchingOutlinesAgreeWithinTheDoubtBothReadersState() = runTest {
        val result = compared(crop())
        assertEquals(emptyList(), result.differences)
        // The model: a 2 mm cell and 2.5 mm of photo, rounded up to 4.5. The colour reading: 2.5.
        assertEquals(7.0, result.tolerance.value)
        assertTrue(result.beyond.value <= 1 && result.short.value <= 1, "$result")
    }

    @Test
    fun howFarAgreeingEdgesPartIsStillMeasured() = runTest {
        // 12 px, 6 mm, short on the left.
        val result = compared(crop(), sam { x, y -> minOf(rectangle(x, y), x - 212) })
        assertEquals(emptyList(), result.differences)
        assertTrue(abs(result.short.value - 6) <= 0.5 && result.beyond.value <= 0.5, "$result")
    }

    @Test
    fun aBorderTheModelLeavesOutIsPlaced() = runTest {
        // 50 mm of contrast border on the right, and the model outlines the body.
        val rgb = crop { x, y -> if (x in 700 until 800 && y in 240 until 760) 0x3050c0 else null }
        val result = compared(rgb, sam { x, y -> minOf(rectangle(x, y), 699 - x) })
        assertPlace(result.differences.single(), MODEL_SHORT, listOf(250.0, 0.0, 50.0, 260.0), 50.0)
    }

    @Test
    fun aModelThatRunsOntoTheMatIsPlacedOutsideTheCloth() = runTest {
        val result = compared(crop(), sam { x, y -> minOf(minOf(x - 200, 799 - x), minOf(y - 240, 799 - y)) })
        assertPlace(result.differences.single(), MODEL_BEYOND, listOf(0.0, 260.0, 300.0, 20.0), 20.0)
        val left = compared(crop(), sam { x, y -> minOf(minOf(x - 160, 799 - x), minOf(y - 240, 759 - y)) })
        assertPlace(left.differences.single(), MODEL_BEYOND, listOf(-20.0, 0.0, 20.0, 260.0), 20.0)
    }

    @Test
    fun aMissingCornerTheModelFillsIsOnePlace() = runTest {
        // 60 x 20 mm is gone at the top left.
        val result = compared(crop { x, y -> if (x in 200 until 320 && y in 240 until 280) mat else null })
        assertPlace(result.differences.single(), MODEL_BEYOND, listOf(0.0, 0.0, 60.0, 20.0), 20.0)
    }

    @Test
    fun aNarrowDeepNotchTheModelFillsCountsByItsDepth() = runTest {
        // 10 mm wide, so never further than 5 mm from cloth, and 40 mm deep.
        val result = compared(crop { x, y -> if (x in 500 until 520 && y in 240 until 320) mat else null })
        assertPlace(result.differences.single(), MODEL_BEYOND, listOf(150.0, 0.0, 10.0, 40.0), 40.0)
    }

    @Test
    fun aTearColourMissedIsPlacedWithItsWholeDepth() = runTest {
        // From the top edge: 40 mm wide there, and 80 mm deep.
        fun torn(x: Int, y: Int) = minOf(rectangle(x, y), abs(x - 500) - (40 - (y - 240) / 4))
        val result = compared(crop(), sam(inside = ::torn))
        val tear = result.differences.single()
        assertEquals(MODEL_SHORT, tear.kind)
        val (left, top, wide, high) = tear.box()
        assertTrue(abs(left - 130) <= 3 && top == 0.0 && abs(wide - 40) <= 6, "$tear")
        // The tip is narrower than the model's own cells.
        assertTrue(high in 68.0..81.0 && abs(tear.depth.value - high) <= 1, "$tear")
    }

    @Test
    fun aFlatNotchColourMissedIsPlacedWithItsWholeDepth() = runTest {
        // From the left edge: 60 mm wide and 40 mm deep.
        fun notched(x: Int, y: Int) = minOf(rectangle(x, y), maxOf(x - 280, abs(y - 500) - 60))
        val result = compared(crop(), sam(inside = ::notched))
        assertPlace(result.differences.single(), MODEL_SHORT, listOf(0.0, 100.0, 40.0, 60.0), 40.0)
    }

    @Test
    fun twoPlacesOnOneSideAreKeptApart() = runTest {
        fun notched(x: Int, y: Int) =
            minOf(rectangle(x, y), maxOf(y - 320, minOf(abs(x - 350) - 30, abs(x - 650) - 30)))
        val result = compared(crop(), sam(inside = ::notched))
        assertEquals(2, result.differences.size, "$result")
        for ((place, left) in result.differences.sortedBy { it.left.value }.zip(listOf(60.0, 210.0))) {
            assertPlace(place, MODEL_SHORT, listOf(left, 0.0, 30.0, 40.0), 40.0)
        }
    }

    @Test
    fun cutOutsTheModelFillsAreExpected() = runTest {
        val result = compared(crop { x, y -> if (x in 400 until 480 && y in 400 until 500) mat else null })
        assertEquals(emptyList(), result.differences)
        val slit = compared(crop { x, y -> if (x in 500 until 504 && y in 400 until 500) mat else null })
        assertEquals(emptyList(), slit.differences)
    }

    @Test
    fun anOpeningOnlyTheModelSeesIsReported() = runTest {
        val result = compared(crop(), sam(inside = hole(600, 480, 60)))
        val opening = result.differences.single()
        assertPlace(opening, MODEL_OPENING, listOf(200.0, 120.0, 30.0, 30.0), 100.0)
        val known = crop { x, y -> if (x in 600 until 660 && y in 480 until 540) mat else null }
        assertEquals(emptyList(), compared(known, sam(inside = hole(600, 480, 60))).differences)
        val small = crop { x, y -> if (x in 600 until 630 && y in 480 until 510) mat else null }
        assertEquals(emptyList(), compared(small, sam(inside = hole(600, 480, 30))).differences)
    }

    private fun hole(left: Int, top: Int, size: Int) = { x: Int, y: Int ->
        minOf(rectangle(x, y), maxOf(maxOf(left - x, x - left - size + 1), maxOf(top - y, y - top - size + 1)))
    }

    @Test
    fun aSkippedDiagonalGapDoesNotHideAnOpeningBesideIt() = runTest {
        // The gap is 2 mm across and its box is 100 x 100 mm. The model's hole is in the corner it never reaches.
        val rgb = crop { x, y -> if (x in 400 until 600 && abs((x - 400) - (y - 400)) <= 2) mat else null }
        val colour = ClassicMatSegmenter.segment(side, side, rgb, matPresent = true)
        val gap = assertIs<ClassicMatResult.Outline>(colour).skipped.single()
        assertTrue(gap.bottomRight.x.value - gap.topLeft.x.value >= 98, "$gap")
        val result = compared(rgb, sam(inside = hole(536, 404, 60)))
        assertPlace(result.differences.single(), MODEL_OPENING, listOf(168.0, 82.0, 30.0, 30.0), 67.0)
    }

    @Test
    fun aSecondPieceIsReported() = runTest {
        fun two(x: Int, y: Int) = maxOf(rectangle(x, y), minOf(minOf(x - 860, 919 - x), minOf(y - 400, 459 - y)))
        val piece = compared(crop(), sam(inside = ::two)).differences.single()
        assertPlace(piece, MODEL_PIECE, listOf(330.0, 80.0, 30.0, 30.0), 60.0)
    }

    @Test
    fun aVaguerModelEdgeWidensTheToleranceAndThenGivesNoCheck() = runTest {
        val sharp = compared(crop())
        val soft = compared(crop(), sam(slope = 0.6f))
        assertTrue(soft.tolerance.value >= sharp.tolerance.value + 3, "${soft.tolerance}")
        assertEquals(CrossCheckFault.EDGE_UNCLEAR, assertIs<NotChecked>(check(crop(), sam(slope = 0.3f))).fault)
    }

    @Test
    fun aModelThatGivesNoOutlineSaysWhy() = runTest {
        val absent = FakeSam(installed = false) { _, _, _ -> 0f }
        assertEquals(CrossCheckFault.MODEL_UNAVAILABLE, assertIs<NotChecked>(check(crop(), absent)).fault)
        val broken = sam().apply { status = "failed:test" }
        val failed = assertIs<NotChecked>(check(crop(), broken))
        assertEquals(CrossCheckFault.MODEL_FAILED, failed.fault)
        assertTrue("failed:test" in failed.detail.orEmpty())
        val reshaped = sam().apply { maskShape = listOf(1, 3, 256, 256) }
        assertEquals(CrossCheckFault.CONTRACT_MISMATCH, assertIs<NotChecked>(check(crop(), reshaped)).fault)
        val nothing = FakeSam { _, _, _ -> -9f }
        assertEquals(CrossCheckFault.OUTLINE_AMBIGUOUS, assertIs<NotChecked>(check(crop(), nothing)).fault)
    }

    @Test
    fun aSecondLookThatFindsOtherClothIsAmbiguous() = runTest {
        var decodes = 0
        val moving = FakeSam { candidate, u, v ->
            if (candidate == 0 && u == 0 && v == 0) decodes++
            val right = if (decodes > 1) 150 else 199
            if (candidate == 2 && u in 50..right && v in 60..189) 9f else -9f
        }
        assertEquals(CrossCheckFault.OUTLINE_AMBIGUOUS, assertIs<NotChecked>(check(crop(), moving)).fault)
    }
}
