package com.onelastcut.ml

import com.onelastcut.core.model.Sha256
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ModelPreflightTest {
    @Test
    fun `matches the trusted pin after streaming the complete synthetic asset`() {
        val asset = SyntheticAsset(syntheticBytes())
        assertEquals(ModelPreflight.Verified, verifyModel(syntheticPin) { asset })
        assertTrue(asset.reachedEnd)
        assertTrue(asset.closed)
    }

    @Test
    fun `refuses late corruption and truncation`() {
        for (bytes in listOf(syntheticBytes().apply { this[lastIndex] = 0 }, syntheticBytes().copyOf(10_000))) {
            val asset = SyntheticAsset(bytes)
            assertEquals(ModelPreflight.Corrupt, verifyModel(syntheticPin) { asset })
            assertTrue(asset.closed)
        }
    }

    @Test
    fun `missing and invalid manifest pins are unavailable without opening the asset`() {
        for (pin in listOf(null, Sha256("not-a-pin"), Sha256(syntheticPin.hex.uppercase()))) {
            assertEquals(ModelPreflight.Unavailable, verifyModel(pin) { error("Must not open asset") })
        }
    }

    @Test
    fun `missing and unreadable assets are unavailable`() {
        assertEquals(ModelPreflight.Unavailable, verifyModel(syntheticPin) { null })
        assertEquals(
            ModelPreflight.Unavailable,
            verifyModel(syntheticPin) {
                throw IOException("synthetic open error")
            },
        )
        val asset = SyntheticAsset(syntheticBytes(), failRead = true)
        assertEquals(ModelPreflight.Unavailable, verifyModel(syntheticPin) { asset })
        assertTrue(asset.closed)
    }

    private class SyntheticAsset(bytes: ByteArray, private val failRead: Boolean = false) : InputStream() {
        private val source = ByteArrayInputStream(bytes)
        var closed = false
            private set
        var reachedEnd = false
            private set

        override fun read(): Int = error("Expected bulk reads")

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (failRead && source.available() < 20_000) throw IOException("synthetic mid-stream error")
            return source.read(buffer, offset, minOf(length, 73)).also { reachedEnd = it == -1 }
        }

        override fun close() {
            closed = true
            source.close()
        }
    }
}

// Generated JVM test bytes and their independently computed digest, not a shipped model or manifest pin.
internal val syntheticPin = Sha256("93a6015a3874a774dd59fdd5db19414b301525381eb5ddcc265cdcc68bb9d350")
internal fun syntheticBytes() = ByteArray(20_000) { (it % 251).toByte() }
