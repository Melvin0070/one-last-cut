package com.onelastcut.speech

import com.onelastcut.core.model.SpokenArg
import com.onelastcut.core.model.SpokenText
import com.onelastcut.core.model.TapeUnit

/**
 * Text for the `tape.*` steps of the drafter's tape guide. Hindi is a draft for a native-speaker tailor (0016, O3);
 * halves and quarters use the words in the UX spec, section 8.4.
 */
internal fun renderTapeText(text: SpokenText): MarkingTextResult {
    val key = text.textKey
    val args = text.args
    fun wrong(field: String) = MarkingTextResult.IncorrectArguments(key, field)
    val sentence = tapeSentences[key] ?: return MarkingTextResult.UnsupportedKey(key)
    val edges = generateSequence(1) { it + 1 }.map { "edge$it" }.takeWhile { it in args }.toList()
    val fields = when {
        key.startsWith("tape.mark.") -> listOf("name", "along", "across", "mark", "point")
        key == "tape.allowance" -> listOf("name", "offset") + edges.ifEmpty { listOf("edge1") }
        else -> listOf("name")
    }
    fields.firstOrNull { !validTapeArgument(it, args[it]) }?.let { return wrong(it) }
    (args.keys - fields.toSet()).minOrNull()?.let { return wrong(it) }

    fun words(field: String, table: Map<String, Pair<String, String>>) =
        table.getValue((args.getValue(field) as SpokenArg.Term).textKey)
    fun tape(field: String): Pair<String, String> {
        val count = (args.getValue(field) as SpokenArg.Distance).value.count
        return englishTape(count) to hindiTape(count)
    }
    val values = fields.filterNot { it == "point" || it.startsWith("edge") }.associateWith {
        when (it) {
            "name" -> words(it, tapePieces)
            "mark" -> words(it, tapePoints)
            else -> tape(it)
        }
    }.toMutableMap()
    if (edges.isNotEmpty()) {
        val named = edges.map { words(it, tapeEdges) }
        values["edges"] = named.map { it.first }.joined("and") to named.map { it.second }.joined("और")
    }
    fun fill(template: String, pick: (Pair<String, String>) -> String) =
        values.entries.fold(template) { line, (field, words) -> line.replace("{$field}", pick(words)) }
    return MarkingTextResult.Rendered(
        fill(sentence.first) { it.first }.replace(sentenceStart) { it.value.uppercase() },
        fill(sentence.second) { it.second },
    )
}

/** The words for a piece or a point named by a tape step, for a heading beside its distances. */
fun renderTapeTerm(term: SpokenArg.Term): MarkingTextResult {
    val words = tapePieces[term.textKey] ?: tapePoints[term.textKey]
        ?: return MarkingTextResult.UnsupportedKey(term.textKey)
    return MarkingTextResult.Rendered(words.first, words.second)
}

private fun validTapeArgument(field: String, arg: SpokenArg?): Boolean = when (field) {
    "name" -> arg is SpokenArg.Term && arg.textKey in tapePieces
    "mark" -> arg is SpokenArg.Term && arg.textKey in tapePoints
    "point" -> arg is SpokenArg.Count && arg.value > 0
    "along", "across", "offset" ->
        arg is SpokenArg.Distance && arg.value.unit == TapeUnit.EIGHTH_INCH &&
            arg.value.count >= (if (field == "offset") 1 else 0)
    else -> arg is SpokenArg.Term && arg.textKey in tapeEdges
}

private fun List<String>.joined(and: String) =
    if (size < 2) joinToString() else dropLast(1).joinToString() + " $and " + last()

private val sentenceStart = Regex("(^|\\. )[a-z]")

internal val tapePieces = mapOf(
    "front" to ("front" to "फ़्रंट"),
    "back" to ("back" to "बैक"),
    "sleeve_left" to ("left sleeve" to "लेफ़्ट स्लीव"),
    "sleeve_right" to ("right sleeve" to "राइट स्लीव"),
)

internal val tapePoints = mapOf(
    "point.centre_neck" to ("centre neck" to "सेंटर नेक"),
    "point.neck" to ("neck point" to "नेक पॉइंट"),
    "point.shoulder" to ("shoulder point" to "शोल्डर पॉइंट"),
    "point.underarm" to ("underarm point" to "अंडरआर्म पॉइंट"),
    "point.waist_side" to ("side waist point" to "साइड वेस्ट पॉइंट"),
    "point.centre_waist" to ("centre waist" to "सेंटर वेस्ट"),
    "point.cap_top" to ("sleeve cap top" to "स्लीव कैप टॉप"),
    "point.hem_corner" to ("hem corner" to "हेम कॉर्नर"),
    "point.dart_inner" to ("inner dart mark" to "डार्ट का सेंटर की ओर वाला पॉइंट"),
    "point.dart_outer" to ("outer dart mark" to "डार्ट का साइड की ओर वाला पॉइंट"),
    "point.dart_tip" to ("dart point" to "डार्ट की नोक"),
    "point.neck_guide" to ("neck curve guide" to "नेक कर्व का गाइड पॉइंट"),
    "point.armhole_guide" to ("armhole curve guide" to "आर्महोल कर्व का गाइड पॉइंट"),
    "point.cap_guide" to ("cap curve guide" to "कैप कर्व का गाइड पॉइंट"),
)

