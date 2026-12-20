package com.onelastcut.vision.rectify

import android.graphics.Bitmap
import android.graphics.BitmapFactory

internal class SensorPixels(val luma: ByteArray, val rgba: ByteArray)

/** BitmapFactory decodes encoded axes, unlike EXIF-aware image loaders. Never scale or rotate here. */
internal fun decodeSensorJpeg(jpeg: AdmittedOriginalJpeg, isCancelled: () -> Boolean): SensorPixels? {
    val bytes = jpeg.copyJpeg()
    val bitmap = BitmapFactory.decodeByteArray(
        bytes, 0, bytes.size,
        BitmapFactory.Options().apply {
            inScaled = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
        },
    ) ?: return null
    try {
        val width = jpeg.encodedWidthPx
        val height = jpeg.encodedHeightPx
        if (bitmap.width != width || bitmap.height != height || isCancelled()) return null
        val luma = ByteArray(width * height)
        val rgba = ByteArray(width * height * 4)
        val row = IntArray(width)
        for (y in 0 until height) {
            if (isCancelled()) return null
            bitmap.getPixels(row, 0, width, 0, y, width, 1)
            for (x in row.indices) {
                val colour = row[x]
                val r = (colour ushr 16) and 255
                val g = (colour ushr 8) and 255
                val b = colour and 255
                val i = y * width + x
                // Full-range BT.601 luma for marker detection; raster retains the decoded colour.
                luma[i] = ((77 * r + 150 * g + 29 * b + 128) ushr 8).toByte()
                rgba[i * 4] = r.toByte()
                rgba[i * 4 + 1] = g.toByte()
                rgba[i * 4 + 2] = b.toByte()
                rgba[i * 4 + 3] = -1
            }
        }
        return SensorPixels(luma, rgba)
    } finally {
        bitmap.recycle()
    }
}
