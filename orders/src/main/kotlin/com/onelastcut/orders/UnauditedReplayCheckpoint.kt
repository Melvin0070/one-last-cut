package com.onelastcut.orders

import com.onelastcut.core.model.OrderEvent
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.Payload
import java.io.File
import java.nio.charset.CharacterCodingException
import kotlinx.serialization.json.Json

internal sealed interface CheckpointResult {
    /** Workflow projection, including any marking selection, is unaudited and never permission to mark or cut. */
    data class Projected(val order: OrderProjection) : CheckpointResult
    data class Rejected(val seq: Int, val fault: ReplayFault) : CheckpointResult
    data object Missing : CheckpointResult
    data object Invalid : CheckpointResult
    data object Damaged : CheckpointResult
    data object Unavailable : CheckpointResult
    data object Stale : CheckpointResult
}

/**
 * Unaudited prototype: persists supplied decoded history, not an OrderStore or a trusted resume decision.
 * The private serialization is not canonical JSON. No hashes, signatures or document bytes are verified.
 * Hold input and its nested values stable during append. The owner closes after outstanding calls finish.
 */
internal class UnauditedReplayCheckpoint(file: File) : AutoCloseable {
    private val journal = openOrderJournal(file)

    suspend fun append(orderId: OrderId, input: ReplayInput): CheckpointResult {
        val snapshot = load(orderId)
        if (snapshot is Snapshot.Failed) return snapshot.result
        snapshot as Snapshot.Loaded
        val body = checkpointJson.encodeToString<OrderEvent>(input.event).encodeToByteArray()
        val payload = checkpointJson.encodeToString<Payload>(input.payload).encodeToByteArray()
        val row = JournalEvent(
            JournalHead(input.event.seq, input.event.eventHash), input.event.prevHash,
            body, payload, input.event.signature?.value?.copyOf(),
        )
        val detached = decode(input.event.orderId, row) ?: return CheckpointResult.Invalid
        val result = replayOrder(orderId, snapshot.history + detached)
        if (result is ReplayResult.Rejected) return CheckpointResult.Rejected(result.seq, result.fault)
        result as ReplayResult.Projected
        return when (journal.appendCandidate(orderId, snapshot.head, row)) {
            JournalWrite.Stored -> CheckpointResult.Projected(result.order)
            JournalWrite.Stale -> CheckpointResult.Stale
            JournalWrite.Invalid -> CheckpointResult.Invalid
            JournalWrite.Damaged -> CheckpointResult.Damaged
            JournalWrite.Unavailable -> CheckpointResult.Unavailable
        }
    }

    suspend fun read(orderId: OrderId): CheckpointResult = when (val snapshot = load(orderId)) {
        is Snapshot.Failed -> snapshot.result
        is Snapshot.Loaded -> snapshot.projection?.let(CheckpointResult::Projected) ?: CheckpointResult.Missing
    }

    override fun close() = journal.close()

    private suspend fun load(orderId: OrderId): Snapshot {
        return when (val stored = journal.readCandidate(orderId)) {
            JournalRead.Missing -> Snapshot.Loaded(null, emptyList(), null)
            JournalRead.Invalid -> Snapshot.Failed(CheckpointResult.Invalid)
            JournalRead.Damaged -> Snapshot.Failed(CheckpointResult.Damaged)
            JournalRead.Unavailable -> Snapshot.Failed(CheckpointResult.Unavailable)
            is JournalRead.Candidate -> {
                val history = mutableListOf<ReplayInput>()
                for (row in stored.events) {
                    val decoded = decode(orderId, row) ?: return Snapshot.Failed(CheckpointResult.Damaged)
                    history.add(decoded)
                }
                when (val replay = replayOrder(orderId, history)) {
                    is ReplayResult.Rejected -> Snapshot.Failed(CheckpointResult.Damaged)
                    is ReplayResult.Projected -> Snapshot.Loaded(stored.head, history, replay.order)
                }
            }
        }
    }

    private sealed interface Snapshot {
        data class Loaded(
            val head: JournalHead?,
            val history: List<ReplayInput>,
            val projection: OrderProjection?,
        ) : Snapshot

        data class Failed(val result: CheckpointResult) : Snapshot
    }
}

private val checkpointJson = Json { encodeDefaults = true }

private fun decode(orderId: OrderId, row: JournalEvent): ReplayInput? = try {
    val event = checkpointJson.decodeFromString<OrderEvent>(row.body.decodeToString(throwOnInvalidSequence = true))
    val payload = checkpointJson.decodeFromString<Payload>(row.payload.decodeToString(throwOnInvalidSequence = true))
    val signature = event.signature
    val sameSignature = if (signature == null) {
        row.signature == null
    } else {
        row.signature?.contentEquals(signature.value) == true
    }
    if (event.orderId != orderId || event.seq != row.head.seq || event.eventHash != row.head.hash ||
        event.prevHash != row.previous || !sameSignature
    ) {
        null
    } else {
        ReplayInput(event, payload)
    }
} catch (_: IllegalArgumentException) {
    null
} catch (_: CharacterCodingException) {
    null
}
