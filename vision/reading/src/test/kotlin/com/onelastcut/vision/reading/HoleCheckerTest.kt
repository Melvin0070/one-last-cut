package com.onelastcut.vision.reading

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class HoleCheckerTest {
    private val logs = mutableListOf<HoleCheckLog>()

    // Post-cut scene: one real cut-out (mat shows), one dark motif, one inconclusive grey patch, one tiny gap.
    private fun crop(): ReadingCrop {
        val w = 400
        val h = 300
        val rgb = IntArray(w * h)
        val cloth = BooleanArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                val inCloth = x in 40 until 360 && y in 40 until 260
                val cutOut = x in 60 until 120 && y in 60 until 120
                val motif = x in 160 until 220 && y in 60 until 120
                val grey = x in 260 until 320 && y in 60 until 120
                val speck = x in 100 until 110 && y in 200 until 210
                rgb[i] = when {
                    !inCloth || cutOut || speck -> MAT
                    motif -> 0x101060
                    grey -> 0x484848
                    else -> CLOTH
                }
                cloth[i] = inCloth && !cutOut && !motif && !grey && !speck
            }
        }
        return ReadingCrop(w, h, rgb, cloth)
    }

    @Test
    fun findsTheCutOutAndFillsTheMotif() {
        val result = HoleChecker({ logs += it }).check(crop())
        assertEquals(3, result.size, "the 25 mm² speck is under 4 cm²")
        val cut = result.single { it.prompt.x < 150 }
        assertIs<HoleVerdict.Confirmed>(cut.verdict)
        assertEquals(900.0, cut.areaMm2)
        assertIs<HoleVerdict.Filled>(result.single { it.prompt.x in 150.0..230.0 }.verdict)
        val grey = result.single { it.prompt.x > 250 }.verdict
        assertIs<HoleVerdict.AskTailor>(grey)
        assertEquals(HoleCheckLog(3, 1, 1, logs.single().elapsedMs), logs.single())
    }

    @Test
    fun inconclusiveHoleUsesOnePointDecode() {
        val c = crop()
        val prompts = mutableListOf<HolePrompt>()
        val agree = HoleChecker({}) { p ->
            prompts += p
            BooleanArray(c.width * c.height) { (it % c.width) in 260 until 320 && (it / c.width) in 60 until 120 }
        }.check(c)
        assertEquals(1, prompts.size)
        assertEquals(289.5, prompts.single().x)
        val v = agree.single { it.prompt.x > 250 }.verdict
        assertIs<HoleVerdict.ModelCheck>(v)
        assertEquals(1.0, v.decodeIou)

        // A decode that spills onto the cloth means the patch is printed, not cut.
        val spill = HoleChecker({}) {
            BooleanArray(c.width * c.height) { i ->
                (i % c.width) in 250 until 330 &&
                    (i / c.width) in 60 until 120
            }
        }
            .check(c)
        assertIs<HoleVerdict.Filled>(spill.single { it.prompt.x > 250 }.verdict)
    }

    @Test
    fun reviewKeepsUndecidedHolesAndHonoursTaps() {
        val review = HoleReview(HoleChecker({}).check(crop()))
        assertEquals(1, review.pending.size)
        assertEquals(2, review.kept.size, "an unchecked hole is kept rather than read as cloth")
        review.reject(review.pending.single())
        assertEquals(1, review.kept.size)
        assertTrue(review.pending.isEmpty())
    }

    private companion object {
        const val MAT = 0x232323
        const val CLOTH = 0xa55425
    }
}
