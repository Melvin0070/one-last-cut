package com.onelastcut.speech

import com.onelastcut.core.model.SpokenArg
import com.onelastcut.core.model.SpokenText
import com.onelastcut.core.model.TapeUnit

/** Renders authoritatively supplied text arguments, not a verification of the marking plan. */
fun renderMarkingText(text: SpokenText): MarkingTextResult {
    val key = text.textKey
    if (key.startsWith("tape.")) return renderTapeText(text)
    if (key.startsWith("chalk.")) return renderChalkText(text)
    if (key in pendingGuidance) return MarkingTextResult.PendingGuidance(key)
    val fields = when (key) {
        "mark.reference.flat_square" -> emptyList()
        "fold.lengthwise" -> listOf("width")
        "point.along_border" -> listOf("length")
        "anchor.flat_border_selvedge", "anchor.flat_polygon_square", "anchor.fold_reference",
        "anchor.selvedge_reference",
        -> pieceFields + axes
        "mark.corner", "mark.flat_polygon.seam_vertex", "mark.flat_polygon.cut_vertex" -> pieceFields + axes + "point"
        "mark.flat_polygon.close_seam", "mark.flat_polygon.close_cut", "cut.flat_polygon",
        "cut.flat_rectangle",
        -> pieceFields
        in allowanceDirections -> pieceFields + listOf("fromPoint", "toPoint", "offset")
        else -> return MarkingTextResult.UnsupportedKey(key)
    }
    for (field in fields) {
        if (!validArgument(key, field, text.args[field])) return MarkingTextResult.IncorrectArguments(key, field)
    }
    val extra = (text.args.keys - fields.toSet()).minOrNull()
    if (extra != null) return MarkingTextResult.IncorrectArguments(key, extra)
    val side = allowanceDirections[key]
    if (side != null) {
        if (text.args["fromPoint"] != SpokenArg.Count(side.from)) {
            return MarkingTextResult.IncorrectArguments(key, "fromPoint")
        }
        if (text.args["toPoint"] != SpokenArg.Count(side.to)) {
            return MarkingTextResult.IncorrectArguments(key, "toPoint")
        }
    }
    val args = Wording(text.args)
    return MarkingTextResult.Rendered(args.sentence(key, Language.EN), args.sentence(key, Language.HI))
}

private val pendingGuidance = setOf(
    // §6 describes the schemes, but #28 has not established argument schemas for these instructions.
    "fold.gate", "fold.strip_then_fold", "reference.cross_line",
    // §8.1 DraftPoint classification does not specify executable MarkingStep arguments.
    "mark.curve_point", "mark.dart_apex", "mark.dart_intake", "mark.notch", "mark.split",
    // Illustrative model fakes do not identify the actual seam or verified cut path.
    "allowance.side", "cut.piece",
)
private val pieceFields = listOf("piece", "name")
private val axes = listOf("along", "across")

private data class PairText(val english: String, val hindi: String) {
    operator fun get(language: Language) = if (language == Language.EN) english else hindi
}

private enum class Language { EN, HI }

private val pieceNames = mapOf(
    "back" to PairText("back", "बैक"),
    "front" to PairText("front", "फ़्रंट"),
    "sleeve" to PairText("sleeve", "स्लीव"),
    "sleeves" to PairText("sleeves", "स्लीव"),
    "binding" to PairText("binding", "बाइंडिंग"),
    "patti" to PairText("patti", "पट्टी"),
    "panel" to PairText("panel", "पैनल"),
    "piece.strip" to PairText("strip", "स्ट्रिप"),
    "piece.sleeve" to PairText("sleeve", "स्लीव"),
)

private data class RectangleSide(val from: Int, val to: Int, val direction: PairText)

private val allowanceDirections = mapOf(
    "allowance.flat_rectangle.minus_along" to RectangleSide(1, 4, PairText("toward the border", "बॉर्डर की ओर")),
    "allowance.flat_rectangle.plus_along" to RectangleSide(2, 3, PairText("away from the border", "बॉर्डर से दूर")),
    "allowance.flat_rectangle.minus_across" to RectangleSide(1, 2, PairText("toward the selvedge", "सेल्वेज की ओर")),
    "allowance.flat_rectangle.plus_across" to RectangleSide(4, 3, PairText("away from the selvedge", "सेल्वेज से दूर")),
)

