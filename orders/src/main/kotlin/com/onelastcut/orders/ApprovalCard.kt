package com.onelastcut.orders

import com.onelastcut.core.model.CardDoc
import com.onelastcut.core.model.ChainStatus
import com.onelastcut.core.model.EventType
import com.onelastcut.core.model.KeyId
import com.onelastcut.core.model.KeyLevel
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.Sha256
import kotlin.time.Instant

/** What a card's QR code carries (06 §7): the step the card is for and the card's own details, both by hash. */
data class CardCode(val eventHash: Sha256, val cardHash: Sha256) {
    val text get() = "OLC1:${eventHash.hex}:${cardHash.hex}"

    companion object {
        private val pattern = Regex("OLC1:([0-9a-f]{64}):([0-9a-f]{64})")

        fun parse(text: String): CardCode? = pattern.matchEntire(text)?.destructured
            ?.let { (event, card) -> CardCode(Sha256(event), Sha256(card)) }
    }
}

/** A card on record: draw it from [doc], with [code] in its QR code. */
class IssuedCard(val code: CardCode, val doc: CardDoc)

/** The code people read aloud and compare (06 §5): the first 12 characters of an event's hash. */
fun shortCode(eventHash: Sha256): String = eventHash.hex.take(12).uppercase().chunked(4).joinToString("-")

/** The key that signs now, for the run log. [fallback] is why it is not in StrongBox, or null when it is. */
data class SigningKey(val kid: KeyId, val level: KeyLevel, val fallback: String?)

/** Whether the order holds an approval that marking may rest on. Only [Signed] does. */
sealed interface ApprovalCheck {
    data object None : ApprovalCheck
    data class NotVerified(val fault: ChainStatus.Broken) : ApprovalCheck

    /** The record is whole, but this phone had no key to sign with, or the approval is from before it signed any. */
    data class Unsigned(val seq: Int) : ApprovalCheck

    /** [fallback] is why the key is not in StrongBox, or null when it is. */
    data class Signed(
        val seq: Int,
        val eventHash: Sha256,
        val kid: KeyId,
        val level: KeyLevel,
        val fallback: String?,
    ) : ApprovalCheck
}

/** What this phone's record says about a scanned card. */
sealed interface CardCheck {
    data object NotACard : CardCheck
    data object NotFound : CardCheck
    data class NotVerified(val orderNo: Int, val fault: ChainStatus.Broken) : CardCheck

    /** The step is on record, but no card with these details was made for it. */
    data class DetailsDiffer(val orderNo: Int) : CardCheck

    /**
     * The card is in a record that verifies. [kid] is null when the step was not signed. [stands] is false when the
     * card is not the order's approval now: a proposal, a refusal, or an approval that a later change replaced.
     */
    data class Matches(
        val orderId: OrderId,
        val orderNo: Int,
        val type: EventType,
        val time: Instant,
        val eventHash: Sha256,
        val kid: KeyId?,
        val level: KeyLevel?,
        val stands: Boolean,
    ) : CardCheck
}
