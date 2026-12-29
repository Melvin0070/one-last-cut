package com.onelastcut.app

import com.onelastcut.core.model.KeyLevel
import com.onelastcut.orders.ApprovalKeys
import com.onelastcut.orders.KeyCreation
import com.onelastcut.orders.Signing
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec

/** The app under Robolectric, which has no Android Keystore. Set in robolectric.properties for every test. */
internal class TestApp : OneLastCutApp() {
    val keys = MemoryKeys()
    override val approvalKeys: ApprovalKeys get() = keys
}

/** Real P-256 keys that last as long as the test. */
internal class MemoryKeys : ApprovalKeys {
    var available = true
    private val pairs = mutableMapOf<String, KeyPair>()

    override fun create(number: Int): KeyCreation {
        if (!available) return KeyCreation.Failed("No keystore")
        val pair = KeyPairGenerator.getInstance("EC").run {
            initialize(ECGenParameterSpec("secp256r1"))
            generateKeyPair()
        }
        pairs["test.$number"] = pair
        return KeyCreation.Created("test.$number", pair.public.encoded, KeyLevel.TRUSTED_ENVIRONMENT, null)
    }

    override fun sign(alias: String, body: ByteArray): Signing {
        val pair = pairs[alias] ?: return Signing.KeyMissing
        return Signing.Signed(
            Signature.getInstance("SHA256withECDSA").run {
                initSign(pair.private)
                update(body)
                sign()
            },
        )
    }
}
