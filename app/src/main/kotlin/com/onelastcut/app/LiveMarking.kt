package com.onelastcut.app

import com.onelastcut.core.drafting.TapeGuideResult
import com.onelastcut.core.drafting.TemplateDrafter
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.SpokenArg
import com.onelastcut.core.model.TapeDistance
import com.onelastcut.speech.MarkingPlanTextResult
import com.onelastcut.speech.MarkingTextResult
import com.onelastcut.speech.renderMarkingPlanText
import com.onelastcut.speech.renderTapeTerm

/** One tap of the guide: a mark with two tape distances, or a line to chalk once the piece's marks are down. */
internal data class StudioStep(
    val piece: String,
    val name: MarkingTextResult.Rendered,
    val number: Int,
    val count: Int,
    val mark: StudioMark?,
    val text: MarkingTextResult.Rendered,
)

internal data class StudioMark(val left: TapeDistance, val top: TapeDistance, val at: PointUm)

/** [cuts] are the verified outlines that the rounded marks lead to, by piece id. */
internal class StudioMarking(val steps: List<StudioStep>, val cuts: Map<String, PolygonUm>)

internal fun markingStepCount(ticket: LiveTicket): Int? = StudioMarker.marking(ticket)?.steps?.size

/** Builds the tape guide for an approved ticket, or null when it is refused or any step has no words. */
internal object StudioMarker {
    private class Entry(val input: TapeInput, val option: LiveOption, val marking: StudioMarking?)

    private val drafter by lazy { TemplateDrafter.bundledPlainDartedBlouse() }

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
        val fit = option.fit ?: return null
        val order = input.order(option.shorter) ?: return null
        val problem = LivePlanning.problem(input, option.shorter) ?: return null
        val guide = drafter.tapeGuide(order, problem, fit) as? TapeGuideResult.Ready ?: return null
        val texts = (renderMarkingPlanText(guide.plan) as? MarkingPlanTextResult.Ready)?.steps ?: return null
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
        return StudioMarking(steps, guide.markedCuts.mapKeys { it.key.value })
    }
}
