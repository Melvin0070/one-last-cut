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

    /** Set to make keys in a StrongBox that then refuses to sign. */
    var brokenStrongBox = false
    private val pairs = mutableMapOf<String, KeyPair>()
    private val refused = mutableSetOf<String>()

    override fun create(number: Int, noStrongBox: String?): KeyCreation {
        if (!available) return KeyCreation.Failed("No keystore")
        val pair = KeyPairGenerator.getInstance("EC").run {
            initialize(ECGenParameterSpec("secp256r1"))
            generateKeyPair()
        }
        pairs["test.$number"] = pair
        val level = if (brokenStrongBox && noStrongBox == null) KeyLevel.STRONGBOX else KeyLevel.TRUSTED_ENVIRONMENT
        if (level == KeyLevel.STRONGBOX) refused += "test.$number"
        return KeyCreation.Created("test.$number", pair.public.encoded, level, noStrongBox)
    }

    override fun sign(alias: String, body: ByteArray): Signing {
        if (!available) return Signing.Failed("No keystore")
        if (alias in refused) return Signing.Failed("no such device")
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
