package com.onelastcut.vision.reading

import com.onelastcut.vision.reading.CrossCheckResult.Compared
import com.onelastcut.vision.reading.CrossCheckResult.NotChecked
import com.onelastcut.vision.reading.DifferenceKind.MODEL_BEYOND
import com.onelastcut.vision.reading.DifferenceKind.MODEL_OPENING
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

    private fun Compared.found() = differences.map { it.kind to it.side }.toSet()

    @Test
    fun matchingOutlinesAgreeWithinTheDoubtBothReadersState() = runTest {
        val result = compared(crop())
        assertEquals(emptyList(), result.differences)
        // The model: a 2 mm cell and 2.5 mm of photo, rounded up to 4.5. The colour reading: 2.5.
        assertEquals(7.0, result.tolerance.value)
        assertEquals(ClothSide.entries, result.offsets.map { it.side })
        assertTrue(result.offsets.all { it.beyond.value <= 1 && it.short.value <= 1 }, "${result.offsets}")
    }

    @Test
    fun theOffsetOfAnAgreeingSideIsStillMeasured() = runTest {
        // 12 px, 6 mm, short on the left.
        val result = compared(crop(), sam { x, y -> minOf(rectangle(x, y), x - 212) })
        assertEquals(emptyList(), result.differences)
        val left = result.offsets.single { it.side == ClothSide.LEFT }
        assertTrue(abs(left.short.value - 6) <= 0.5 && left.beyond.value <= 0.5, "$left")
    }

    @Test
    fun aBorderTheModelLeavesOutIsNamedByItsSide() = runTest {
        // 50 mm of contrast border on the right, and the model outlines the body.
        val rgb = crop { x, y -> if (x in 700 until 800 && y in 240 until 760) 0x3050c0 else null }
        val result = compared(rgb, sam { x, y -> minOf(rectangle(x, y), 699 - x) })
        val border = result.differences.single { it.side == ClothSide.RIGHT }
        assertEquals(MODEL_SHORT, border.kind)
        assertTrue(abs(border.farthest.value - 50) <= 1, "$border")
        assertTrue(abs(border.bottomRight.x.value - 400) <= 0.5, "$border")
        assertTrue(border.topLeft.x.value >= 350, "$border")
        assertTrue(result.found().all { it.first == MODEL_SHORT }, "$result")
    }

    @Test
    fun aModelThatRunsOntoTheMatIsNamedByItsSide() = runTest {
        val result = compared(crop(), sam { x, y -> minOf(minOf(x - 200, 799 - x), minOf(y - 240, 799 - y)) })
        val below = result.differences.single()
        assertEquals(MODEL_BEYOND to ClothSide.BOTTOM, below.kind to below.side)
        assertTrue(abs(below.farthest.value - 20) <= 1, "$below")
    }

    @Test
    fun aMissingCornerTheModelFillsIsNamedByItsSides() = runTest {
        // 60 x 20 mm is gone at the top left.
        val result = compared(crop { x, y -> if (x in 200 until 320 && y in 240 until 280) mat else null })
        assertTrue(MODEL_BEYOND to ClothSide.TOP in result.found(), "$result")
        assertTrue(result.found().all { it.first == MODEL_BEYOND && it.second in setOf(ClothSide.TOP, ClothSide.LEFT) })
        for (corner in result.differences) {
            assertTrue(corner.bottomRight.x.value <= 160 && corner.bottomRight.y.value <= 140, "$corner")
        }
    }

    @Test
    fun aNarrowDeepNotchCountsByItsDepth() = runTest {
        // 10 mm wide, so never further than 5 mm from cloth, and 40 mm deep.
        val result = compared(crop { x, y -> if (x in 500 until 520 && y in 240 until 320) mat else null })
        assertEquals(setOf(MODEL_BEYOND to ClothSide.TOP), result.found())
        assertTrue(abs(result.differences.single().farthest.value - 40) <= 1, "$result")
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
        fun holed(x: Int, y: Int) = minOf(rectangle(x, y), maxOf(maxOf(600 - x, x - 659), maxOf(480 - y, y - 539)))
        val result = compared(crop(), sam(inside = ::holed))
        assertEquals(setOf(MODEL_OPENING to ClothSide.RIGHT), result.found())
        val known = crop { x, y -> if (x in 600 until 660 && y in 480 until 540) mat else null }
        assertEquals(emptyList(), compared(known, sam(inside = ::holed)).differences)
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
