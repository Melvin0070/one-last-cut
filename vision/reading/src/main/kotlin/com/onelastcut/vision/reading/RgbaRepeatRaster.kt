package com.onelastcut.vision.reading

import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Borrowed row-major sRGB RGBA pixels from an already rectified raster and its conservative
 * usable-cell mask. Both buffers must remain unchanged during estimation. Non-opaque pixels
 * cannot supply Lab lightness. This adapter neither rectifies pixels nor makes a cloth mask.
 */
class RgbaRepeatRaster(
    override val widthPx: Int,
    override val heightPx: Int,
    override val pitch: Mm,
    override val topLeftTable: PointMm,
    private val rgba: ByteArray,
    private val usable: BooleanArray,
) : MetricRepeatRaster {
    init {
        val cells = widthPx.toLong() * heightPx
        require(widthPx > 0 && heightPx > 0 && cells == usable.size.toLong() && cells * 4 == rgba.size.toLong())
    }

    override fun isUsable(x: Int, y: Int): Boolean = usable[y * widthPx + x]

    override fun lightness(x: Int, y: Int): Int? {
        val offset = 4 * (y * widthPx + x)
        if (rgba[offset + 3].toInt() and 255 != 255) return null
        val luminance = 0.2126729 * linearChannel(offset) +
            0.7151522 * linearChannel(offset + 1) + 0.0721750 * linearChannel(offset + 2)
        val lightness = if (luminance > 216.0 / 24389) {
            116 * Math.cbrt(luminance) - 16
        } else {
            (24389.0 / 27) * luminance
        }
        return (lightness * 255 / 100).roundToInt().coerceIn(0, 255)
    }

    private fun linearChannel(offset: Int): Double = LINEAR_SRGB[rgba[offset].toInt() and 255]
}

private val LINEAR_SRGB = DoubleArray(256) { code ->
    val value = code / 255.0
    if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
}
