package com.onelastcut.speech

import com.onelastcut.core.model.SpokenArg
import com.onelastcut.core.model.SpokenText
import com.onelastcut.core.model.TapeDistance
import com.onelastcut.core.model.TapeUnit
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class MarkingTextRendererTest {
    @Test
    fun `every whole eighth stays exact with independent fraction expectations`() {
        val fractions = listOf(
            "zero inches" to "0 इंच",
            "one eighth inch" to "एक बटा आठ इंच",
            "a quarter inch" to "एक चौथाई इंच",
            "three eighths inch" to "तीन बटा आठ इंच",
            "half an inch" to "आधा इंच",
            "five eighths inch" to "पाँच बटा आठ इंच",
            "three quarters inch" to "तीन चौथाई इंच",
            "seven eighths inch" to "सात बटा आठ इंच",
            "one inch" to "1 इंच",
            "one and one eighth inches" to "1 और एक बटा आठ इंच",
            "one and a quarter inches" to "1 और एक चौथाई इंच",
            "one and three eighths inches" to "1 और तीन बटा आठ इंच",
            "one and a half inches" to "1 और आधा इंच",
            "one and five eighths inches" to "1 और पाँच बटा आठ इंच",
            "one and three quarters inches" to "1 और तीन चौथाई इंच",
            "one and seven eighths inches" to "1 और सात बटा आठ इंच",
        )
        fractions.forEachIndexed { eighths, (en, hi) ->
            val result = rendered("point.along_border", mapOf("length" to distance(eighths)))
            assertEquals("The hem runs along the border for $en.", result.english)
            assertEquals("हेम बॉर्डर के साथ $hi चलेगा।", result.hindi)
        }
        val large = rendered("point.along_border", mapOf("length" to distance(Int.MAX_VALUE)))
        assertContains(
            large.english,
            "two hundred sixty-eight million four hundred thirty-five thousand " +
                "four hundred fifty-five and seven eighths inches",
        )
        assertContains(large.hindi, "268435455 और सात बटा आठ इंच")
    }

    @Test
    fun `both flat producer schemas render both languages with the correct operation`() {
        val fixtures = listOf(
            Fixture("mark.reference.flat_square", emptyMap(), "meet at a right angle", "समकोण"),
            Fixture("anchor.flat_border_selvedge", piece + axes, "from the border", "बॉर्डर से"),
            Fixture("anchor.flat_polygon_square", piece + axes, "from the selvedge", "सेल्वेज से"),
            Fixture("mark.corner", piece + axes + point, "seam corner 3", "सीम का कॉर्नर 3"),
            Fixture("mark.flat_polygon.seam_vertex", piece + axes + point, "seam point 3", "सीम का पॉइंट 3"),
            Fixture("mark.flat_polygon.cut_vertex", piece + axes + point, "cut point 3", "कट का पॉइंट 3"),
            Fixture(
                "mark.flat_polygon.close_seam", piece, "seam points in number order", "सीम के पॉइंट नंबर के क्रम में",
            ),
            Fixture("mark.flat_polygon.close_cut", piece, "cut points in number order", "कट के पॉइंट नंबर के क्रम में"),
            Fixture("cut.flat_polygon", piece, "Cut on the cut line", "कट लाइन पर काटिए"),
            Fixture("cut.flat_rectangle", piece, "allowance lines", "अलाउंस लाइनों"),
            Fixture("allowance.flat_rectangle.minus_along", allowance(1, 4), "toward the border", "बॉर्डर की ओर"),
            Fixture("allowance.flat_rectangle.plus_along", allowance(2, 3), "away from the border", "बॉर्डर से दूर"),
            Fixture("allowance.flat_rectangle.minus_across", allowance(1, 2), "toward the selvedge", "सेल्वेज की ओर"),
            Fixture(
                "allowance.flat_rectangle.plus_across", allowance(4, 3), "away from the selvedge", "सेल्वेज से दूर",
            ),
        )
        for ((key, args, english, hindi) in fixtures) {
            val output = rendered(key, args)
            assertContains(output.english, english, message = key)
            assertContains(output.hindi, hindi, message = key)
            if ("along" in args) {
                assertContains(output.english, "one and three eighths inches")
                assertContains(output.english, "a quarter inch")
                assertContains(output.hindi, "1 और तीन बटा आठ इंच")
                assertContains(output.hindi, "एक चौथाई इंच")
            }
        }
    }

    @Test
    fun `documented fold and layered anchors preserve their conditions`() {
        val fold = rendered("fold.lengthwise", mapOf("width" to distance(176)))
        assertContains(fold.english, "right side inside")
        assertContains(fold.english, "twenty-two inches from the selvedge")
        assertContains(fold.hindi, "सेल्वेज से 22 इंच")
        val foldAnchor = rendered("anchor.fold_reference", piece + axes + ("across" to distance(0)))
        assertContains(foldAnchor.english, "on the fold")
        assertContains(foldAnchor.hindi, "फ़ोल्ड पर")
        val layered = rendered("anchor.selvedge_reference", piece + axes)
        assertContains(layered.english, "through both layers")
        assertContains(layered.hindi, "दोनों लेयर एक साथ")
    }

    @Test
    fun `flat anchor does not swap the cloth frame axes`() {
        for (key in listOf("anchor.flat_border_selvedge", "anchor.flat_polygon_square")) {
            val output = rendered(key, piece + axes)
            assertContains(output.english, "one and three eighths inches in from the border, parallel to the selvedge")
            assertContains(output.english, "a quarter inch in from the selvedge, parallel to the border")
            assertContains(output.hindi, "बॉर्डर से 1 और तीन बटा आठ इंच अंदर, सेल्वेज के समानांतर")
            assertContains(output.hindi, "सेल्वेज से एक चौथाई इंच अंदर, बॉर्डर के समानांतर")
        }
    }

    @Test
    fun `catalogued piece names stay trade words in both languages`() {
        for ((key, en, hi) in listOf(
            Triple("back", "back", "बैक"),
            Triple("front", "front", "फ़्रंट"),
            Triple("sleeve", "sleeve", "स्लीव"),
            Triple("sleeves", "sleeves", "स्लीव"),
            Triple("binding", "binding", "बाइंडिंग"),
            Triple("patti", "patti", "पट्टी"),
            Triple("panel", "panel", "पैनल"),
            Triple("piece.strip", "strip", "स्ट्रिप"),
            Triple("piece.sleeve", "sleeve", "स्लीव"),
        )) {
            val output = rendered("cut.flat_polygon", piece + ("name" to SpokenArg.Term(key)))
            assertEquals("Piece 2, $en. Cut on the cut line.", output.english)
            assertEquals("पीस 2, $hi। कट लाइन पर काटिए।", output.hindi)
        }
    }

    @Test
    fun `incorrect arguments refuse the whole text`() {
        fun reject(key: String, args: Map<String, SpokenArg>, argument: String) {
            assertEquals(
                MarkingTextResult.IncorrectArguments(key, argument),
                renderMarkingText(SpokenText(key, args)),
            )
        }
        val key = "anchor.flat_polygon_square"
        reject(key, piece + axes - "across", "across")
        reject(key, piece + axes + ("offset" to distance(0)), "offset")
        reject(key, piece + axes + ("along" to SpokenArg.Count(11)), "along")
        reject(key, piece + axes + ("name" to SpokenArg.Term("uncatalogued")), "name")
        reject(key, piece + axes + ("piece" to SpokenArg.Count(0)), "piece")
        reject(key, piece + axes + ("along" to distance(-1)), "along")
        reject("anchor.fold_reference", piece + axes, "across")
        reject("mark.corner", piece + axes + ("point" to SpokenArg.Count(5)), "point")
        reject("fold.lengthwise", mapOf("width" to distance(0)), "width")
        reject("allowance.flat_rectangle.minus_along", allowance(1, 2), "toPoint")
        reject("anchor.selvedge_reference", axes + ("piece" to SpokenArg.Term("piece.sleeve")), "piece")
        for (unit in listOf(TapeUnit.SIXTEENTH_INCH, TapeUnit.MILLIMETRE)) {
            reject("point.along_border", mapOf("length" to SpokenArg.Distance(TapeDistance(8, unit))), "length")
        }
    }

    @Test
    fun `unresolved guidance is distinguished from an unknown key`() {
        for (key in listOf(
            "fold.gate", "fold.strip_then_fold", "reference.cross_line", "mark.curve_point", "mark.dart_apex",
            "mark.dart_intake", "mark.notch", "mark.split", "allowance.side", "cut.piece",
        )) {
            assertEquals(MarkingTextResult.PendingGuidance(key), renderMarkingText(SpokenText(key)))
        }
        assertEquals(MarkingTextResult.UnsupportedKey("unknown"), renderMarkingText(SpokenText("unknown")))
    }

    private data class Fixture(val key: String, val args: Map<String, SpokenArg>, val en: String, val hi: String)

    private fun rendered(key: String, args: Map<String, SpokenArg>) =
        assertIs<MarkingTextResult.Rendered>(renderMarkingText(SpokenText(key, args)))

    private val piece = mapOf("piece" to SpokenArg.Count(2), "name" to SpokenArg.Term("panel"))
    private val axes = mapOf("along" to distance(11), "across" to distance(2))
    private val point = "point" to SpokenArg.Count(3)
    private fun allowance(from: Int, to: Int) = piece + mapOf(
        "fromPoint" to SpokenArg.Count(from), "toPoint" to SpokenArg.Count(to), "offset" to distance(5),
    )

    private fun distance(count: Int) = SpokenArg.Distance(TapeDistance(count, TapeUnit.EIGHTH_INCH))
}
