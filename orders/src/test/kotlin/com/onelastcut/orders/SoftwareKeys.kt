package com.onelastcut.orders

import com.onelastcut.core.model.KeyLevel
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec

/** A phone whose Keystore makes no keys. */
internal object NoKeys : ApprovalKeys {
    override fun create(number: Int, noStrongBox: String?) = KeyCreation.Failed("No keystore")
    override fun sign(alias: String, body: ByteArray): Signing = error("No key was made")
}

/** Real P-256 keys held in memory. [refuse] stands in for what a Keystore can answer instead of signing. */
internal class SoftwareKeys(
    private val level: KeyLevel = KeyLevel.TRUSTED_ENVIRONMENT,
    private val fallback: String? = "StrongBox unavailable",
    private val ordinary: KeyLevel = KeyLevel.TRUSTED_ENVIRONMENT,
) : ApprovalKeys {
    val pairs = mutableMapOf<String, KeyPair>()
    var refuse: (alias: String) -> Signing? = { null }

    override fun create(number: Int, noStrongBox: String?): KeyCreation {
        val pair = KeyPairGenerator.getInstance("EC").run {
            initialize(ECGenParameterSpec("secp256r1"))
            generateKeyPair()
        }
        pairs["key.$number"] = pair
        return KeyCreation.Created(
            "key.$number", pair.public.encoded,
            if (noStrongBox ==
                null
            ) {
                level
            } else {
                ordinary
            },
            noStrongBox ?: fallback,
        )
    }

    override fun sign(alias: String, body: ByteArray): Signing {
        refuse(alias)?.let { return it }
        val pair = pairs[alias] ?: return Signing.KeyMissing
        return Signing.Signed(
            Signature.getInstance(SIGNATURE_ALGORITHM).run {
                initSign(pair.private)
                update(body)
                sign()
            },
        )
    }
}
