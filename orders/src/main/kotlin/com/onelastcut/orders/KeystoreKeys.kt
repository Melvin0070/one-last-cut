package com.onelastcut.orders

import android.content.Context
import android.content.pm.ApplicationInfo
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import com.onelastcut.core.model.KeyLevel
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.ProviderException
import java.security.Signature
import java.security.UnrecoverableKeyException
import java.security.spec.ECGenParameterSpec

private const val PROVIDER = "AndroidKeyStore"

/**
 * Non-exportable P-256 keys in the Android Keystore. StrongBox is tried first, then whatever the phone has; the level
 * recorded is the one the Keystore reports for the key it made, not the one asked for. No fingerprint or PIN is asked
 * for, because a tailor with chalk on their hands cannot give one at each approval (06 §6).
 */
class KeystoreKeys(context: Context) : ApprovalKeys {
    // Records made by a debug build must not share a key with a shop's.
    private val prefix = when {
        context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0 -> "olc.approval.debug."
        else -> "olc.approval."
    }

    override fun create(number: Int, noStrongBox: String?): KeyCreation {
        val alias = prefix + number
        if (noStrongBox != null) return generate(alias, strongBox = false, fallback = noStrongBox)
        return when (val strong = generate(alias, strongBox = true, fallback = null)) {
            is KeyCreation.Created -> strong
            is KeyCreation.Failed -> generate(alias, strongBox = false, fallback = strong.cause)
        }
    }

    private fun generate(alias: String, strongBox: Boolean, fallback: String?): KeyCreation = try {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .setUserAuthenticationRequired(false)
            .setIsStrongBoxBacked(strongBox)
            .build()
        val pair = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, PROVIDER).run {
            initialize(spec)
            generateKeyPair()
        }
        KeyCreation.Created(alias, pair.public.encoded, level(pair.private), fallback)
    } catch (e: GeneralSecurityException) {
        KeyCreation.Failed(e.toString())
    } catch (e: ProviderException) {
        // StrongBoxUnavailableException is one of these.
        KeyCreation.Failed(e.toString())
    }

    private fun level(key: PrivateKey): KeyLevel {
        val info = KeyFactory.getInstance(key.algorithm, PROVIDER).getKeySpec(key, KeyInfo::class.java)
        return when (info.securityLevel) {
            KeyProperties.SECURITY_LEVEL_STRONGBOX -> KeyLevel.STRONGBOX
            KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT, KeyProperties.SECURITY_LEVEL_UNKNOWN_SECURE ->
                KeyLevel.TRUSTED_ENVIRONMENT
            // A level the phone cannot name is claimed as the weakest.
            else -> KeyLevel.SOFTWARE
        }
    }

    override fun sign(alias: String, body: ByteArray): Signing = try {
        val key = KeyStore.getInstance(PROVIDER).apply { load(null) }.getKey(alias, null) as? PrivateKey
        if (key == null) {
            Signing.KeyMissing
        } else {
            val signature = Signature.getInstance(SIGNATURE_ALGORITHM)
            signature.initSign(key)
            signature.update(body)
            Signing.Signed(signature.sign())
        }
    } catch (_: KeyPermanentlyInvalidatedException) {
        Signing.KeyInvalidated
    } catch (_: UnrecoverableKeyException) {
        Signing.KeyInvalidated
    } catch (e: GeneralSecurityException) {
        Signing.Failed(e.toString())
    } catch (e: ProviderException) {
        Signing.Failed(e.toString())
    } catch (e: IOException) {
        Signing.Failed(e.toString())
    }
}
