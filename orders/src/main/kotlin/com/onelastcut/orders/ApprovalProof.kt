package com.onelastcut.orders

import com.onelastcut.core.model.Bytes
import com.onelastcut.core.model.EventType
import com.onelastcut.core.model.KeyId
import com.onelastcut.core.model.KeyLevel
import com.onelastcut.core.model.Payload
import com.onelastcut.core.model.Sha256
import java.util.Base64
import kotlin.time.Instant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val KIND = "OLC_APPROVAL_PROOF"

/** What a proof file shows on a phone that does not hold the order. */
sealed interface ProofCheck {
    data object NotAProof : ProofCheck
    data class Invalid(val fault: ProofFault) : ProofCheck

    /**
     * The private key behind [spki], whose id is [kid], signed this approval. The file brings its own key, so on its own
     * this says nothing about whose key it is: anyone can sign a file with a key of theirs. [RoomOrderStore.isOwnKey]
     * tells whether it is this phone's.
     */
    data class Valid(
        val kid: KeyId,
        val spki: Bytes,
        val eventHash: Sha256,
        val type: EventType,
        val time: Instant,
        val level: KeyLevel?,
        val layoutHash: Sha256,
    ) : ProofCheck
}

enum class ProofFault { KEY_ID, PAYLOAD, SIGNATURE, NOT_AN_APPROVAL }

/** The signed step with the public key that checks it. It holds hashes, not sizes, names or photos. */
internal fun writeProof(kid: KeyId, spki: ByteArray, body: ByteArray, payload: ByteArray, signature: ByteArray) =
    Canon.write(
        buildJsonObject {
            put("body", body.decodeToString())
            put("kid", kid.value)
            put("kind", KIND)
            put("payload", payload.decodeToString())
            put("signature", Base64.getEncoder().encodeToString(signature))
            put("spki", Base64.getEncoder().encodeToString(spki))
            put("v", 1)
        },
    )

/** Needs no record and no key of this phone's own. */
fun checkProof(file: ByteArray): ProofCheck {
    val fields = Canon.parse(file) as? JsonObject ?: return ProofCheck.NotAProof
    fun text(key: String) = (fields[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    fun decoded(key: String) = try {
        text(key)?.let(Base64.getDecoder()::decode)
    } catch (_: IllegalArgumentException) {
        null
    }
    if (text("kind") != KIND || fields["v"] != JsonPrimitive(1)) return ProofCheck.NotAProof
    val spki = decoded("spki") ?: return ProofCheck.NotAProof
    val signature = decoded("signature") ?: return ProofCheck.NotAProof
    val bodyBytes = text("body")?.toByteArray() ?: return ProofCheck.NotAProof
    val payloadBytes = text("payload")?.toByteArray() ?: return ProofCheck.NotAProof
    val body = try {
        EventCodec.decodeBody(bodyBytes)
    } catch (_: IllegalArgumentException) {
        // A field of the right type with a value the model refuses, such as a short hash.
        null
    } ?: return ProofCheck.NotAProof
    val kid = keyId(spki)
    val payload = try {
        EventCodec.decodePayload(body.type, payloadBytes)
    } catch (_: IllegalArgumentException) {
        null
    }
    val layout = when (payload) {
        is Payload.Approved -> payload.chosenLayoutHash
        is Payload.ApprovedRemotely -> payload.chosenLayoutHash
        else -> null
    }
    val fault = when {
        kid.value != text("kid") || kid != body.kid -> ProofFault.KEY_ID
        payload == null || sha256(payloadBytes) != body.payloadHash -> ProofFault.PAYLOAD
        !signatureMatches(spki, bodyBytes, signature) -> ProofFault.SIGNATURE
        layout == null -> ProofFault.NOT_AN_APPROVAL
        else -> null
    }
    if (fault != null) return ProofCheck.Invalid(fault)
    return ProofCheck.Valid(
        kid, Bytes(spki), sha256(bodyBytes), body.type, EventCodec.time(body), payload?.keyLevel, checkNotNull(layout),
    )
}
