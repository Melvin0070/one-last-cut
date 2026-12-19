package com.onelastcut.ml

import com.onelastcut.core.model.Sha256
import java.io.IOException
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest

internal enum class ModelPreflight { Verified, Unavailable, Corrupt }

/**
 * Checks an immutable packaged asset before any backend is tried. [trustedPin] must come from the
 * trusted packaged manifest, not from the asset being checked. Takes ownership of the opened stream.
 * Only [ModelPreflight.Verified] permits continuing to a backend trial.
 */
internal fun verifyModel(trustedPin: Sha256?, openAsset: () -> InputStream?): ModelPreflight {
    val expected = trustedPin?.digestBytes() ?: return ModelPreflight.Unavailable
    val digest = MessageDigest.getInstance("SHA-256")
    try {
        val asset = openAsset() ?: return ModelPreflight.Unavailable
        DigestInputStream(asset, digest).use { stream ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (stream.read(buffer) != -1) {
                // DigestInputStream updates the digest on each read without retaining the asset.
            }
        }
    } catch (_: IOException) {
        return ModelPreflight.Unavailable
    }
    return if (MessageDigest.isEqual(expected, digest.digest())) ModelPreflight.Verified else ModelPreflight.Corrupt
}

internal fun Sha256.digestBytes(): ByteArray? =
    if (hex.length == 64 && hex.all { it in '0'..'9' || it in 'a'..'f' }) hex.hexToByteArray() else null
