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
        val result = HoleChecker({ logs += it }).checked(crop())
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
        }.checked(c)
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
            .checked(c)
        assertIs<HoleVerdict.Filled>(spill.single { it.prompt.x > 250 }.verdict)
    }

    @Test
    fun reviewKeepsUndecidedHolesAndHonoursTaps() {
        val review = HoleReview(HoleChecker({}).checked(crop()))
        assertEquals(2, review.pending.size, "the motif and the grey patch both need a tap")
        assertEquals(3, review.kept.size, "an unchecked hole is kept rather than read as cloth")
        val (motif, grey) = review.pending
        assertIs<HoleVerdict.Filled>(review.candidates[motif].verdict)
        review.reject(motif)
        assertEquals(listOf(grey), review.pending)
        review.reject(grey)
        assertEquals(1, review.kept.size)
        assertTrue(review.pending.isEmpty())
    }

    // A real cut-out over a bright floor tile or another cloth looks exactly like a printed motif.
    @Test
    fun aHoleOverADifferentBackgroundSurvivesWhenTheTailorConfirmsIt() {
        val review = HoleReview(HoleChecker({}).checked(crop()))
        val motif = review.pending.first()
        review.confirm(motif)
        assertTrue(review.candidates[motif] in review.kept)
        assertTrue(motif !in review.pending)
    }

    @Test
    fun aRegionTheDecodeFillsAlsoWaitsForTheTailor() {
        val review = HoleReview(HoleChecker({}) { p -> BooleanArray(400 * 300) { p.x < 0 } }.checked(crop()))
        val grey = review.candidates.indexOfFirst { it.prompt.x > 250 }
        assertEquals(0.0, assertIs<HoleVerdict.Filled>(review.candidates[grey].verdict).decodeIou)
        assertTrue(grey in review.pending)
        assertTrue(review.candidates[grey] in review.kept)
    }

    @Test
    fun regionsUnderFourSquareCentimetresAreReturnedNotDropped() {
        val speck = assertIs<HoleCheckResult.Checked>(HoleChecker({}).check(crop())).skipped.single()
        assertEquals(SkippedKind.SMALL_HOLE, speck.kind)
        assertEquals(25.0, speck.areaMm2)
        assertEquals(50.0 to 100.0, speck.topLeft.x.value to speck.topLeft.y.value)
        assertEquals(55.0 to 105.0, speck.bottomRight.x.value to speck.bottomRight.y.value)
    }

    // Two cloth pixels touching only at a corner leave the hole's outline with no simple polygon there.
    private fun pinched(holeX: Int): ReadingCrop {
        val c = crop()
        for (i in listOf(90 * c.width + holeX, 91 * c.width + holeX + 1)) {
            c.rgb[i] = CLOTH
            c.cloth[i] = true
        }
        return c
    }

    @Test
    fun untraceableCutOutRefusesInsteadOfVanishing() {
        val result = HoleChecker({ logs += it }).check(pinched(holeX = 60))
        assertIs<HoleCheckResult.UntraceableHole>(result)
        assertTrue(result.action.isNotBlank())
        assertEquals(HoleCheckLog(0, 0, 0, logs.single().elapsedMs, untraceableHole = true), logs.single())
    }

    @Test
    fun untraceableInconclusiveHoleRefusesWithoutSpendingADecode() {
        var decodes = 0
        val checker = HoleChecker({ logs += it }) {
            decodes++
            null
        }
        assertIs<HoleCheckResult.UntraceableHole>(checker.check(pinched(holeX = 260)))
        assertEquals(0, decodes)
        assertEquals(HoleCheckLog(2, 0, 0, logs.single().elapsedMs, untraceableHole = true), logs.single())
    }

    // Even a region the colour check would fill is refused: with no outline the tailor could not restore it.
    @Test
    fun untraceableMotifRefusesInsteadOfVanishing() {
        assertIs<HoleCheckResult.UntraceableHole>(HoleChecker({ logs += it }).check(pinched(holeX = 160)))
        assertTrue(logs.single().untraceableHole)
    }

    private fun HoleChecker.checked(crop: ReadingCrop): List<HoleCandidate> =
        assertIs<HoleCheckResult.Checked>(check(crop)).candidates

    private companion object {
        const val MAT = 0x232323
        const val CLOTH = 0xa55425
    }
}
