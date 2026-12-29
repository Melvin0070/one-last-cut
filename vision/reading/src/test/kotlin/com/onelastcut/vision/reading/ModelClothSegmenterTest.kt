package com.onelastcut.vision.reading

import com.onelastcut.core.model.CaptureMode
import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.ReadHints
import com.onelastcut.core.model.Refused
import com.onelastcut.core.model.fakes.Canned
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** Drawn crops and a drawn mask, so nothing here says how well MobileSAM reads. */
class ModelClothSegmenterTest {
    // 1024 px square: one encoder pixel per crop pixel and 4 px per mask cell.
    private val side = 1024
    private val mat = 0x286e46
    private val cloth = 0xb45a78
    private val motif = 0x5a8268 // 17 from the mat: over the limit of 10, under half the cloth's 74.

    private fun crop(paint: (Int, Int) -> Int?) = IntArray(side * side) {
        val (x, y) = it % side to it / side
        paint(x, y) ?: if (x in 200 until 800 && y in 240 until 760) cloth else mat
    }

    /** What MobileSAM does with a cloth that has cut-outs: one filled shape. */
    private fun filled(slope: Float = 6f) = FakeSam { candidate, u, v ->
        val inside = minOf(minOf(u - 50, 199 - u), minOf(v - 60, 189 - v))
        if (candidate == 2) (slope * (inside + 0.5f)).coerceIn(-12f, 12f) else -9f
    }

    private suspend fun read(rgb: IntArray, fake: FakeSam = filled()) =
        ModelClothSegmenter(fake, fakeAbi) {}.segment(side, side, rgb, matPresent = true)

    @Test
    fun aPlainClothGivesTheMasksOutlineWithItsResolutionAsUncertainty() = runTest {
        val outline = assertIs<ModelClothResult.Outline>(read(crop { _, _ -> null }))
        val xs = outline.shape.outer.map { it.x.value }
        val ys = outline.shape.outer.map { it.y.value }
        for ((found, drawn) in listOf(xs.min() to 100.0, xs.max() to 400.0, ys.min() to 120.0, ys.max() to 380.0)) {
            assertTrue(abs(found - drawn) <= 0.5, "$found for $drawn")
        }
        assertTrue(outline.shape.holes.isEmpty() && outline.shape.skipped.isEmpty(), "${outline.shape.skipped}")
        // A 2 mm cell and the 2.5 mm every classic edge carries.
        assertEquals(4.5, outline.uncertainty.value)
    }

    @Test
    fun aCutOutTheMaskFilledIsFoundByTheMatShowingThrough() = runTest {
        val rgb = crop { x, y -> if (x in 400 until 480 && y in 400 until 500) mat else null }
        val shape = assertIs<ModelClothResult.Outline>(read(rgb)).shape
        val hole = shape.holes.single()
        assertTrue(abs(hole.minOf { it.x.value } - 200) <= 0.5 && abs(hole.maxOf { it.y.value } - 250) <= 0.5)
        assertTrue(shape.skipped.isEmpty())
    }

    @Test
    fun slitsNicksAndDoubtfulAreasAreAllPutToTheTailor() = runTest {
        val slit = assertIs<ModelClothResult.Outline>(
            read(crop { x, y -> if (x in 500 until 504 && y in 400 until 500) mat else null }),
        ).shape.skipped.single()
        assertEquals(SkippedKind.CLOSED_GAP, slit.kind)
        assertEquals(ClassicMatPoint(Mm(250.0), Mm(200.0)), slit.topLeft)

        val small = assertIs<ModelClothResult.Outline>(
            read(crop { x, y -> if (x in 500 until 530 && y in 400 until 430) mat else null }),
        ).shape.skipped.single()
        assertEquals(SkippedKind.SMALL_HOLE, small.kind)

        val doubtful = assertIs<ModelClothResult.Outline>(
            read(crop { x, y -> if (x in 400 until 500 && y in 400 until 500) motif else null }),
        ).shape
        assertEquals(SkippedKind.UNCLEAR, doubtful.skipped.single().kind)
        assertTrue(doubtful.holes.isEmpty())

        // The mask runs straight across a notch in the edge. A big one is a cut-out, a small one is asked about.
        val big = assertIs<ModelClothResult.Outline>(
            read(crop { x, y -> if (x in 500 until 560 && y < 300) mat else null }),
        ).shape
        assertTrue(big.holes.single().maxOf { it.y.value } >= 149.5)
        val nick = assertIs<ModelClothResult.Outline>(
            read(crop { x, y -> if (x in 500 until 530 && y < 280) mat else null }),
        ).shape.skipped.single()
        assertTrue(nick.bottomRight.y.value >= 139.5, "$nick")
    }

