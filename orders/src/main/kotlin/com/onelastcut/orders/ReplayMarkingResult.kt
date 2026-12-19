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
): ReplayMarkingResult {
    val replay = replayOrder(orderId, history)
    if (replay !is ReplayResult.Projected) return ReplayMarkingResult.Blocked
    val order = replay.order
    if (order.approvalSeq == null || order.layoutHash != expectedLayout ||
        (order.resume != ResumeStep.APPROVED && order.resume != ResumeStep.CUTTING)
    ) {
        return ReplayMarkingResult.Blocked
    }
    return ReplayMarkingResult.Available(build())
}
