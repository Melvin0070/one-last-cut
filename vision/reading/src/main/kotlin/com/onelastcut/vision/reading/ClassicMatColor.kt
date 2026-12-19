package com.onelastcut.vision.reading

import kotlin.math.pow
import kotlin.math.sqrt

internal object ClassicMatColor {
    private val linear = DoubleArray(256) {
        val s = it / 255.0
        if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
    }

    private fun pivot(t: Double): Double = if (t > 216.0 / 24389) Math.cbrt(t) else (24389.0 / 27 * t + 16) / 116

    fun lab(rgb: Int, into: DoubleArray) {
        val r = linear[(rgb ushr 16) and 255]
        val g = linear[(rgb ushr 8) and 255]
        val b = linear[rgb and 255]
        val x = pivot((0.4124564 * r + 0.3575761 * g + 0.1804375 * b) / 0.95047)
        val y = pivot(0.2126729 * r + 0.7151522 * g + 0.0721750 * b)
        val z = pivot((0.0193339 * r + 0.1191920 * g + 0.9503041 * b) / 1.08883)
        into[0] = 116 * y - 16
        into[1] = 500 * (x - y)
        into[2] = 200 * (y - z)
    }

    fun distance(a: DoubleArray, b: DoubleArray): Double {
        val dl = a[0] - b[0]
        val da = a[1] - b[1]
        val db = a[2] - b[2]
        return sqrt(dl * dl + da * da + db * db)
    }

    data class Split(val foregroundBin: Int, val separability: Double)

    fun otsu(hist: IntArray): Split? {
        val count = hist.sum()
        val sum = hist.indices.sumOf { it.toDouble() * hist[it] }
        val variance = hist.indices.sumOf {
            val offset = it - sum / count
            hist[it] * offset * offset
        }
        if (variance <= 0) return null
        var left = 0
        var leftSum = 0.0
        var best = 0.0
        var split = 0
        for (i in hist.indices) {
            if (hist[i] == 0) continue
            left += hist[i]
            val right = count - left
            if (right == 0) break
            leftSum += i.toDouble() * hist[i]
            val difference = leftSum / left - (sum - leftSum) / right
            val between = left.toDouble() * right / count * difference * difference
            if (between > best) {
                best = between
                split = i + 1
            }
        }
        return Split(split, best / variance)
    }
}