internal val tapeEdges = mapOf(
    "edge.neck" to ("neck" to "नेक"),
    "edge.shoulder" to ("shoulder" to "शोल्डर"),
    "edge.armhole" to ("armhole" to "आर्महोल"),
    "edge.side" to ("side" to "साइड"),
    "edge.hem" to ("hem" to "हेम"),
)

private fun markSentence(english: String, hindi: String) =
    "{name}. {along} from the left edge. {across} from the top edge. Mark the $english{mark}." to
        "{name}। बाएँ किनारे से {along}। ऊपर के किनारे से {across}। $hindi{mark} मार्क कीजिए।"

/** The same mark on a photographed cloth, whose own edges are not what the distances start from. */
private fun chalkedSentence(english: String, hindi: String) =
    "{name}. {along} from the left chalk line. {across} from the top chalk line. Mark the $english{mark}." to
        "{name}। बाईं चॉक लाइन से {along}। ऊपर की चॉक लाइन से {across}। $hindi{mark} मार्क कीजिए।"

internal val tapeSentences = mapOf(
    "tape.mark.centre" to markSentence("", ""),
    "tape.mark.upper" to markSentence("upper ", "ऊपर की तरफ़ "),
    "tape.mark.lower" to markSentence("lower ", "नीचे की तरफ़ "),
    "tape.mark.chalked.centre" to chalkedSentence("", ""),
    "tape.mark.chalked.upper" to chalkedSentence("upper ", "ऊपर की तरफ़ "),
    "tape.mark.chalked.lower" to chalkedSentence("lower ", "नीचे की तरफ़ "),
    "tape.join.neck" to (
        "{name}. Join the two neck points through the centre neck with the neck curve. Touch both guide marks." to
            "{name}। दोनों नेक पॉइंट को सेंटर नेक से होते हुए नेक कर्व से जोड़िए। दोनों गाइड पॉइंट छूते हुए जाइए।"
        ),
    "tape.join.armhole" to (
        "{name}. On each side, join the shoulder point to the underarm point with the armhole curve. " +
            "Touch the guide mark." to
            "{name}। दोनों तरफ़ शोल्डर पॉइंट को अंडरआर्म पॉइंट से आर्महोल कर्व से जोड़िए। गाइड पॉइंट छूते हुए जाइए।"
        ),
    "tape.join.cap" to (
        "{name}. Join the two underarm points over the cap top with the sleeve cap curve. Touch both guide marks." to
            "{name}। दोनों अंडरआर्म पॉइंट को कैप टॉप से होते हुए स्लीव कैप कर्व से जोड़िए। दोनों गाइड पॉइंट छूते हुए जाइए।"
        ),
    "tape.join.dart" to (
        "{name}. Join each dart point to its inner and outer marks with straight lines." to
            "{name}। हर डार्ट की नोक को उसके दोनों पॉइंट से सीधी लाइन से जोड़िए।"
        ),
    "tape.join.dart_open" to (
        "{name}. The dart marks give the width at the waist only. This pattern gives no dart height. " +
            "Take it from your own measure." to
            "{name}। डार्ट के पॉइंट सिर्फ़ वेस्ट पर चौड़ाई बताते हैं। इस पैटर्न में डार्ट की ऊँचाई नहीं है। अपने नाप से लीजिए।"
        ),
    "tape.join.straight" to (
        "{name}. Join the other outline marks with straight lines. This is the stitching line." to
            "{name}। आउटलाइन के बाकी पॉइंट सीधी लाइन से जोड़िए। यह सिलाई की लाइन है।"
        ),
    "tape.allowance" to (
        "{name}. Add {offset} outside the stitching line at the {edges}. Chalk the cutting line there." to
            "{name}। {edges} पर सिलाई की लाइन से {offset} बाहर कटिंग लाइन खींचिए।"
        ),
)

internal fun hindiTape(eighths: Int): String {
    val whole = eighths / 8
    val words = when (eighths % 8) {
        0 -> "$whole"
        2 -> if (whole == 0) {
            "पाव"
        } else if (whole == 1) {
            "सवा"
        } else {
            "सवा $whole"
        }
        4 -> when (whole) {
            0 -> "आधा"
            1 -> "डेढ़"
            2 -> "ढाई"
            else -> "साढ़े $whole"
        }
        6 -> if (whole == 0) "पौन" else "पौने ${whole + 1}"
        else -> {
            val fraction = "${hindiEighths.getValue(eighths % 8)} बटा आठ"
            if (whole == 0) fraction else "$whole और $fraction"
        }
    }
    return "$words इंच"
}

private val hindiEighths = mapOf(1 to "एक", 3 to "तीन", 5 to "पाँच", 7 to "सात")
