package com.onelastcut.speech

import com.onelastcut.core.model.FoldInstruction
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.MarkingPlan
import com.onelastcut.core.model.MarkingStep
import com.onelastcut.core.model.SpokenText
import com.onelastcut.core.model.StepKind
import kotlin.test.Test
import kotlin.test.assertEquals

class MarkingPlanTextTest {
    private val reference = SpokenText("mark.reference.flat_square", emptyMap())
    private fun step(index: Int, text: SpokenText) =
        MarkingStep(index, null, StepKind.REFERENCE, emptyList(), emptyList(), text)

    @Test
    fun `returns both languages in plan order`() {
        val second = SpokenText("anchor.flat_polygon_square", emptyMap())
        val rendered = renderMarkingText(reference) as MarkingTextResult.Rendered
        assertEquals(
            MarkingPlanTextResult.Ready(null, listOf(rendered)),
            renderMarkingPlanText(MarkingPlan(null, listOf(step(4, reference)))),
        )
        assertEquals(
            MarkingPlanTextResult.StepRefused(9, MarkingTextResult.IncorrectArguments(second.textKey, "piece")),
            renderMarkingPlanText(MarkingPlan(null, listOf(step(4, reference), step(9, second)))),
        )
    }

    @Test
    fun `unsupported fold blocks otherwise renderable steps`() {
        val fold = FoldInstruction(FoldScheme.GATE, emptyList(), null, SpokenText("fold.gate", emptyMap()))
        assertEquals(
            MarkingPlanTextResult.FoldRefused(MarkingTextResult.PendingGuidance("fold.gate")),
            renderMarkingPlanText(MarkingPlan(fold, listOf(step(1, reference)))),
        )
    }
}
