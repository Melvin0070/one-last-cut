package com.onelastcut.app

import com.onelastcut.core.drafting.TapeGuideResult
import com.onelastcut.core.model.MarkingPlan
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.SpokenArg
import com.onelastcut.core.model.SpokenText
import com.onelastcut.core.model.TapeDistance
import com.onelastcut.core.model.TapeUnit
import com.onelastcut.core.planning.ChalkFrame
import com.onelastcut.speech.MarkingPlanTextResult
import com.onelastcut.speech.MarkingTextResult
import com.onelastcut.speech.chalkHeading
import com.onelastcut.speech.renderMarkingPlanText
import com.onelastcut.speech.renderMarkingText
import com.onelastcut.speech.renderTapeTerm

/** One tap of the guide: a mark with two tape distances, or a line to chalk once the piece's marks are down. */
internal data class StudioStep(
    val piece: String,
    val name: MarkingTextResult.Rendered,
    val number: Int,
    val count: Int,
    val mark: StudioMark?,
    val text: MarkingTextResult.Rendered,
    /** Where a mark of the chalk lines falls. Its distances run along the cloth's edge, so it is not a [mark]. */
    val chalkAt: PointUm? = null,
) {
    val chalks get() = piece == CHALK
}

/** In place of a piece id: the lines chalked first on a photographed cloth. */
internal const val CHALK = "chalk"

internal data class StudioMark(val left: TapeDistance, val top: TapeDistance, val at: PointUm)

/**
 * [cuts] are the verified outlines that the rounded marks lead to, by piece id. When [chalked], the piece marks are
 * measured from the two chalk lines that the first steps draw, not from the cloth's edges.
 */
internal class StudioMarking(
    val steps: List<StudioStep>,
    val cuts: Map<String, PolygonUm>,
    val chalked: Boolean = false,
)

internal fun markingStepCount(ticket: LiveTicket): Int? = StudioMarker.marking(ticket)?.steps?.size

/** Builds the tape guide for an approved ticket, or null when it is refused or any step has no words. */
internal object StudioMarker {
    private class Entry(val input: TapeInput, val option: LiveOption, val marking: StudioMarking?)

    // Each step asks for the same guide again, and the exact checks take long enough to drop frames.
    @Volatile private var last: Entry? = null

    fun marking(ticket: LiveTicket): StudioMarking? {
        val option = ticket.chosen ?: return null
        last?.takeIf { it.input == ticket.input && it.option == option }?.let { return it.marking }
        return build(ticket.input, option).also { last = Entry(ticket.input, option, it) }
    }

    fun ready(ticket: LiveTicket): StudioMarking? =
        last?.takeIf { it.input == ticket.input && it.option == ticket.chosen }?.marking

    private fun build(input: TapeInput, option: LiveOption): StudioMarking? {
        val guide = LivePlanning.guide(input, option) as? TapeGuideResult.Ready ?: return null
        val frame = LivePlanning.chalk(input)
        val plan = if (frame == null) guide.plan else guide.plan.fromChalk()
        val texts = (renderMarkingPlanText(plan) as? MarkingPlanTextResult.Ready)?.steps ?: return null
        val marks = guide.marks.associateBy { it.step }
        val steps = guide.plan.steps.groupBy { it.pieceId }.values.flatMap { piece ->
            val (points, lines) = piece.partition { it.index in marks }
            piece.map { step ->
                val group = if (step.index in marks) points else lines
                val term = step.text.args["name"] as? SpokenArg.Term ?: return null
                StudioStep(
                    piece = checkNotNull(step.pieceId).value,
                    name = renderTapeTerm(term) as? MarkingTextResult.Rendered ?: return null,
                    number = group.indexOf(step) + 1,
                    count = group.size,
                    mark = marks[step.index]?.let { StudioMark(step.distances[0], step.distances[1], it.marked) },
                    text = texts[step.index],
                )
            }
        }
        val lines = frame?.let { chalkSteps(it) ?: return null }.orEmpty()
        return StudioMarking(lines + steps, guide.markedCuts.mapKeys { it.key.value }, frame != null)
    }

    private fun MarkingPlan.fromChalk() = copy(
        steps = steps.map { step ->
            val key = step.text.textKey
            if (!key.startsWith(EDGE_MARK)) return@map step
            step.copy(text = step.text.copy(textKey = CHALKED_MARK + key.removePrefix(EDGE_MARK)))
        },
    )

    private fun chalkSteps(frame: ChalkFrame): List<StudioStep>? {
        fun eighths(count: Int) = SpokenArg.Distance(TapeDistance(count, TapeUnit.EIGHTH_INCH))
        val said = buildList<Pair<SpokenText, PointUm?>> {
            for ((line, marks) in frame.marks.groupBy { it.line }) {
                val name = line.name.lowercase()
                for (mark in marks) {
                    val args = mapOf("along" to eighths(mark.along), "inward" to eighths(mark.inward))
                    add(SpokenText("chalk.$name.${mark.corner.name.lowercase()}", args) to mark.at)
                }
                add(SpokenText("chalk.$name.line") to null)
            }
            frame.squareCheck?.let { inches ->
                val unit = inches * 8
                val sides = mapOf(
                    "down" to eighths(3 * unit), "over" to eighths(4 * unit), "apart" to eighths(5 * unit),
                )
                add(SpokenText("chalk.square", sides) to null)
            }
        }
        return said.mapIndexed { index, (text, at) ->
            val words = renderMarkingText(text) as? MarkingTextResult.Rendered ?: return null
            StudioStep(CHALK, chalkHeading, index + 1, said.size, null, words, at)
        }
    }

    private const val EDGE_MARK = "tape.mark."
    private const val CHALKED_MARK = "tape.mark.chalked."
}
