package com.onelastcut.orders

import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.Sha256

/** Document lookup keys from semantic replay, not verified evidence or permission to generate instructions. */
internal data class ReplayMarkingSelection(
    val orderId: OrderId,
    val head: JournalHead,
    val approval: JournalHead,
    val provenance: ApprovalProvenance,
    val layoutHash: Sha256,
    val clothHash: Sha256,
)