private fun validArgument(key: String, field: String, arg: SpokenArg?): Boolean = when (field) {
    "name" -> arg is SpokenArg.Term && arg.textKey in pieceNames
    "piece" -> arg is SpokenArg.Count && arg.value > 0
    "point" -> arg is SpokenArg.Count && arg.value > 0 && (key != "mark.corner" || arg.value <= 4)
    "fromPoint", "toPoint" -> arg is SpokenArg.Count && arg.value in 1..4
    else ->
        arg is SpokenArg.Distance && arg.value.unit == TapeUnit.EIGHTH_INCH && arg.value.count >= 0 &&
            (key != "anchor.fold_reference" || field != "across" || arg.value.count == 0) &&
            (field != "width" || arg.value.count > 0)
}

private class Wording(private val args: Map<String, SpokenArg>) {
    private fun count(field: String) = (args.getValue(field) as SpokenArg.Count).value
    private fun tape(field: String, lang: Language) =
        distance((args.getValue(field) as SpokenArg.Distance).value.count, lang)
    private fun piece(lang: Language): String {
        val name = pieceNames.getValue((args.getValue("name") as SpokenArg.Term).textKey)[lang]
        return if (lang == Language.EN) "Piece ${count("piece")}, $name" else "पीस ${count("piece")}, $name"
    }

    fun sentence(key: String, lang: Language): String = when (key) {
        "mark.reference.flat_square" -> pick(
            lang, "Lay the cloth flat. Use the border and selvedge that meet at a right angle as the reference edges.",
            "कपड़ा सपाट रखिए। समकोण पर मिलने वाले बॉर्डर और सेल्वेज को रेफ़रेंस किनारे मानिए।",
        )
        "fold.lengthwise" -> pick(
            lang,
            "Fold the cloth selvedge to selvedge, right side inside. " +
                "The fold is ${tape("width", lang)} from the selvedge.",
            "कपड़े को सेल्वेज से सेल्वेज मिलाकर फ़ोल्ड कीजिए, सीधी तरफ़ अंदर। " +
                "फ़ोल्ड सेल्वेज से ${tape("width", lang)} पर है।",
        )
        "point.along_border" -> pick(
            lang, "The hem runs along the border for ${tape("length", lang)}.",
            "हेम बॉर्डर के साथ ${tape("length", lang)} चलेगा।",
        )
        "anchor.fold_reference" -> pick(
            lang,
            "${piece(lang)}, on the fold. Along the fold, from the chalk line, measure ${tape("along", lang)}. " +
                "Mark the top corner.",
            "${piece(lang)}, फ़ोल्ड पर। फ़ोल्ड के साथ चॉक लाइन से ${tape("along", lang)} नापिए। " +
                "टॉप कॉर्नर का निशान लगाइए।",
        )
        "anchor.selvedge_reference" -> pick(
            lang,
            "${piece(lang)}, through both layers. " +
                "Along the selvedge, from the chalk line, measure ${tape("along", lang)}. " +
                "From the selvedge, measure ${tape("across", lang)} in. This is the hem corner.",
            "${piece(lang)}, दोनों लेयर एक साथ। सेल्वेज के साथ चॉक लाइन से ${tape("along", lang)} नापिए। " +
                "सेल्वेज से ${tape("across", lang)} अंदर नापिए। यह हेम का कॉर्नर है।",
        )
        "anchor.flat_border_selvedge", "anchor.flat_polygon_square" -> pick(
            lang,
            "${piece(lang)}. Measure ${tape("along", lang)} in from the border, parallel to the selvedge, " +
                "and ${tape("across", lang)} in from the selvedge, parallel to the border. " +
                "Mark the reference corner for this piece.",
            "${piece(lang)}। बॉर्डर से ${tape("along", lang)} अंदर, सेल्वेज के समानांतर, और " +
                "सेल्वेज से ${tape("across", lang)} अंदर, बॉर्डर के समानांतर नापिए। " +
                "इस पीस का रेफ़रेंस कॉर्नर मार्क कीजिए।",
        )
        "mark.corner", "mark.flat_polygon.seam_vertex", "mark.flat_polygon.cut_vertex" -> point(key, lang)
        "mark.flat_polygon.close_seam" -> closePolygon(PairText("seam", "सीम"), lang)
        "mark.flat_polygon.close_cut" -> closePolygon(PairText("cut", "कट"), lang)
        "cut.flat_polygon" -> pick(lang, "${piece(lang)}. Cut on the cut line.", "${piece(lang)}। कट लाइन पर काटिए।")
        "cut.flat_rectangle" -> pick(
            lang, "${piece(lang)}. Extend the four allowance lines to meet at the corners. Cut on those lines.",
            "${piece(lang)}। चारों अलाउंस लाइनों को कॉर्नर पर मिलने तक बढ़ाइए। उन्हीं लाइनों पर काटिए।",
        )
        else -> allowance(allowanceDirections.getValue(key).direction[lang], lang)
    }

