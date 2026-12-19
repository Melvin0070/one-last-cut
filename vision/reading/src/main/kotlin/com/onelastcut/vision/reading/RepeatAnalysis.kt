package com.onelastcut.vision.reading

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

internal fun analyzeRepeat(samples: RepeatSamples, area: RepeatArea): RepeatProposal {
    val signal = flatten(samples.luma, samples.side)
    val contrast = deviation(signal)
    if (samples.subpixelRms > maxOf(5.0, 2.5 * contrast)) {
        return RepeatProposal.NoEstimate(RepeatRefusal.UNDERSAMPLED_TEXTURE)
    }
    if (contrast < 2.0) return RepeatProposal.Plain
    val feature = if (contrast < 6.0) gradient(signal, samples.side) else signal
    val spectrum = RepeatSpectrum(feature, samples.side)
    val limit = samples.side / 2
    val peaks = findPeaks(spectrum, limit) ?: return RepeatProposal.NoEstimate(RepeatRefusal.PEAK_LIMIT)
    if (peaks.any { it.length < MIN_LAG && it.height >= 0.5 }) {
        return RepeatProposal.NoEstimate(RepeatRefusal.UNDERSAMPLED_TEXTURE)
    }
    val pool = peaks.filter { it.length >= MIN_LAG }.sortedBy { it.length }
    val first = pool.firstOrNull() ?: return RepeatProposal.Irregular
    val second = pool.firstOrNull { independent(first, it) }
    val support = latticeSupport(first, second, pool, limit)
    val confidence = minOf(first.height, second?.height ?: first.height) * support.hits / support.predicted
    if (confidence < 0.2) return RepeatProposal.Irregular
    return RepeatProposal.Regular(
        mmVector(first.x, first.y), second?.let { mmVector(it.x, it.y) },
        confidence, support.hits, support.predicted, area,
    )
}

private const val MIN_LAG = 10.0
private const val PEAK_FLOOR = 0.3
internal const val PEAK_RADIUS = 5
private const val MAX_PEAKS = 4096

private data class Peak(val x: Double, val y: Double, val height: Double) {
    val length = hypot(x, y)
}

private fun findPeaks(spectrum: RepeatSpectrum, limit: Int): List<Peak>? {
    val peaks = ArrayList<Peak>()
    for (y in -limit..limit) {
        for (x in 0..limit) {
            if ((x == 0 && y <= 0) || x * x + y * y > limit * limit || x * x + y * y < 4) continue
            val height = spectrum.corrected(x, y)
            if (height < PEAK_FLOOR) continue
            val centre = spectrum.tapered(x, y)
            var maximum = true
            neighbors@ for (dy in -PEAK_RADIUS..PEAK_RADIUS) {
                for (dx in -PEAK_RADIUS..PEAK_RADIUS) {
                    if (dx * dx + dy * dy !in 1..PEAK_RADIUS * PEAK_RADIUS) continue
                    if (spectrum.tapered(x + dx, y + dy) > centre) {
                        maximum = false
                        break@neighbors
                    }
                }
            }
            if (!maximum) continue
            // Refine on overlap-corrected samples so the taper doesn't systematically shorten long repeats.
            val u = x + vertex(spectrum.corrected(x - 1, y), height, spectrum.corrected(x + 1, y))
            val v = y + vertex(spectrum.corrected(x, y - 1), height, spectrum.corrected(x, y + 1))
            val score = height.coerceAtMost(1.0)
            val p = if (u < -1e-6 || (abs(u) <= 1e-6 && v < 0)) Peak(-u, -v, score) else Peak(u, v, score)
            if (p.length <= limit) peaks.add(p)
            if (peaks.size > MAX_PEAKS) return null
        }
    }
    return peaks
}

private fun vertex(a: Double, b: Double, c: Double): Double {
    val curvature = a - 2 * b + c
    return if (curvature < -1e-8) (0.5 * (a - c) / curvature).coerceIn(-0.5, 0.5) else 0.0
}

private fun independent(a: Peak, b: Peak): Boolean =
    abs(a.x * b.y - a.y * b.x) > maxOf(2.0 * maxOf(a.length, b.length), 0.08 * a.length * b.length)

private data class Support(val hits: Int, val predicted: Int)

private fun latticeSupport(a: Peak, b: Peak?, peaks: List<Peak>, limit: Int): Support {
    var predicted = 0
    var hits = 0
    for (i in -2..2) {
        for (j in if (b == null) 0..0 else -2..2) {
            if (i == 0 && j == 0) continue
            val x = a.x * i + (b?.x ?: 0.0) * j
            val y = a.y * i + (b?.y ?: 0.0) * j
            val length = hypot(x, y)
            if (length < MIN_LAG || length > limit) continue
            predicted++
            if (peaks.any { distanceSquared(x, y, it.x, it.y) <= 4 || distanceSquared(x, y, -it.x, -it.y) <= 4 }) hits++
        }
    }
    return Support(hits, maxOf(1, predicted))
}

private fun distanceSquared(x: Double, y: Double, u: Double, v: Double) = (x - u) * (x - u) + (y - v) * (y - v)

private fun deviation(a: DoubleArray): Double {
    val mean = a.average()
    return sqrt(a.sumOf { (it - mean) * (it - mean) } / a.size)
}

/** Three separable running-box passes approximate a Gaussian with 50 mm sigma, in O(n²). */
private fun flatten(luma: DoubleArray, n: Int): DoubleArray {
    var illumination = luma.copyOf()
    val scratch = DoubleArray(luma.size)
    repeat(3) {
        boxBlur(illumination, scratch, n, 49, vertical = false)
        boxBlur(scratch, illumination, n, 49, vertical = true)
    }
    val average = luma.average()
    for (i in illumination.indices) {
        illumination[i] =
            (luma[i] - illumination[i]) * average / maxOf(1.0, illumination[i])
    }
    return illumination
}

private fun boxBlur(source: DoubleArray, target: DoubleArray, n: Int, radius: Int, vertical: Boolean) {
    val stride = if (vertical) n else 1
    val divisor = (2 * radius + 1).toDouble()
    for (i in 0 until n) {
        val base = if (vertical) i else i * n
        var sum = source[base] * (radius + 1)
        for (j in 1..radius) sum += source[base + j * stride]
        for (j in 0 until n) {
            target[base + j * stride] = sum / divisor
            val right = minOf(n - 1, j + radius + 1)
            val left = maxOf(0, j - radius)
            sum += source[base + right * stride] - source[base + left * stride]
        }
    }
}

private fun gradient(signal: DoubleArray, n: Int): DoubleArray = DoubleArray(signal.size) { i ->
    val x = i % n
    val y = i / n
    val left = if (x > 0) i - 1 else i
    val right = if (x + 1 < n) i + 1 else i
    val above = if (y > 0) i - n else i
    val below = if (y + 1 < n) i + n else i
    hypot(signal[right] - signal[left], signal[below] - signal[above])
}
