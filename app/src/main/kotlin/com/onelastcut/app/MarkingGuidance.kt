package com.onelastcut.app

import android.view.KeyEvent
import com.onelastcut.core.model.MarkingPlan
import com.onelastcut.core.model.MarkingStep
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.Reference
import com.onelastcut.core.model.SpokenArg
import com.onelastcut.core.model.SpokenText
import com.onelastcut.core.model.StepKind
import com.onelastcut.core.model.TapeDistance
import com.onelastcut.core.model.TapeUnit
import com.onelastcut.speech.MarkingPlanTextResult
import com.onelastcut.speech.MarkingTextResult
import com.onelastcut.speech.renderMarkingPlanText

/** One screenful of marking guidance: the figure the tailor reads at a glance, and the sentence he hears. */
internal data class MarkingCard(
    val figure: String?,
    val edge: String?,
    val english: String,
    val hindi: String,
    val spoken: SpokenText,
)

internal sealed interface MarkingGuide {
    data class Ready(val cards: List<MarkingCard>, val position: Int = 0, val repeats: Int = 0) : MarkingGuide {
        val card get() = cards[position]
        val isLast get() = position == cards.lastIndex
    }

    /** The whole plan is withheld when any step cannot be rendered: a partial sequence must never be played. */
    data class Locked(val reason: String) : MarkingGuide
}

internal enum class MarkingKey { NEXT, REPEAT }

internal enum class MarkingLanguage(val locale: java.util.Locale) {
    EN(java.util.Locale.forLanguageTag("en-IN")),
    HI(java.util.Locale.forLanguageTag("hi-IN")),
}

internal object MarkingGuidance {
    fun open(plan: MarkingPlan, approved: Boolean): MarkingGuide {
        if (!approved) return MarkingGuide.Locked("Not approved by the customer. Marking stays locked.")
        return when (val text = renderMarkingPlanText(plan)) {
            is MarkingPlanTextResult.FoldRefused -> MarkingGuide.Locked("Fold step not ready: ${text.reason.why()}")
            is MarkingPlanTextResult.StepRefused ->
                MarkingGuide.Locked("Step ${text.stepIndex} not ready: ${text.reason.why()}")
            is MarkingPlanTextResult.Ready -> {
                val fold = listOfNotNull(
                    text.fold?.let { MarkingCard(null, "FOLD", it.english, it.hindi, plan.fold!!.text) },
                )
                val steps = plan.steps.zip(text.steps) { step, rendered ->
                    MarkingCard(
                        step.distances.firstOrNull()?.let(::tape), step.from.firstOrNull()?.let(::edge),
                        rendered.english, rendered.hindi, step.text,
                    )
                }
                val cards = fold + steps
                if (cards.isEmpty()) {
                    MarkingGuide.Locked("The plan has no marking steps.")
                } else {
                    MarkingGuide.Ready(cards)
                }
            }
        }
    }

    fun next(guide: MarkingGuide): MarkingGuide =
        if (guide is MarkingGuide.Ready && !guide.isLast) guide.copy(position = guide.position + 1) else guide

    fun previous(guide: MarkingGuide): MarkingGuide =
        if (guide is MarkingGuide.Ready && guide.position > 0) guide.copy(position = guide.position - 1) else guide

    fun repeat(guide: MarkingGuide): MarkingGuide =
        if (guide is MarkingGuide.Ready) guide.copy(repeats = guide.repeats + 1) else guide

    /** Volume-down is next and volume-up is repeat (UX spec S15), so a chalky hand never has to find the screen. */
    fun key(keyCode: Int): MarkingKey? = when (keyCode) {
        KeyEvent.KEYCODE_VOLUME_DOWN -> MarkingKey.NEXT
        KeyEvent.KEYCODE_VOLUME_UP -> MarkingKey.REPEAT
        else -> null
    }

