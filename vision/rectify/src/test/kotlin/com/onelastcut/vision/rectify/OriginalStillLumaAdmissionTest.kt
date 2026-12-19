package com.onelastcut.vision.rectify

import com.onelastcut.core.model.CaptureId
import com.onelastcut.core.model.CaptureMeta
import com.onelastcut.core.model.DistortionCorrection
import com.onelastcut.core.model.GateState
import com.onelastcut.core.model.IntrinsicsSource
import com.onelastcut.core.model.Sha256
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs

class OriginalStillLumaAdmissionTest {
    private val metadata = CaptureMeta(
        CaptureId("original"), "rear", 31, 17, DistortionCorrection.UNAVAILABLE, IntrinsicsSource.ASSUMED,
        null, null, null, null, null, GateState(emptyList(), emptySet(), false),
    )

    @Test
    fun `checks a real JPEG snapshot and never aliases caller input or output`() {
        val jpeg = original()
        val expected = jpeg.copyOf()
        val digest = hash(expected)
        val result = assertIs<AdmittedOriginalJpeg>(AdmittedOriginalJpeg.admit(jpeg, digest, metadata))
        assertEquals(digest, result.sha256)
        assertEquals(31, result.encodedWidthPx)
        assertEquals(17, result.encodedHeightPx)
        jpeg.fill(0)
        result.copyJpeg().fill(1)
        assertContentEquals(expected, result.copyJpeg())
    }

    @Test
    fun `an altered same-size JPEG is not accepted using the original digest`() {
        val jpeg = original()
        val digest = hash(jpeg)
        jpeg[jpeg.size - 4] = (jpeg[jpeg.size - 4].toInt() xor 1).toByte()
        assertEquals(OriginalStillRefusal.HASH_MISMATCH, refusal(jpeg, digest))
        assertEquals(OriginalStillRefusal.HASH_FORMAT, refusal(jpeg, Sha256("A".repeat(64))))
    }

    @Test
    fun `a digest match cannot override a width height swap or oversize declaration`() {
        val jpeg = original()
        assertEquals(
            OriginalStillRefusal.EXTENT_MISMATCH,
            refusal(jpeg, capture = metadata.copy(widthPx = 17, heightPx = 31)),
        )
        assertEquals(OriginalStillRefusal.INPUT_LIMIT, refusal(jpeg, capture = metadata.copy(widthPx = Int.MAX_VALUE)))
        assertEquals(
            OriginalStillRefusal.INPUT_LIMIT,
            refusal(jpeg, capture = metadata.copy(widthPx = 6000, heightPx = 6000)),
        )
    }

    @Test
    fun `unexpected containers malformed segment extents and missing end marker refuse even with exact digest`() {
        val jpeg = original()
        val invalid = listOf(
            byteArrayOf(0, 1, 2, 3),
            jpeg.copyOf(jpeg.size - 2),
            jpeg.copyOf().apply {
                this[4] = -1
                this[5] = -1
            },
        )
        invalid.forEach { assertEquals(OriginalStillRefusal.JPEG_HEADER, refusal(it)) }
    }

    @Test
    fun `APP payload marker bytes do not change the encoded raster extent`() {
        val original = original()
        // APP1 is opaque to this checker, including apparent marker bytes inside its payload.
        val app1 = byteArrayOf(-1, -31, 0, 6, -1, -64, -1, -38)
        val jpeg = original.copyOfRange(0, 2) + app1 + original.copyOfRange(2, original.size)
        val result = assertIs<AdmittedOriginalJpeg>(AdmittedOriginalJpeg.admit(jpeg, hash(jpeg), metadata))
        assertEquals(31, result.encodedWidthPx)
        assertEquals(17, result.encodedHeightPx)
    }

    private fun refusal(
        bytes: ByteArray,
        sha256: Sha256 = hash(bytes),
        capture: CaptureMeta = metadata,
    ) = assertIs<OriginalStillAdmission.Refused>(AdmittedOriginalJpeg.admit(bytes, sha256, capture)).reason

    private fun original(): ByteArray {
        val image = BufferedImage(31, 17, BufferedImage.TYPE_INT_RGB)
        return ByteArrayOutputStream().also { check(ImageIO.write(image, "jpeg", it)) }.toByteArray()
    }

    private fun hash(jpeg: ByteArray) = Sha256(MessageDigest.getInstance("SHA-256").digest(jpeg).toHexString())
}
