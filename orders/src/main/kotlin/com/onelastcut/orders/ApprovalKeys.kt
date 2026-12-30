package com.onelastcut.orders

import com.onelastcut.core.model.KeyId
import com.onelastcut.core.model.KeyLevel
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

internal const val SIGNATURE_ALGORITHM = "SHA256withECDSA"
private const val KID_LENGTH = 16

/**
 * The phone's approval keys (06 §6). The store decides which one signs and keeps the public halves; this only makes
 * keys and signs with them. The app uses [KeystoreKeys]. Calls block, so the store makes them off the main thread.
 */
interface ApprovalKeys {
    /**
     * Makes this install's [number]th key, replacing anything left under its alias. [noStrongBox] is why the strongest
     * store must not be tried, or null to try it first. It comes back as the new key's fallback.
     */
    fun create(number: Int, noStrongBox: String?): KeyCreation

    fun sign(alias: String, body: ByteArray): Signing
}

sealed interface KeyCreation {
    /** [fallback] is why the key is not in the strongest store that was asked for first, or null. */
    class Created(val alias: String, val spki: ByteArray, val level: KeyLevel, val fallback: String?) : KeyCreation
    data class Failed(val cause: String) : KeyCreation
}

sealed interface Signing {
    /** A DER ECDSA signature. */
    class Signed(val der: ByteArray) : Signing
    data object KeyMissing : Signing
    data object KeyInvalidated : Signing
    data class Failed(val cause: String) : Signing
}

/** The key id of 06 §2: the start of the SHA-256 of the public key's SubjectPublicKeyInfo. */
internal fun keyId(spki: ByteArray) = KeyId(sha256(spki).hex.take(KID_LENGTH))

/** False as well for bytes that are not a public key or not a signature. */
internal fun signatureMatches(spki: ByteArray, body: ByteArray, signature: ByteArray): Boolean = try {
    val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(spki))
    Signature.getInstance(SIGNATURE_ALGORITHM).run {
        initVerify(key)
        update(body)
        verify(signature)
    }
} catch (_: GeneralSecurityException) {
    false
}
