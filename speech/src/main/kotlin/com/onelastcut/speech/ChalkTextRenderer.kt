package com.onelastcut.speech

import com.onelastcut.core.model.SpokenArg
import com.onelastcut.core.model.SpokenText
import com.onelastcut.core.model.TapeUnit

/**
 * Text for the `chalk.*` steps: the two lines chalked on a photographed cloth before any piece is marked. Hindi is a
 * draft for a native-speaker tailor (0016, O3).
 */
internal fun renderChalkText(text: SpokenText): MarkingTextResult {
    val key = text.textKey
    val sentence = chalkSentences[key] ?: return MarkingTextResult.UnsupportedKey(key)
    val fields = chalkField.findAll(sentence.first).map { it.groupValues[1] }.toList()
    val counts = fields.associateWith { field ->
        val tape = (text.args[field] as? SpokenArg.Distance)?.value
        tape?.count?.takeIf { tape.unit == TapeUnit.EIGHTH_INCH && it > 0 }
            ?: return MarkingTextResult.IncorrectArguments(key, field)
    }
    (text.args.keys - fields.toSet()).minOrNull()?.let { return MarkingTextResult.IncorrectArguments(key, it) }
    fun fill(template: String, words: (Int) -> String) =
        counts.entries.fold(template) { line, (field, count) -> line.replace("{$field}", words(count)) }
    return MarkingTextResult.Rendered(fill(sentence.first, ::englishTape), fill(sentence.second, ::hindiTape))
}

/** The heading over those steps. */
val chalkHeading = MarkingTextResult.Rendered("chalk lines", "चॉक की लाइनें")

private val chalkField = Regex("\\{(\\w+)\\}")

internal val chalkSentences = mapOf(
    "chalk.top.top_left" to (
        "From the top left corner of the cloth, go {along} right along the top edge. " +
            "From there, mark {inward} straight in from the edge." to
            "कपड़े के ऊपर बाएँ कोने से ऊपर के किनारे पर दाईं ओर {along} नापिए। वहाँ किनारे से सीधे अंदर {inward} पर निशान लगाइए।"
        ),
    "chalk.top.top_right" to (
        "From the top right corner of the cloth, go {along} left along the top edge. " +
            "From there, mark {inward} straight in from the edge." to
            "कपड़े के ऊपर दाएँ कोने से ऊपर के किनारे पर बाईं ओर {along} नापिए। वहाँ किनारे से सीधे अंदर {inward} पर निशान लगाइए।"
        ),
    "chalk.top.line" to (
        "Chalk a straight line through these two marks, across the whole cloth. This is the top chalk line." to
            "इन दोनों निशानों से होकर पूरे कपड़े पर सीधी चॉक लाइन खींचिए। यह ऊपर की चॉक लाइन है।"
        ),
    "chalk.left.top_left" to (
        "From the top left corner of the cloth, go {along} down along the left edge. " +
            "From there, mark {inward} straight in from the edge." to
            "कपड़े के ऊपर बाएँ कोने से बाएँ किनारे पर नीचे की ओर {along} नापिए। वहाँ किनारे से सीधे अंदर {inward} पर निशान लगाइए।"
        ),
    "chalk.left.bottom_left" to (
        "From the bottom left corner of the cloth, go {along} up along the left edge. " +
            "From there, mark {inward} straight in from the edge." to
            "कपड़े के नीचे बाएँ कोने से बाएँ किनारे पर ऊपर की ओर {along} नापिए। वहाँ किनारे से सीधे अंदर {inward} पर निशान लगाइए।"
        ),
    "chalk.left.line" to (
        "Chalk a straight line through these two marks, down the whole cloth. This is the left chalk line." to
            "इन दोनों निशानों से होकर पूरे कपड़े पर ऊपर से नीचे सीधी चॉक लाइन खींचिए। यह बाईं चॉक लाइन है।"
        ),
    "chalk.square" to (
        "Check that the lines are square. From where they cross, mark {down} down the left line and " +
            "{over} along the top line. These marks should be {apart} apart. " +
            "If that is out by more than half an inch, chalk both lines again." to
            "देखिए कि दोनों लाइनें गुनिया में हैं। जहाँ वे मिलती हैं, वहाँ से बाईं लाइन पर {down} और " +
            "ऊपर की लाइन पर {over} पर निशान लगाइए। " +
            "इन दोनों निशानों के बीच {apart} होना चाहिए। आधे इंच से ज़्यादा फ़र्क़ हो तो दोनों लाइनें फिर खींचिए।"
        ),
)
