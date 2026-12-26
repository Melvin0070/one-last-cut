package com.onelastcut.vision.reading

import com.onelastcut.core.model.PointMm
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot

/** Registered 0.5 mm raster; origin is the upper-left pixel edge, table y increases upwards. */
internal class EdgeRefineRaster private constructor(
    val width: Int,
    val height: Int,
    val origin: PointMm,
    val lightness: FloatArray,
    private val probabilitySize: Int,
    val probabilityAtIndex: (Int) -> Float,
) {
    constructor(width: Int, height: Int, origin: PointMm, lightness: FloatArray, probability: FloatArray) :
        this(width, height, origin, lightness, probability.size, { probability[it] })

    constructor(origin: PointMm, lightness: FloatArray, candidate: ModelMaskAdmissionCandidate) : this(
        candidate.registration.width, candidate.registration.height, origin, lightness,
        if (candidate.hasRaster) checkNotNull(candidate.registration.pixelCount) else 0,
        candidate::probabilityAtIndex,
    )

    fun validShape(): Boolean {
        val count = width.toLong() * height
        return width in 2..8192 && height in 2..8192 && count <= 12_582_912 &&
            count == lightness.size.toLong() && count == probabilitySize.toLong() &&
            abs(origin.x.value) <= EDGE_COORD_MM && abs(origin.y.value) <= EDGE_COORD_MM
    }
}

internal data class EdgeRefineVec(val x: Double, val y: Double) {
    operator fun plus(other: EdgeRefineVec) = EdgeRefineVec(x + other.x, y + other.y)
    operator fun minus(other: EdgeRefineVec) = EdgeRefineVec(x - other.x, y - other.y)
    operator fun times(scale: Double) = EdgeRefineVec(x * scale, y * scale)
    fun length() = hypot(x, y)
    fun dot(other: EdgeRefineVec) = x * other.x + y * other.y
    fun cross(other: EdgeRefineVec) = x * other.y - y * other.x
}

/** Gaussian (σ = 1 pixel, truncated at 3σ) composed with separable Sobel. Only visited pixels are convolved. */
internal class EdgeRefineSampler(private val raster: EdgeRefineRaster) {
    private val gaussian = DoubleArray(7) { exp(-0.5 * (it - 3) * (it - 3).toDouble()) }.let { taps ->
        val sum = taps.sum()
        DoubleArray(taps.size) { taps[it] / sum }
    }
    private val smooth = DoubleArray(9) { tap(it - 1) + 2 * tap(it) + tap(it + 1) }
    private val derivative = DoubleArray(9) { tap(it - 1) - tap(it + 1) }
    private val cache = HashMap<Int, EdgeRefineVec>()

    private fun tap(i: Int) = gaussian.getOrElse(i - 1) { 0.0 }

    fun probability(p: EdgeRefineVec): Double? = sample(p) { x, y ->
        raster.probabilityAtIndex(y * raster.width + x).toDouble().takeIf { it in 0.0..1.0 }
    }

    fun lightness(p: EdgeRefineVec): Double? = sample(p, read = ::light)

    fun projected(p: EdgeRefineVec, normal: EdgeRefineVec): Double? = sample(p, 4) { x, y ->
        gradient(x, y)?.dot(normal)
    }

    private fun light(x: Int, y: Int): Double? =
        raster.lightness[y * raster.width + x].toDouble().takeIf { it in 0.0..100.0 }

    private fun gradient(x: Int, y: Int): EdgeRefineVec? {
        val index = y * raster.width + x
        cache[index]?.let { return it }
        var dx = 0.0
        var dy = 0.0
        for (j in 0..8) {
            var v = 0.0
            var d = 0.0
            for (i in 0..8) {
                val l = light(x + i - 4, y + j - 4) ?: return null
                v += smooth[i] * l
                d += derivative[i] * l
            }
            dx += smooth[j] * d
            dy -= derivative[j] * v
        }
        val pixel = EdgeRefineVec(dx / 8, dy / 8)
        if (cache.size == 65_536) cache.clear()
        cache[index] = pixel
        return pixel
    }

    private inline fun sample(p: EdgeRefineVec, halo: Int = 0, read: (Int, Int) -> Double?): Double? {
        val px = (p.x - raster.origin.x.value) * 2.0 - 0.5
        val py = (raster.origin.y.value - p.y) * 2.0 - 0.5
        if (!(px >= halo && px < raster.width - halo - 1 && py >= halo && py < raster.height - halo - 1)) return null
        val x = floor(px).toInt()
        val y = floor(py).toInt()
        val a = read(x, y) ?: return null
        val b = read(x + 1, y) ?: return null
        val c = read(x, y + 1) ?: return null
        val d = read(x + 1, y + 1) ?: return null
        val u = px - x
        val v = py - y
        return (a * (1 - u) + b * u) * (1 - v) + (c * (1 - u) + d * u) * v
    }
}