    private fun point(key: String, lang: Language): String {
        val label = when (key) {
            "mark.corner" -> PairText("seam corner", "सीम का कॉर्नर")
            "mark.flat_polygon.seam_vertex" -> PairText("seam point", "सीम का पॉइंट")
            else -> PairText("cut point", "कट का पॉइंट")
        }[lang]
        return pick(
            lang,
            "${piece(lang)}. From its reference corner, measure ${tape("along", lang)} parallel to the selvedge, " +
                "away from the border, and ${tape("across", lang)} parallel to the border, away from the selvedge. " +
                "Mark $label ${count("point")}.",
            "${piece(lang)}। इसके रेफ़रेंस कॉर्नर से ${tape("along", lang)} सेल्वेज के समानांतर बॉर्डर से दूर, और " +
                "${tape("across", lang)} बॉर्डर के समानांतर सेल्वेज से दूर नापिए। " +
                "$label ${count("point")} मार्क कीजिए।",
        )
    }

    private fun closePolygon(line: PairText, lang: Language) = pick(
        lang,
        "${piece(lang)}. Join the ${line[lang]} points in number order with straight lines. " +
            "Join the last to the first.",
        "${piece(lang)}। ${line[lang]} के पॉइंट नंबर के क्रम में सीधी लाइनों से जोड़िए। " +
            "आख़िरी पॉइंट को पहले से जोड़िए।",
    )

    private fun allowance(direction: String, lang: Language) = pick(
        lang,
        "${piece(lang)}. Draw the allowance line parallel to the seam between corners ${count("fromPoint")} and " +
            "${count("toPoint")}, ${tape("offset", lang)} $direction from that seam.",
        "${piece(lang)}। कॉर्नर ${count("fromPoint")} और ${count("toPoint")} के बीच की सीम से " +
            "$direction ${tape("offset", lang)} पर सीम के समानांतर अलाउंस लाइन खींचिए।",
    )
}

private fun pick(lang: Language, en: String, hi: String) = if (lang == Language.EN) en else hi

private val englishFractions = listOf(
    "", "one eighth", "a quarter", "three eighths", "a half", "five eighths", "three quarters", "seven eighths",
)
private val hindiFractions = listOf(
    "", "एक बटा आठ", "एक चौथाई", "तीन बटा आठ", "आधा", "पाँच बटा आठ", "तीन चौथाई", "सात बटा आठ",
)

private fun distance(eighths: Int, lang: Language): String {
    val whole = eighths / 8
    val remainder = eighths % 8
    if (lang == Language.HI) {
        val fraction = hindiFractions[remainder]
        return when {
            remainder == 0 -> "$whole इंच"
            whole == 0 -> "$fraction इंच"
            else -> "$whole और $fraction इंच"
        }
    }
    val fraction = englishFractions[remainder]
    return when {
        remainder == 0 -> "${englishInteger(whole)} ${if (whole == 1) "inch" else "inches"}"
        eighths == 4 -> "half an inch"
        whole == 0 -> "$fraction inch"
        else -> "${englishInteger(whole)} and $fraction inches"
    }
}

internal fun englishTape(eighths: Int) = distance(eighths, Language.EN)

private val smallNumbers = listOf(
    "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve",
    "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen",
)
private val tens = listOf("", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")

private fun englishInteger(n: Int): String = when {
    n < 20 -> smallNumbers[n]
    n < 100 -> tens[n / 10] + if (n % 10 == 0) "" else "-${smallNumbers[n % 10]}"
    n < 1000 -> scaledInteger(n, 100, "hundred")
    n < 1_000_000 -> scaledInteger(n, 1000, "thousand")
    else -> scaledInteger(n, 1_000_000, "million")
}

private fun scaledInteger(n: Int, scale: Int, unit: String): String {
    val remainder = n % scale
    return "${englishInteger(n / scale)} $unit" + if (remainder == 0) "" else " ${englishInteger(remainder)}"
}