    fun tape(distance: TapeDistance): String = when (distance.unit) {
        TapeUnit.MILLIMETRE -> "${distance.count} mm"
        TapeUnit.EIGHTH_INCH -> inches(distance.count, 8)
        TapeUnit.SIXTEENTH_INCH -> inches(distance.count, 16)
    }

    private fun inches(count: Int, parts: Int): String {
        val whole = count / parts
        val rest = count % parts
        val fraction = if (rest == 0) "" else fractionOf(rest, parts)
        return when {
            rest == 0 -> "$whole in"
            whole == 0 -> "$fraction in"
            else -> "$whole$fraction in"
        }
    }

    private fun fractionOf(numerator: Int, denominator: Int): String {
        var n = numerator
        var d = denominator
        while (n % 2 == 0 && d > 1) {
            n /= 2
            d /= 2
        }
        return vulgar["$n/$d"] ?: "\u2009$n/$d"
    }

    private val vulgar = mapOf(
        "1/2" to "½", "1/4" to "¼", "3/4" to "¾",
        "1/8" to "⅛", "3/8" to "⅜", "5/8" to "⅝", "7/8" to "⅞",
    )

    private fun edge(reference: Reference) = when (reference) {
        Reference.Fold -> "FOLD"
        Reference.Selvedge -> "SELVEDGE"
        Reference.Border -> "BORDER"
        Reference.ReferenceLine -> "CHALK LINE"
        Reference.PieceCorner -> "PIECE CORNER"
        is Reference.Point -> "POINT ${reference.id.uppercase()}"
    }

    private fun MarkingTextResult.why() = when (this) {
        is MarkingTextResult.PendingGuidance -> "guidance for $key is not written yet."
        is MarkingTextResult.UnsupportedKey -> "unknown instruction $key."
        is MarkingTextResult.IncorrectArguments -> "instruction $key is missing $argument."
        is MarkingTextResult.Rendered -> "ready."
    }

    /**
     * Rehearsal plan for the fake-backed story only. The distances are placeholders for exercising the screen,
     * not a measurement of any cloth; the story banner says never to cut from these screens.
     */
    val rehearsalPlan: MarkingPlan by lazy {
        fun d(eighths: Int) = SpokenArg.Distance(TapeDistance(eighths, TapeUnit.EIGHTH_INCH))
        val back = mapOf("piece" to SpokenArg.Count(1), "name" to SpokenArg.Term("back"))
        val front = mapOf("piece" to SpokenArg.Count(2), "name" to SpokenArg.Term("front"))
        fun step(i: Int, piece: String?, kind: StepKind, from: List<Reference>, along: Int?, text: SpokenText) =
            MarkingStep(
                i, piece?.let(::PieceId), kind, from,
                listOfNotNull(
                    along?.let {
                        TapeDistance(it, TapeUnit.EIGHTH_INCH)
                    },
                ),
                text,
            )
        MarkingPlan(
            fold = null,
            steps = listOf(
                step(
                    0, null, StepKind.REFERENCE, listOf(Reference.Border, Reference.Selvedge), null,
                    SpokenText("mark.reference.flat_square"),
                ),
                step(
                    1, "back", StepKind.ANCHOR, listOf(Reference.Border, Reference.Selvedge), 35,
                    SpokenText("anchor.flat_border_selvedge", back + mapOf("along" to d(35), "across" to d(4))),
                ),
                step(
                    2, "back", StepKind.POINT, listOf(Reference.PieceCorner), 116,
                    SpokenText(
                        "mark.corner",
                        back + mapOf("along" to d(116), "across" to d(0), "point" to SpokenArg.Count(2)),
                    ),
                ),
                step(
                    3, "front", StepKind.ANCHOR, listOf(Reference.Border, Reference.Selvedge), 35,
                    SpokenText("anchor.flat_border_selvedge", front + mapOf("along" to d(35), "across" to d(125))),
                ),
                step(4, "front", StepKind.CUT, emptyList(), null, SpokenText("cut.flat_rectangle", front)),
            ),
        )
    }
}
