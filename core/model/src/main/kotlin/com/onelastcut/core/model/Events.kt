package com.onelastcut.core.model

import kotlin.time.Instant
import kotlinx.serialization.Serializable

@Serializable
enum class OrderState { INTAKE, READ, ORDERED, DECIDED, CUTTING, DONE, STOPPED }

@Serializable
enum class StopReason { NO_FIT, ALL_REFUSED, ABANDONED, TAILOR_STOPPED }

@Serializable
enum class EventType {
    CONSENT_TICKED,
    INTAKE_CAPTURED,
    FLAW_ADDED,
    CLOTH_CONFIRMED,
    ORDER_ENTERED,
    BOARD_COMPUTED,
    OPTION_CHOSEN,
    APPROVAL_SHOWN,
    APPROVED,
    REFUSED,
    APPROVED_REMOTELY,
    CARD_ISSUED,
    CUT_RECORDED,
    REPLANNED,
    STALE_PLAN_REFUSED,
    ORDER_COMPLETED,
    ORDER_STOPPED,
}

/** What a caller supplies. The store fills every hash, the sequence number and the signature. */
@Serializable
data class EventDraft(val type: EventType, val time: Instant, val payload: Payload)

/** `prevHash` is the `eventHash` of `seq - 1`, and zeros at `seq` 0. */
@Serializable
data class OrderEvent(
    val orderId: OrderId,
    val seq: Int,
    val type: EventType,
    val time: Instant,
    val payloadHash: Sha256,
    val prevHash: Sha256,
    val eventHash: Sha256,
    val kid: KeyId?,
    val signature: Bytes?,
)

/** Immutable by convention: nobody writes to `value` after construction. */
@Serializable
class Bytes(val value: ByteArray) {
    override fun equals(other: Any?) = other is Bytes && value.contentEquals(other.value)
    override fun hashCode() = value.contentHashCode()
    override fun toString() = "Bytes(${value.size})"
}

@Serializable
sealed interface ChainStatus {
    @Serializable
    data class Ok(val head: Sha256, val signed: Int, val warnings: List<ChainWarning>) : ChainStatus

    @Serializable
    data class Broken(val seq: Int, val code: ChainFault, val message: String) : ChainStatus
}

@Serializable
enum class ChainWarning { CLOCK_JUMP, SOFTWARE_KEY, UNSIGNED_APPROVAL, PRUNED }

@Serializable
enum class ChainFault {
    SEQ_GAP,
    PAYLOAD_HASH,
    EVENT_HASH,
    CHAIN_LINK,
    BAD_ORDER,
    SIGNATURE,
    KEY_UNKNOWN,
    BLOB_MISSING,
    BLOB_HASH,
    HEAD_MISMATCH,
}
