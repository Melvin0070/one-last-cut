package com.onelastcut.vision.reading

import com.onelastcut.core.model.ClothEdgeId
import com.onelastcut.core.model.Mm
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BorderProfilerTest {
    private val top = StraightEdge(ClothEdgeId("top"), 50.0, 50.0, 1350.0, 50.0)
    private val left = StraightEdge(ClothEdgeId("left"), 50.0, 850.0, 50.0, 50.0)

    // Bordered test piece: 650 x 400 mm cloth with a 60 mm band (120 px) along the top edge.
    private fun piece(band: (Int, Int) -> Boolean = { _, y -> y < 170 }): ReadingCrop {
        val w = 1400
        val h = 900
        val rgb = IntArray(w * h)
        val cloth = BooleanArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                val inside = x in 50 until 1350 && y in 50 until 850
                cloth[i] = inside
                rgb[i] = when {
                    !inside -> 0x232323
                    band(x, y) -> 0xb8860b
                    else -> 0x7a1f3d
                }
            }
        }
        return ReadingCrop(w, h, rgb, cloth)
    }

    @Test
    fun correctBandOnTheBorderedPiece() {
        val logs = mutableListOf<BorderProfileLog>()
        val found = BorderProfiler { logs += it }.propose(piece(), listOf(top, left))
        val c = found.single()
        assertIs<BorderCandidate.Single>(c)
        assertEquals(ClothEdgeId("top"), c.edge.id)
        assertEquals(60.0, c.widthMm, 1.0)
        assertEquals(BorderProfileLog(2, 1, logs.single().elapsedMs), logs.single())
    }

    @Test
    fun agreementIsStrongAndDisagreementShowsBoth() {
        val p = BorderProfiler {}
        assertIs<BorderCandidate.Strong>(p.propose(piece(), listOf(top), mapOf(top.id to 62.0)).single())
        val d = p.propose(piece(), listOf(top), mapOf(top.id to 90.0)).single()
        assertIs<BorderCandidate.Disagree>(d)
        assertEquals(90.0, d.aiMm)
        // A model-only band still becomes a candidate, but only within the 20 to 200 mm range.
        assertIs<BorderCandidate.Single>(p.propose(piece(), listOf(left), mapOf(left.id to 40.0)).single())
        assertTrue(p.propose(piece(), listOf(left), mapOf(left.id to 400.0)).isEmpty())
    }

    @Test
    fun aSlantedInnerLineIsNotABand() {
        // The inner boundary drifts from 40 mm to 100 mm along the edge.
        val slanted = piece { x, y -> y < 130 + (x - 50) * 120 / 1300 }
        assertNull(BorderProfiler {}.propose(slanted, listOf(top)).singleOrNull())
    }

    @Test
    fun onlyConfirmedBandsReachTheRecord() {
        val review = BorderReview(BorderProfiler {}.propose(piece(), listOf(top), mapOf(top.id to 90.0)))
        assertTrue(review.bands().isEmpty())
        assertEquals(listOf(top.id), review.pending)
        assertFailsWith<IllegalArgumentException> { review.confirm(top.id, 75.0) }
        review.confirm(top.id, 90.0)
        val band = review.bands().single()
        assertTrue(band.confirmed)
        assertEquals(Mm(90.0), band.width)
        // Edge at 25 mm (50 px) plus the 90 mm band.
        assertEquals(Mm(115.0), band.band.vertices[2].y)
        review.reject(top.id)
        assertTrue(review.bands().isEmpty())
    }

    @Test
    fun widthShownInInches() {
        assertEquals("2 3/8 in", borderWidthInches(60.0))
        assertEquals("1 in", borderWidthInches(25.4))
        assertEquals("3/4 in", borderWidthInches(19.05))
    }
}