    @Test
    fun aBlurredMaskGivesAWiderUncertaintyAndThenARefusal() = runTest {
        val sharp = assertIs<ModelClothResult.Outline>(read(crop { _, _ -> null }))
        // 0.3 to 0.7 spans 1.7 logits: 2.8 cells of 2 mm at this slope, and 5.6 cells at half of it.
        val soft = assertIs<ModelClothResult.Outline>(read(crop { _, _ -> null }, filled(slope = 0.6f)))
        assertTrue(soft.uncertainty.value >= sharp.uncertainty.value + 3, "${soft.uncertainty}")
        val vague = assertIs<ModelClothResult.Refusal>(read(crop { _, _ -> null }, filled(slope = 0.3f)))
        assertEquals(ModelClothFault.EDGE_UNCLEAR, vague.fault)
    }

    @Test
    fun nothingIsReadWhereOpeningsCouldNotBeSeen() = runTest {
        val striped = crop { x, y -> if (y / 20 % 2 == 0 && (x < 100 || x > 900)) 0xf0f0f0 else null }
        assertEquals(ModelClothFault.NEEDS_MAT, assertIs<ModelClothResult.Refusal>(read(striped)).fault)
        val same = crop { x, y -> if (x in 200 until 800 && y in 240 until 760) 0x2c724a else null }
        assertEquals(ModelClothFault.LOW_CONTRAST, assertIs<ModelClothResult.Refusal>(read(same)).fault)
        val unconfirmed = ModelClothSegmenter(filled(), fakeAbi) {}
            .segment(side, side, crop { _, _ -> null }, matPresent = false)
        assertEquals(ModelClothResult.Refusal(ModelClothFault.NEEDS_MAT), unconfirmed)
    }

    @Test
    fun aSecondLookThatFindsOtherClothIsAmbiguous() = runTest {
        var decodes = 0
        val moving = FakeSam { candidate, u, v ->
            if (candidate == 0 && u == 0 && v == 0) decodes++
            val right = if (decodes > 1) 150 else 199
            if (candidate == 2 && u in 50..right && v in 60..189) 9f else -9f
        }
        val result = assertIs<ModelClothResult.Refusal>(read(crop { _, _ -> null }, moving))
        assertEquals(ModelClothFault.OUTLINE_AMBIGUOUS, result.fault)
    }

    @Test
    fun theReaderCarriesTheSameLimitsAsTheClassicOne() = runTest {
        fun reader(rgb: IntArray, fake: FakeSam = filled()) = ModelClothReader(
            { ClassicRasterCrop(Mm(10.0), Mm(900.0), side, side, rgb) },
            fake, fakeAbi,
        ) {}
        val hints = ReadHints(CaptureMode.AI, null, matPresent = true, plannedLayout = null)
        val record = assertIs<ClothRecord>(reader(crop { _, _ -> null }).read(Canned.plan, hints))
        assertEquals(CaptureMode.AI, record.captureMode)
        assertTrue(record.outline.uncertainty.all { it.value == 4.5 })
        assertTrue(abs(record.outline.vertices.maxOf { it.y.value } - 780) <= 0.5)
        val slit = crop { x, y -> if (x in 500 until 504 && y in 400 until 500) mat else null }
        val refusals = mapOf(
            "ai_read.unconfirmed_gaps" to reader(slit).read(Canned.plan, hints),
            "ai_read.wrong_mode" to
                reader(slit).read(Canned.plan, hints.copy(mode = CaptureMode.CLASSIC)),
            "ai_read.model_failed" to
                reader(slit, FakeSam(status = "failed:closed") { _, _, _ -> 0f }).read(Canned.plan, hints),
        )
        for ((key, result) in refusals) assertEquals(key, assertIs<Refused>(result).cause.textKey)
    }
}
