package com.onelastcut.vision.rectify

import com.onelastcut.core.model.CaptureMeta
import com.onelastcut.core.model.Sha256
import java.security.MessageDigest

internal sealed interface OriginalStillAdmission {
    data class Refused(val reason: OriginalStillRefusal) : OriginalStillAdmission
}

internal enum class OriginalStillRefusal {
    INPUT_LIMIT,
    HASH_FORMAT,
    HASH_MISMATCH,
    JPEG_HEADER,
    EXTENT_MISMATCH,
}

/**
 * Header-checked raw JPEG snapshot. Does not attest that the source is a capture, is decodable, or has sensor axes.
 * A trusted saver must supply the independent expected digest. EXIF, rotationDegrees and gate flags do not prove
 * that JPEG pixels are sensor-aligned, unmirrored, or uncropped. No luma or measurement token is produced here.
 */
internal class AdmittedOriginalJpeg private constructor(
    val sha256: Sha256,
    val encodedWidthPx: Int,
    val encodedHeightPx: Int,
    private val jpeg: ByteArray,
) : OriginalStillAdmission {
    fun copyJpeg(): ByteArray = jpeg.copyOf()

    companion object {
        fun admit(bytes: ByteArray, expected: Sha256, capture: CaptureMeta): OriginalStillAdmission {
            if (bytes.size !in 4..MAX_JPEG_BYTES || !boundedExtent(capture.widthPx, capture.heightPx)) {
                return refuse(OriginalStillRefusal.INPUT_LIMIT)
            }
            val hex = expected.hex
            if (hex.length != 64 || hex.any { it !in "0123456789abcdef" }) {
                return refuse(OriginalStillRefusal.HASH_FORMAT)
            }
            // Hash, inspect and retain the same owned snapshot, never re-read mutable input or a path.
            val owned = bytes.copyOf()
            val sha256 = Sha256(MessageDigest.getInstance("SHA-256").digest(owned).toHexString())
            if (sha256 != expected) return refuse(OriginalStillRefusal.HASH_MISMATCH)
            val extent = jpegHeaderExtent(owned) ?: return refuse(OriginalStillRefusal.JPEG_HEADER)
            if (extent.first != capture.widthPx || extent.second != capture.heightPx) {
                return refuse(OriginalStillRefusal.EXTENT_MISMATCH)
            }
            return AdmittedOriginalJpeg(sha256, extent.first, extent.second, owned)
        }
    }
}

private const val MAX_JPEG_BYTES = 24 * 1024 * 1024
private const val MAX_SIDE = 6144
private const val MAX_PIXELS = 16_000_000L

private fun boundedExtent(w: Int, h: Int) = w in 1..MAX_SIDE && h in 1..MAX_SIDE && w.toLong() * h <= MAX_PIXELS

private fun refuse(reason: OriginalStillRefusal) = OriginalStillAdmission.Refused(reason)

/** Inspect pre-scan JPEG segment framing and the encoded raster extent, not the compressed scan data. */
private fun jpegHeaderExtent(bytes: ByteArray): Pair<Int, Int>? {
    fun u8(i: Int) = bytes[i].toInt() and 255
    fun u16(i: Int) = u8(i) * 256 + u8(i + 1)
    if (u16(0) != 0xffd8 || u16(bytes.size - 2) != 0xffd9) return null
    val eoi = bytes.size - 2
    var i = 2
    var extent: Pair<Int, Int>? = null
    var components = 0
    while (i < eoi) {
        if (u8(i++) != 0xff) return null
        while (i < eoi && u8(i) == 0xff) i++
        if (i >= eoi - 2) return null
        val marker = u8(i++)
        val length = u16(i)
        if (length < 2 || length > eoi - i) return null
        when (marker) {
            0xc0, 0xc2 -> {
                if (extent != null || length < 8 || u8(i + 2) != 8) return null
                components = u8(i + 7)
                if (components !in listOf(1, 3) || length != 8 + 3 * components) return null
                val h = u16(i + 3)
                val w = u16(i + 5)
                if (!boundedExtent(w, h)) return null
                extent = w to h
            }
            0xda -> {
                if (extent == null || length < 6 || i + length >= eoi) return null
                val scanComponents = u8(i + 2)
                return extent.takeIf { scanComponents in 1..components && length == 6 + 2 * scanComponents }
            }
            0xc4, 0xdb, 0xdd, in 0xe0..0xef, 0xfe -> Unit
            else -> return null
        }
        i += length
    }
    return null
}
