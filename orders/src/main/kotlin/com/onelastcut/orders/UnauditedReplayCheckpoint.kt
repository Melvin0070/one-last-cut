package com.onelastcut.orders

import com.onelastcut.core.model.OrderId
import java.io.File

internal sealed interface CheckpointResult {
    /** Workflow projection only, never audit evidence or permission to cut. */
    data class Projected(val order: OrderProjection) : CheckpointResult
    data class Rejected(val seq: Int, val fault: ReplayFault) : CheckpointResult
    data object Missing : CheckpointResult
    data object Invalid : CheckpointResult
    data object Damaged : CheckpointResult
    data object Unavailable : CheckpointResult
    data object Stale : CheckpointResult
}

/** Unaudited prototype: persists supplied decoded history, not an OrderStore or a trusted resume decision. */
internal class UnauditedReplayCheckpoint(file: File) : AutoCloseable {
    private val journal = openOrderJournal(file)

    suspend fun append(orderId: OrderId, input: ReplayInput): CheckpointResult = CheckpointResult.Unavailable

    suspend fun read(orderId: OrderId): CheckpointResult = CheckpointResult.Unavailable

    override fun close() = journal.close()
}
