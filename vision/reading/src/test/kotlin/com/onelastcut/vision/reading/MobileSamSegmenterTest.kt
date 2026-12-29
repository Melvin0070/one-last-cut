package com.onelastcut.vision.reading

import com.onelastcut.core.model.InferenceStage
import com.onelastcut.core.model.ModelId
import com.onelastcut.ml.MobileSamAbi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class MobileSamSegmenterTest {
    /** Cells 50 to 149 across and 30 to 99 down, in candidate 2 only. */
    private fun rectangle(candidate: Int, u: Int, v: Int) =
        if (candidate == 2 && u in 50..149 && v in 30..99) 6f else -6f

    // 2048 x 1024 px: halved to 1024 x 512, so a mask cell is 8 crop px and rows 128 and down are padding.
    private val width = 2048
    private val height = 1024
    private val box = PromptBox(200.0, 100.0, 1800.0, 900.0)

    @Test
    fun missingModelRefusesWithoutRunning() = runTest {
        val fake = FakeSam(installed = false, logit = ::rectangle)
        val logs = mutableListOf<MobileSamCall>()
        val refusal = MobileSamSegmenter(fake, fakeAbi) { logs += it }.encode(16, 16, IntArray(256))
        val missing = assertIs<MobileSamResult.ModelNotInstalled>(refusal)
        assertEquals(listOf(ModelId.MOBILESAM_ENC, ModelId.MOBILESAM_DEC), missing.missing)
        assertEquals(0, fake.calls.size)
        assertEquals(0, logs.size)
    }

    @Test
    fun theImageGoesInAsPlanesUnderTheManifestsNameAndIsPaddedWithTheMeanColour() = runTest {
        val fake = FakeSam(logit = ::rectangle)
        // Left half pure red, right half blue 51.
        val rgb = IntArray(width * height) { if (it % width < width / 2) 0xff0000 else 0x000033 }
        assertNull(MobileSamSegmenter(fake, fakeAbi) {}.encode(width, height, rgb))
        val image = fake.calls.single().second.getValue("pixels")
        assertEquals(listOf(1, 3, 1024, 1024), image.shape)
        val v = image.values()
        fun at(channel: Int, x: Int, y: Int) = v.get((channel * 1024 + y) * 1024 + x)
        assertEquals(listOf(1f, 0f, 0f), (0..2).map { at(it, 0, 0) })
        assertEquals(listOf(0f, 0f, 0.2f), (0..2).map { at(it, 1023, 511) })
        for (y in listOf(512, 1023)) {
            assertEquals(listOf(0.485f, 0.456f, 0.406f), (0..2).map { at(it, 0, y) })
        }
    }

    /** Values from Pillow 13.0.0: `Image.fromarray(row).resize((1024, h), Image.BOX)` on the same drawn image. */
    @Test
    fun shrinkingMatchesTheToolThatMadeTheReference() {
        val (w, h) = 1810 to 1300
        val frame = ModelFrame(w, h)
        assertEquals(1024 to 735, frame.fittedWidth to frame.fittedHeight)
        val rgb = IntArray(w * h) {
            val (x, y) = it % w to it / w
            ((x * 7 + y * 3) % 256 shl 16) or ((x * y) % 256 shl 8) or ((x + 5 * y) % 256)
        }
        val image = modelImage(frame, rgb).asFloatBuffer()
        for ((spot, expected) in PILLOW) {
            val (x, y) = spot
            val got = (0..2).map { Math.round(image.get((it * 1024 + y) * 1024 + x) * 255) }
            assertEquals(expected, got, "$spot")
        }
    }

    @Test
    fun theBoxIsTwoLabelledCornersInEncoderPixelsAndTheMaskComesBackInCropPixels() = runTest {
        val fake = FakeSam(logit = ::rectangle)
        val logs = mutableListOf<MobileSamCall>()
        val sam = MobileSamSegmenter(fake, fakeAbi) { logs += it }
        sam.encode(width, height, IntArray(width * height))
        val mask = assertIs<MobileSamResult.Mask>(sam.decode(box))
        sam.decode(box)
        val inputs = fake.calls[1].second
        assertEquals(setOf("embedding", "xy", "kind"), inputs.keys)
        val xy = inputs.getValue("xy").values()
        assertEquals(listOf(100f, 50f, 900f, 450f), List(4) { xy.get(it) })
        val kind = inputs.getValue("kind").values()
        assertEquals(listOf(MobileSamAbi.BOX_TOP_LEFT, MobileSamAbi.BOX_BOTTOM_RIGHT), List(2) { kind.get(it) })

        assertEquals(0.95, mask.predictedIou, 1e-6)
        assertEquals(8.0, mask.cellPx)
        // Cells 50..149 are crop pixels 400 to 1199, and 30..99 are 240 to 799.
        for ((x, y, inside) in listOf(
            Triple(400, 500, true), Triple(399, 500, false), Triple(1199, 500, true), Triple(1200, 500, false),
            Triple(800, 240, true), Triple(800, 239, false), Triple(800, 799, true), Triple(800, 800, false),
        )) {
            assertEquals(inside, mask.maskAt(x, y) >= 0.5f, "$x,$y")
        }
        // Bilinear between cells rather than a step: the edge pixels are near one half.
        assertTrue(mask.maskAt(400, 500) < 0.8f && mask.maskAt(410, 500) > 0.99f)

        assertEquals(listOf(InferenceStage.ENCODE, InferenceStage.DECODE, InferenceStage.DECODE), logs.map { it.stage })
        assertEquals(listOf(0, 2, 2), logs.map { it.prompts })
        assertEquals(0.95, logs[1].figures?.maskIouPred ?: 0.0, 1e-6)
    }

    @Test
    fun foregroundInThePaddingIsIgnoredAndACandidateOutsideTheBoxIsPassedOver() = runTest {
        // Candidate 0 scores highest and reaches the crop's edge. Candidate 2 also marks the padding.
        val fake = FakeSam(scores = listOf(0.99f, 0.1f, 0.9f, 0.1f)) { candidate, u, v ->
            val beyond = candidate == 0 && u < 150 && v in 30..99
            val padding = candidate == 2 && v >= 128
            if (beyond || padding) 6f else rectangle(candidate, u, v)
        }
        val sam = MobileSamSegmenter(fake, fakeAbi) {}
        sam.encode(width, height, IntArray(width * height))
        assertEquals(0.9, assertIs<MobileSamResult.Mask>(sam.decode(box)).predictedIou, 1e-6)
    }

    @Test
    fun unusedSlotsArePaddedAndMorePromptsThanSlotsAreRefused() = runTest {
        val fake = FakeSam(logit = ::rectangle)
        val tap = PromptPoint(800.0, 500.0, onCloth = true)
        val two = MobileSamSegmenter(fake, fakeAbi) {}
        two.encode(width, height, IntArray(width * height))
        assertIs<MobileSamResult.ContractMismatch>(two.decode(box, listOf(tap)))
        assertEquals(1, fake.calls.size)
        val four = MobileSamSegmenter(fake, fakeAbi.copy(points = 4)) {}
        four.encode(width, height, IntArray(width * height))
        four.decode(box, listOf(tap))
        val kind = fake.calls.last().second.getValue("kind").values()
        assertEquals(listOf(2f, 3f, 1f, -1f), List(4) { kind.get(it) })
    }

    @Test
    fun aFailedRunIsNotReportedAsAWrongModel() = runTest {
        val fake = FakeSam(status = "failed:session_failed", logit = ::rectangle)
        val sam = MobileSamSegmenter(fake, fakeAbi) {}
        val failed = MobileSamResult.RunFailed(ModelId.MOBILESAM_ENC, "failed:session_failed")
        assertEquals(failed, sam.encode(16, 16, IntArray(256)))
        fake.status = "ok"
        sam.encode(width, height, IntArray(width * height))
        fake.status = "failed:thermal_severe"
        assertEquals(MobileSamResult.RunFailed(ModelId.MOBILESAM_DEC, "failed:thermal_severe"), sam.decode(box))
    }

    @Test
    fun aDecoderWithTheWrongShapeIsRefusedNotReinterpreted() = runTest {
        val fake = FakeSam(logit = ::rectangle).apply { maskShape = listOf(1, 256, 256, 4) }
        val sam = MobileSamSegmenter(fake, fakeAbi) {}
        sam.encode(width, height, IntArray(width * height))
        assertIs<MobileSamResult.ContractMismatch>(sam.decode(box))
        val other = fakeAbi.copy(embeddingOut = "image_embeddings")
        val renamed = MobileSamSegmenter(FakeSam(logit = ::rectangle), other) {}
        assertIs<MobileSamResult.ContractMismatch>(renamed.encode(16, 16, IntArray(256)))
    }

    @Test
    fun boxComesFromTheTagHull() {
        // Crop top-left at table (100, 900) mm; hull spans x 120..420, y 300..880.
        val box = promptBoxFromTagHull(120.0, 300.0, 420.0, 880.0, 100.0, 900.0)
        assertEquals(PromptBox(40.0, 40.0, 640.0, 1200.0), box)
    }

    private companion object {
        val PILLOW = mapOf(
            (0 to 0) to listOf(6, 1, 4),
            (1023 to 734) to listOf(172, 50, 110),
            (511 to 367) to listOf(82, 136, 56),
            (77 to 600) to listOf(45, 127, 69),
            (900 to 13) to listOf(204, 89, 174),
            (333 to 333) to listOf(4, 80, 209),
        )
    }
}
