package com.onelastcut.speech

import com.onelastcut.core.model.SpokenArg
import com.onelastcut.core.model.SpokenText
import com.onelastcut.core.model.TapeDistance
import com.onelastcut.core.model.TapeUnit
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TapeTextRendererTest {
    @Test
    fun `a mark says the piece, both distances and the point as a tailor says them`() {
        val text = rendered("tape.mark.upper", mark("front", "point.neck", 99, 34))
        assertEquals(
            "Front. Twelve and three eighths inches from the left edge. " +
                "Four and a quarter inches from the top edge. Mark the upper neck point.",
            text.english,
        )
        assertEquals(
            "फ़्रंट। बाएँ किनारे से 12 और तीन बटा आठ इंच। ऊपर के किनारे से सवा 4 इंच। ऊपर की तरफ़ नेक पॉइंट मार्क कीजिए।",
            text.hindi,
        )
    }

    @Test
    fun `Hindi halves and quarters use the words tailors use`() {
        val expected = mapOf(
            2 to "पाव", 4 to "आधा", 6 to "पौन", 8 to "1", 9 to "1 और एक बटा आठ", 10 to "सवा", 12 to "डेढ़",
            14 to "पौने 2", 20 to "ढाई", 34 to "सवा 4", 36 to "साढ़े 4", 38 to "पौने 5", 7 to "सात बटा आठ",
        )
        for ((eighths, words) in expected) {
            val hindi = rendered("tape.mark.centre", mark("back", "point.centre_neck", eighths, 8)).hindi
            assertContains(hindi, "बाएँ किनारे से $words इंच।")
        }
    }

    @Test
    fun `every key, piece, point and edge renders in both languages with nothing left unfilled`() {
        for (key in tapeSentences.keys) {
            for (piece in tapePieces.keys) {
                val cases = when {
                    key.startsWith("tape.mark.") -> tapePoints.keys.map { mark(piece, it, 99, 34) }
                    key == "tape.allowance" -> tapeEdges.keys.map { allowance(piece, it) }
                    else -> listOf(mapOf("name" to SpokenArg.Term(piece)))
                }
                for (args in cases) {
                    val text = rendered(key, args)
                    for (line in listOf(text.english, text.hindi)) assertFalse('{' in line || '}' in line, line)
                    assertTrue(text.english.all { it.code < 128 }, text.english)
                    assertTrue(text.hindi.none { it in 'a'..'z' || it in 'A'..'Z' }, text.hindi)
                }
            }
        }
    }

    @Test
    fun `edges that share a width are listed together`() {
        val text = rendered("tape.allowance", allowance("front", "edge.neck", "edge.armhole"))
        assertContains(text.english, "Add half an inch outside the stitching line at the neck and armhole.")
        assertContains(text.hindi, "नेक और आर्महोल पर सिलाई की लाइन से आधा इंच बाहर")
    }

    @Test
    fun `an unknown name, a missing distance or a leftover argument is refused`() {
        fun wrong(key: String, args: Map<String, SpokenArg>) =
            assertIs<MarkingTextResult.IncorrectArguments>(renderMarkingText(SpokenText(key, args))).argument
        val good = mark("front", "point.neck", 99, 34)
        assertEquals("name", wrong("tape.mark.upper", good + ("name" to SpokenArg.Term("collar"))))
        assertEquals("mark", wrong("tape.mark.upper", good + ("mark" to SpokenArg.Term("point.nowhere"))))
        assertEquals("across", wrong("tape.mark.upper", good - "across"))
        val metric = SpokenArg.Distance(TapeDistance(300, TapeUnit.MILLIMETRE))
        assertEquals("along", wrong("tape.mark.upper", good + ("along" to metric)))
        assertEquals("offset", wrong("tape.join.neck", mapOf("name" to SpokenArg.Term("front"), "offset" to metric)))
        assertEquals("edge1", wrong("tape.allowance", allowance("front")))
        assertIs<MarkingTextResult.UnsupportedKey>(renderMarkingText(SpokenText("tape.fold")))
    }

    private fun rendered(key: String, args: Map<String, SpokenArg>) =
        assertIs<MarkingTextResult.Rendered>(renderMarkingText(SpokenText(key, args)))

    private fun eighths(count: Int) = SpokenArg.Distance(TapeDistance(count, TapeUnit.EIGHTH_INCH))

    private fun mark(piece: String, point: String, along: Int, across: Int) = mapOf(
        "name" to SpokenArg.Term(piece), "mark" to SpokenArg.Term(point), "point" to SpokenArg.Count(1),
        "along" to eighths(along), "across" to eighths(across),
    )

    private fun allowance(piece: String, vararg edges: String) =
        mapOf("name" to SpokenArg.Term(piece), "offset" to eighths(4)) +
            edges.mapIndexed { i, edge -> "edge${i + 1}" to SpokenArg.Term(edge) }
}
