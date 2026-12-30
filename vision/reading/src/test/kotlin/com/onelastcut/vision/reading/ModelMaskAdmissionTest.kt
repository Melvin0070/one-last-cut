package com.onelastcut.vision.reading

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame

class ModelMaskAdmissionTest {
    private val frame = ModelMaskAdmissionRegistration(12, 12)
    private val box = ModelMaskAdmissionBox(1, 1, 11, 11)

    @Test
    fun ranksByIouTimesWholeRasterStabilityAtExactCutoffs() {
        // Six high pixels, two immediately below 0.7 and one at 0.3 outside the prompt.
        val unstable = mask(0.99) { x, y ->
            when {
                y == 4 && x in 3..8 -> 0.7f
                y == 5 && x in 3..4 -> Math.nextDown(0.7f)
                x == 0 && y == 0 -> 0.3f
                else -> Math.nextDown(0.3f)
            }
        }
        val stable = mask(0.7) { x, y -> if (y == 4 && x in 3..7) 0.7f else 0f }
        val scored = proposal(unstable)
        assertEquals(0.99 * (6.0 / 9.0), scored.score)
        assertEquals(8, scored.largestComponentPixels)
        assertSame(stable, proposal(unstable, stable).candidate)
    }

    @Test
    fun exactLowerCoverageAndScorePassButJustBelowDoesNot() {
        fun line(length: Int, iou: Double) = mask(iou) { x, y ->
            if (y == 3 && x in 3 until 3 + length) 0.7f else 0f
        }
        assertEquals(5, proposal(line(5, 0.6)).largestComponentPixels)
        assertEquals(0.6, proposal(line(5, 0.6)).score)
        assertRefused(line(4, 1.0))
        assertRefused(line(5, Math.nextDown(0.6)))
        val half = mask(1.0) { x, y ->
            if (y == 3 && x == 7) {
                0.5f
            } else if (y == 3 && x in 3..6) {
                1f
            } else {
                0f
            }
        }
        assertEquals(5, proposal(half).largestComponentPixels)
    }

    @Test
    fun exactUpperCoveragePassesButOnePixelAboveDoesNot() {
        val grid = ModelMaskAdmissionRegistration(100, 100)
        val prompt = ModelMaskAdmissionBox(0, 0, 100, 100)

        // 98² interior pixels less a notch of 104 (or 103). No box-edge contact.
        fun result(extra: Boolean): ModelMaskAdmissionResult {
            val cut = if (extra) 97 else 98
            val data = FloatArray(10_000) { i ->
                val x = i % 100
                val y = i / 100
                when {
                    x !in 1..98 || y !in 1..98 -> 0f
                    y == 1 && x <= cut -> 0f
                    y == 2 && x <= 6 -> 0f
                    else -> 1f
                }
            }
            return ModelMaskAdmission.select(grid, prompt, listOf(ModelMaskAdmissionCandidate(grid, 1.0, data)))
        }
        assertEquals(9500, assertIs<ModelMaskAdmissionResult.Proposal>(result(false)).largestComponentPixels)
        assertIs<ModelMaskAdmissionResult.Refused>(result(true))
    }

    @Test
    fun perimeterCountsOnlyLargestComponentAndTwoSidesAtCorners() {
        fun boundary(extra: Boolean) = mask(1.0) { x, y ->
            when {
                y == 1 && x in 1..9 -> 1f
                x == 1 && y in 2..3 -> 1f
                x == 1 && y == 4 && extra -> 1f
                y == 10 && x in 5..10 -> 1f
                else -> 0f
            }
        }
        assertEquals(12, proposal(boundary(false)).largestComponentPerimeterSides)
        assertRefused(boundary(true))
        val interior = mask(0.7) { x, y -> if (y == 5 && x in 3..7) 1f else 0f }
        assertSame(interior, proposal(boundary(true), interior).candidate)
    }

    @Test
    fun equallyLargeComponentsUseTheGreaterPerimeterContact() {
        val ambiguous = mask(1.0) { x, y ->
            when {
                y in 3..5 && x in 4..7 -> 1f // 12 interior pixels, scanned first.
                y == 10 && x in 1..10 -> 1f
                x == 1 && y in 8..9 -> 1f // 12 pixels total, 14 boundary sides.
                else -> 0f
            }
        }
        assertRefused(ambiguous)
    }

    @Test
    fun occlusionDoesNotMergeDiagonalFragmentsOrFillMissingPixels() {
        val fragmented = mask(1.0) { x, y ->
            if ((y == 4 && x in 3..6) || (y == 5 && x in 7..10)) 1f else 0f
        }
        assertRefused(fragmented)
        val occluded = mask(0.85) { x, y ->
            if (x in 3..5 && y in 3..5 && (x != 4 || y != 4)) 1f else 0f
        }
        val result = proposal(occluded)
        assertEquals(8, result.largestComponentPixels)
        assertEquals(0f, result.candidate.probabilityAt(4, 4))
    }

