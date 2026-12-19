package com.onelastcut.orders

import com.onelastcut.core.model.MarkingPlan
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.Sha256

internal sealed interface ReplayMarkingResult {
    data object Blocked : ReplayMarkingResult
    data class Available(val plan: MarkingPlan) : ReplayMarkingResult
}

/** Semantic prerequisite only: supplied history and layout still require audit and live freshness checks. */
internal fun replayMarkingInstructions(
    orderId: OrderId,
    history: List<ReplayInput>,
    expectedLayout: Sha256,
    build: () -> MarkingPlan,
): ReplayMarkingResult = ReplayMarkingResult.Blocked
