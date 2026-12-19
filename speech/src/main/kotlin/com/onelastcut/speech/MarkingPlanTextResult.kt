package com.onelastcut.speech

import com.onelastcut.core.model.MarkingPlan
import java.util.Collections

sealed interface MarkingPlanTextResult {
    data class Ready(
        val fold: MarkingTextResult.Rendered?,
        val steps: List<MarkingTextResult.Rendered>,
    ) : MarkingPlanTextResult

    data class FoldRefused(val reason: MarkingTextResult) : MarkingPlanTextResult
    data class StepRefused(val stepIndex: Int, val reason: MarkingTextResult) : MarkingPlanTextResult
}

/** Text-only preflight. Never play a partial sequence or treat this as geometric verification. */
fun renderMarkingPlanText(plan: MarkingPlan): MarkingPlanTextResult {
    val fold = plan.fold?.let {
        val text = renderMarkingText(it.text)
        text as? MarkingTextResult.Rendered ?: return MarkingPlanTextResult.FoldRefused(text)
    }
    val steps = plan.steps.map { step ->
        val text = renderMarkingText(step.text)
        text as? MarkingTextResult.Rendered ?: return MarkingPlanTextResult.StepRefused(step.index, text)
    }
    return MarkingPlanTextResult.Ready(fold, Collections.unmodifiableList(steps))
}
