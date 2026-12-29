package com.onelastcut.vision.reading

import java.awt.image.BufferedImage
import kotlin.math.floor

/** The part of a classic golden scene that holds its cloth and a bare margin. */
internal const val SCENE_MM_PER_PX = 0.5
internal const val SCENE_XMIN = 150.0
internal const val SCENE_YMAX = 845.0
internal const val SCENE_WIDTH = 1810 // 905 mm
internal const val SCENE_HEIGHT = 1300 // 650 mm

/** Bilinear 0.5 mm/px crop with x right and y down from (SCENE_XMIN, SCENE_YMAX), the same frame as warpMetricRaster. */
internal fun sceneCrop(image: BufferedImage, h: List<Double>): IntArray {
    val out = IntArray(SCENE_WIDTH * SCENE_HEIGHT)
    for (row in 0 until SCENE_HEIGHT) {
        for (col in 0 until SCENE_WIDTH) {
            val x = SCENE_XMIN + (col + 0.5) * SCENE_MM_PER_PX
            val y = SCENE_YMAX - (row + 0.5) * SCENE_MM_PER_PX
            val w = h[6] * x + h[7] * y + h[8]
            val u = (h[0] * x + h[1] * y + h[2]) / w
            val v = (h[3] * x + h[4] * y + h[5]) / w
            val u0 = floor(u).toInt()
            val v0 = floor(v).toInt()
            var rgb = 0
            for (shift in intArrayOf(16, 8, 0)) {
                fun c(px: Int, py: Int) = (image.getRGB(px, py) shr shift) and 255
                val fu = u - u0
                val fv = v - v0
                val top = c(u0, v0) * (1 - fu) + c(u0 + 1, v0) * fu
                val bottom = c(u0, v0 + 1) * (1 - fu) + c(u0 + 1, v0 + 1) * fu
                rgb = rgb or ((top * (1 - fv) + bottom * fv + 0.5).toInt() shl shift)
            }
            out[row * SCENE_WIDTH + col] = rgb
        }
    }
    return out
}