    @Test
    fun inputOrderBreaksExactScoreTiesAndSourceArrayIsNotRetained() {
        val data = FloatArray(144) { i -> if (i / 12 == 4 && i % 12 in 3..7) 1f else 0f }
        val first = ModelMaskAdmissionCandidate(frame, 0.8, data)
        data.fill(Float.NaN)
        val second = mask(0.8) { x, y -> if (y == 6 && x in 3..8) 1f else 0f }
        assertSame(first, proposal(first, second).candidate)
        assertSame(second, proposal(second, first).candidate)
        assertEquals(0, proposal(first, second).candidateIndex)
        assertEquals(1f, first.probabilityAt(3, 4))
        assertEquals(null, first.probabilityAt(12, 4))
    }

    @Test
    fun anyMalformedCandidateInvalidatesTheWholeBatch() {
        val good = mask(1.0) { x, y -> if (y == 3 && x in 3..7) 1f else 0f }
        val invalid = listOf(
            ModelMaskAdmissionCandidate(frame, 1.0, FloatArray(143)),
            ModelMaskAdmissionCandidate(ModelMaskAdmissionRegistration(12, 12), 1.0, FloatArray(144)),
            mask(Double.NaN) { _, _ -> 0f },
            mask(Double.POSITIVE_INFINITY) { _, _ -> 0f },
            mask(-0.01) { _, _ -> 0f },
            mask(1.01) { _, _ -> 0f },
            mask(1.0) { _, _ -> Float.NaN },
            mask(1.0) { _, _ -> Float.NEGATIVE_INFINITY },
            mask(1.0) { _, _ -> -0.01f },
            mask(1.0) { _, _ -> 1.01f },
        )
        for (bad in invalid) {
            assertEquals(1, assertIs<ModelMaskAdmissionResult.Incomplete>(select(good, bad)).candidateIndex)
        }
        assertIs<ModelMaskAdmissionResult.Incomplete>(select())
        assertIs<ModelMaskAdmissionResult.Proposal>(select(good, good, good, good))
        assertIs<ModelMaskAdmissionResult.Incomplete>(select(good, good, good, good, good))
    }

    @Test
    fun aCandidateReachingOutsideTheBoxIsNeverChosenNorClipped() {
        val good = mask(0.8) { x, y -> if (y == 3 && x in 3..7) 1f else 0f }
        val beyond = mask(1.0) { x, y -> if (y == 4 && x in 0..7) 0.5f + x / 100f else 0f }
        assertRefused(beyond)
        val sure = mask(1.0) { x, y -> if (y == 4 && x in 0..7) 1f else 0f }
        assertRefused(sure)
        assertSame(good, proposal(sure, good).candidate)
    }

    @Test
    fun invalidBoundsAndOversizeDimensionsAreIncomplete() {
        val invalidBoxes = listOf(
            ModelMaskAdmissionBox(-1, 1, 11, 11),
            ModelMaskAdmissionBox(1, 1, 13, 11),
            ModelMaskAdmissionBox(9, 1, 9, 11),
            ModelMaskAdmissionBox(1, Int.MIN_VALUE, 11, Int.MAX_VALUE),
        )
        val empty = mask(1.0) { _, _ -> 0f }
        for (invalid in invalidBoxes) {
            assertIs<ModelMaskAdmissionResult.Incomplete>(ModelMaskAdmission.select(frame, invalid, listOf(empty)))
        }
        val invalidFrames = listOf(
            ModelMaskAdmissionRegistration(Int.MAX_VALUE, Int.MAX_VALUE),
            ModelMaskAdmissionRegistration(6_000_001, 1),
            ModelMaskAdmissionRegistration(0, 12),
        )
        for (grid in invalidFrames) {
            val oversized = ModelMaskAdmissionCandidate(grid, 1.0, floatArrayOf(1f))
            assertIs<ModelMaskAdmissionResult.Incomplete>(ModelMaskAdmission.select(grid, box, listOf(oversized)))
        }
    }

    @Test
    fun validEmptyMasksAndTableTakeoverRefuseAsAmbiguous() {
        val empty = mask(1.0) { _, _ -> 0f }
        val table = mask(1.0) { x, y -> if (x in 1..10 && y in 1..10) 1f else 0f }
        val result = assertIs<ModelMaskAdmissionResult.Refused>(select(empty, table))
        assertEquals(ModelMaskAdmissionRefusal.OUTLINE_AMBIGUOUS, result.reason)
        assertEquals("outline ambiguous", result.reason.cause)
        assertEquals("tap the cloth once, use the mat, or switch to manual", result.reason.action)
    }

    private fun mask(iou: Double, value: (Int, Int) -> Float) =
        ModelMaskAdmissionCandidate(frame, iou, FloatArray(144) { value(it % 12, it / 12) })

    private fun select(vararg masks: ModelMaskAdmissionCandidate) =
        ModelMaskAdmission.select(frame, box, masks.toList())

    private fun proposal(vararg masks: ModelMaskAdmissionCandidate) =
        assertIs<ModelMaskAdmissionResult.Proposal>(select(*masks))

    private fun assertRefused(mask: ModelMaskAdmissionCandidate) {
        assertIs<ModelMaskAdmissionResult.Refused>(select(mask))
    }
}
