package com.onelastcut.vision.reading

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ClassicMatSegmenterTest {
    @Test
    fun plainClothAndMatShowingThroughHaveKnownMetricBounds() {
        val result = scene { x, y ->
            when {
                x in 180 until 230 && y in 150 until 200 -> MAT
                x in 120 until 140 && y in 180 until 200 -> MAT
                x in 80 until 340 && y in 80 until 260 -> CLOTH
                x in 365 until 380 && y in 130 until 160 -> CLOTH
                else -> MAT
            }
        } as ClassicMatResult.Outline
        assertBounds(result.outer, 40.0, 40.0, 170.0, 130.0)
        // 2500 px = 625 mm². The other opening is 400 px = 100 mm², below 4 cm².
        assertEquals(1, result.holes.size)
        assertBounds(result.holes.single(), 90.0, 75.0, 115.0, 100.0)
        assertEquals(11_700.0, signedArea(result.outer))
        assertEquals(-625.0, signedArea(result.holes.single()))
    }

    @Test
    fun ringColorIsMeasuredRatherThanHardCoded() {
        val result = scene { x, y ->
            if (x in 80 until 340 && y in 80 until 260) 0x28194a else 0xb4bead
        } as ClassicMatResult.Outline
        assertBounds(result.outer, 40.0, 40.0, 170.0, 130.0)
    }

    @Test
    fun absentMatNonUniformMatAndAmbiguousClothRefuse() {
        assertEquals(ClassicMatResult.NeedsMat, scene(false) { _, _ -> CLOTH })
        assertEquals(ClassicMatResult.NeedsMat, scene { x, _ -> if (x < 210) MAT else CLOTH })
        assertEquals(ClassicMatResult.AmbiguousColor, scene { _, _ -> MAT })
        assertEquals(
            ClassicMatResult.AmbiguousColor,
            scene { x, y -> if (x in 80 until 340 && y in 80 until 260) 0x2b2b2b else MAT },
        )
    }

    @Test
    fun aClippedComponentCannotBecomeAnOutline() {
        assertEquals(
            ClassicMatResult.UnsafeShape,
            scene { x, y ->
                if ((x in 120 until 300 && y in 70 until 270) || (x in 200 until 220 && y < 70)) CLOTH else MAT
            },
        )
    }

    @Test
    fun closingBridgesNarrowGapsButPreservesWideConcavity() {
        val result = scene { x, y ->
            when {
                x in 190 until 194 -> MAT
                x in 250 until 300 && y < 160 -> MAT
                x in 80 until 340 && y in 80 until 260 -> CLOTH
                else -> MAT
            }
        } as ClassicMatResult.Outline
        assertBounds(result.outer, 40.0, 40.0, 170.0, 130.0)
        assertEquals(10_700.0, signedArea(result.outer))
        assertTrue(result.holes.isEmpty())
    }

    @Test
    fun exactlyFourSquareCentimetresIsNotOverTheCutoutThreshold() {
        val result = scene { x, y ->
            when {
                x in 180 until 220 && y in 150 until 190 -> MAT
                x in 80 until 340 && y in 80 until 260 -> CLOTH
                else -> MAT
            }
        } as ClassicMatResult.Outline
        assertTrue(result.holes.isEmpty())
    }

    @Test
    fun cropBoundsAreCheckedBeforeAnyPixelWork() {
        assertEquals(ClassicMatResult.InvalidCrop, ClassicMatSegmenter.segment(Int.MAX_VALUE, 400, intArrayOf(), true))
        assertEquals(ClassicMatResult.InvalidCrop, ClassicMatSegmenter.segment(4096, 4096, intArrayOf(), true))
        assertEquals(ClassicMatResult.InvalidCrop, ClassicMatSegmenter.segment(400, 400, intArrayOf(), true))
    }

    private fun signedArea(points: List<ClassicMatPoint>): Double = points.indices.sumOf { i ->
        val a = points[i]
        val b = points[(i + 1) % points.size]
        a.x.value * b.y.value - b.x.value * a.y.value
    } / 2

    private fun assertBounds(points: List<ClassicMatPoint>, l: Double, t: Double, r: Double, b: Double) {
        assertTrue(points.size >= 4)
        assertEquals(l, points.minOf { it.x.value }, 0.0)
        assertEquals(t, points.minOf { it.y.value }, 0.0)
        assertEquals(r, points.maxOf { it.x.value }, 0.0)
        assertEquals(b, points.maxOf { it.y.value }, 0.0)
    }

    private fun scene(matPresent: Boolean = true, rgb: (Int, Int) -> Int): ClassicMatResult =
        ClassicMatSegmenter.segment(420, 340, IntArray(420 * 340) { rgb(it % 420, it / 420) }, matPresent)

    private companion object {
        const val MAT = 0x232323
        const val CLOTH = 0xa55425
    }
}
