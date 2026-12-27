package com.onelastcut.vision.reading

import kotlin.math.abs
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
    fun aCleanClothSkipsNothing() {
        val straight = scene { x, y -> if (x in 80 until 340 && y in 80 until 260) CLOTH else MAT }
        assertEquals(emptyList(), (straight as ClassicMatResult.Outline).skipped)
        val turned = scene { x, y ->
            if (abs(3 * (x - 210) + (y - 170)) < 260 && abs(3 * (y - 170) - (x - 210)) < 260) CLOTH else MAT
        }
        assertEquals(emptyList(), (turned as ClassicMatResult.Outline).skipped)
    }

    @Test
    fun aThreeMillimetreSlitIsClosedAndReturnedWhereItLies() {
        val result = scene { x, y ->
            when {
                x in 190 until 196 && y in 120 until 200 -> MAT
                x in 80 until 340 && y in 80 until 260 -> CLOTH
                else -> MAT
            }
        } as ClassicMatResult.Outline
        assertTrue(result.holes.isEmpty())
        assertRegion(result.skipped.single(), SkippedKind.CLOSED_GAP, 95.0, 60.0, 98.0, 100.0, areaMm2 = 120.0)
    }

    @Test
    fun aSlitOpenToTheEdgeIsReturned() {
        val result = scene { x, y ->
            when {
                x in 190 until 196 && y < 150 -> MAT
                x in 80 until 340 && y in 80 until 260 -> CLOTH
                else -> MAT
            }
        } as ClassicMatResult.Outline
        assertRegion(result.skipped.single(), SkippedKind.CLOSED_GAP, 95.0, 40.0, 98.0, 75.0, areaMm2 = 105.0)
    }

    @Test
    fun aDiagonalHairlineIsOneRegion() {
        val result = scene { x, y ->
            when {
                x - 150 == y - 120 && x in 150 until 190 -> MAT
                x in 80 until 340 && y in 80 until 260 -> CLOTH
                else -> MAT
            }
        } as ClassicMatResult.Outline
        assertRegion(result.skipped.single(), SkippedKind.CLOSED_GAP, 75.0, 60.0, 95.0, 80.0, areaMm2 = 10.0)
    }

    @Test
    fun aThreeSquareCentimetreHoleIsReturnedWhereItLies() {
        val result = scene { x, y ->
            when {
                x in 200 until 240 && y in 140 until 170 -> MAT
                x in 80 until 340 && y in 80 until 260 -> CLOTH
                else -> MAT
            }
        } as ClassicMatResult.Outline
        assertTrue(result.holes.isEmpty())
        assertRegion(result.skipped.single(), SkippedKind.SMALL_HOLE, 100.0, 70.0, 120.0, 85.0, areaMm2 = 300.0)
    }

    @Test
    fun aSlitRunningOutOfAReportedCutOutIsReturned() {
        val result = scene { x, y ->
            when {
                x in 180 until 230 && y in 150 until 200 -> MAT
                x in 230 until 280 && y in 170 until 176 -> MAT
                x in 80 until 340 && y in 80 until 260 -> CLOTH
                else -> MAT
            }
        } as ClassicMatResult.Outline
        assertBounds(result.holes.single(), 90.0, 75.0, 115.0, 100.0)
        assertRegion(result.skipped.single(), SkippedKind.CLOSED_GAP, 115.0, 85.0, 140.0, 88.0, areaMm2 = 75.0)
    }

    // The outline's own 2.5 mm uncertainty already covers these; listing them would bury real slits.
    @Test
    fun aNickNoDeeperThanTheEdgeUncertaintyIsNotListed() {
        fun nick(depth: Int) = scene { x, y ->
            when {
                x in 190 until 194 && y < 80 + depth -> MAT
                x in 80 until 340 && y in 80 until 260 -> CLOTH
                else -> MAT
            }
        } as ClassicMatResult.Outline
        assertEquals(emptyList(), nick(depth = 5).skipped)
        assertEquals(1, nick(depth = 6).skipped.size)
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

    /** Exact in these noise-free scenes except for one raster pixel (0.5 mm) of edge placement. */
    private fun assertRegion(
        region: SkippedRegion,
        kind: SkippedKind,
        l: Double,
        t: Double,
        r: Double,
        b: Double,
        areaMm2: Double,
    ) {
        assertEquals(kind, region.kind)
        assertEquals(l, region.topLeft.x.value, 0.5)
        assertEquals(t, region.topLeft.y.value, 0.5)
        assertEquals(r, region.bottomRight.x.value, 0.5)
        assertEquals(b, region.bottomRight.y.value, 0.5)
        assertEquals(areaMm2, region.areaMm2, 1.0)
    }

    private fun scene(matPresent: Boolean = true, rgb: (Int, Int) -> Int): ClassicMatResult =
        ClassicMatSegmenter.segment(420, 340, IntArray(420 * 340) { rgb(it % 420, it / 420) }, matPresent)

    private companion object {
        const val MAT = 0x232323
        const val CLOTH = 0xa55425
    }
}
