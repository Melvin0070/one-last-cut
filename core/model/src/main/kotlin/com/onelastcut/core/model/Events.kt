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

    /** The cloth size came from a tape or an unsurveyed photo, not a surveyed one (decision 0026). */
    MANUAL_INTAKE,
    MARKING_PROGRESSED,

    /** First event of an order that was saved before the store held it. */
    ORDER_IMPORTED,

    /** Pieces were found cut and the approved plan still holds for the rest (decision 0032). */
    CUT_CHECKED,

    /** A photo after a cut shows a change the plan may not survive. Marking stops until another photo or a new plan. */
    CUT_DISPUTED,

    /** After a cut the approved plan no longer holds. What is left of the cloth replaces the cloth planned on. */
    REMNANT_INTAKE,
}

/**
 * What a caller supplies. The store writes and hashes `docs` (keyed by [BlobRole]) and adds their hashes to the
 * payload's refs; it also fills the sequence number, the chain hashes and the signature.
 */
@Serializable
data class EventDraft(
    val type: EventType,
    val time: Instant,
    val payload: Payload,
    val docs: Map<String, BlobSource> = emptyMap(),
)

@Serializable
sealed interface BlobSource {
    @Serializable
    data class InMemory(val bytes: Bytes) : BlobSource

    /** The store copies the file; the original stays the caller's to delete. */
    @Serializable
    data class OnDisk(val file: FileRef) : BlobSource
}

@Serializable
sealed interface StoredDoc {
    @Serializable
    data class Present(val file: FileRef) : StoredDoc

    /** Compaction deleted the file and kept its hash. */
    @Serializable
    data class Pruned(val at: Instant) : StoredDoc
}

/** `refs` gives the hash of every document the event refers to, by [BlobRole]. */
@Serializable
data class Appended(val event: OrderEvent, val refs: Map<String, Sha256>)

/** The approval card's fields as canonical JSON. `hash` goes in the QR, so it must exist before the card is drawn. */
@Serializable
data class CardDoc(val canonical: Bytes, val hash: Sha256)

@Serializable
data class OrderSummary(
    val id: OrderId,
    val orderNo: Int,
    val state: OrderState,
    val label: String?,
    val headSeq: Int,
    val updated: Instant,
)

/**
 * `prevHash` is the `eventHash` of `seq - 1`, and zeros at `seq` 0. `refs` gives the hash of every document the event
 * refers to, by [BlobRole].
 */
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
    val refs: Map<String, Sha256>,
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
