package com.onelastcut.ml

import com.onelastcut.core.model.ModelId
import com.onelastcut.core.model.Sha256
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal sealed interface ModelSnapshot {
    data class Refused(val reason: ModelPreflight) : ModelSnapshot
    data class Ready(val model: VerifiedModel) : ModelSnapshot
}

/** A provider can get an independent read-only view, never the opener or the backing array. */
internal class VerifiedModel private constructor(val id: ModelId, val pin: Sha256, private val content: ByteArray) {
    fun bytes(): ByteBuffer = ByteBuffer.wrap(content).asReadOnlyBuffer().order(ByteOrder.nativeOrder())

    companion object {
        // Bound the copy even when an asset is malformed or its length is unavailable.
        private const val MAX_BYTES = 64 * 1024 * 1024

        suspend fun read(asset: SelfTestAsset): ModelSnapshot {
            val pin = asset.trustedPin ?: return ModelSnapshot.Refused(ModelPreflight.Unavailable)
            val expected = pin.digestBytes() ?: return ModelSnapshot.Refused(ModelPreflight.Unavailable)
            val digest = MessageDigest.getInstance("SHA-256")
            val content = try {
                val stream = asset.open() ?: return ModelSnapshot.Refused(ModelPreflight.Unavailable)
                stream.use {
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = it.read(buffer)
                        if (count < 0) break
                        if (count == 0 || count > MAX_BYTES - output.size()) {
                            return ModelSnapshot.Refused(ModelPreflight.Unavailable)
                        }
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                    if (!MessageDigest.isEqual(expected, digest.digest())) {
                        return ModelSnapshot.Refused(ModelPreflight.Corrupt)
                    }
                    output.toByteArray()
                }
            } catch (_: IOException) {
                currentCoroutineContext().ensureActive()
                return ModelSnapshot.Refused(ModelPreflight.Unavailable)
            }
            return ModelSnapshot.Ready(VerifiedModel(asset.model, pin, content))
        }
    }
}
