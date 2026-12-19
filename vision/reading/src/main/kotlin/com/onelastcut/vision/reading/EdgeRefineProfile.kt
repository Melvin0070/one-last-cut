package com.onelastcut.vision.reading

import kotlin.math.abs

internal sealed interface EdgeRefineProbe {
    data class Sample(val bandWidth: Double, val offset: Double?, val atLimit: Boolean) : EdgeRefineProbe
    data class Unsupported(val reason: EdgeRefineReason) : EdgeRefineProbe
}

private data class Band(val inner: Double, val outer: Double)
private const val STEP = 0.25
private const val SNAP_STEPS = 12
private const val BAND_STEPS = 48

internal fun edgeRefineProbe(raster: EdgeRefineSampler, p: EdgeRefineVec, normal: EdgeRefineVec): EdgeRefineProbe {
    fun unsupported() = EdgeRefineProbe.Unsupported(EdgeRefineReason.RASTER_SUPPORT)
    val profile = DoubleArray(2 * SNAP_STEPS + 1) { i ->
        raster.projected(p + normal * ((i - SNAP_STEPS) * STEP), normal) ?: return unsupported()
    }
    val tangent = EdgeRefineVec(-normal.y, normal.x)
    val patch = DoubleArray(121) { i ->
        raster.projected(p + tangent * (i % 11 - 5).toDouble() + normal * (i / 11 - 5).toDouble(), normal)
            ?: return unsupported()
    }
    val centre = median(patch)
    val noise = median(DoubleArray(patch.size) { abs(patch[it] - centre) })
    val band = confidenceBand(raster, p, normal) ?: return EdgeRefineProbe.Unsupported(EdgeRefineReason.CONFIDENCE_BAND)
    // Contrast is measured on independently probed material and background flanks, not from the peak's sign.
    val contrasts = DoubleArray(5) { i ->
        val base = p + tangent * (i - 2).toDouble()
        val inner = raster.lightness(base + normal * minOf(-3.5, band.inner - 0.5)) ?: return unsupported()
        val outer = raster.lightness(base + normal * maxOf(3.5, band.outer + 0.5)) ?: return unsupported()
        outer - inner
    }
    val contrast = median(contrasts)
    val strengths = DoubleArray(profile.size) { abs(profile[it]) }
    val best = strengths.indices.maxBy { strengths[it] }
    val atLimit =
        strengths[best] > 1e-6 && (strengths.first() == strengths[best] || strengths.last() == strengths[best])
    fun rejected() = EdgeRefineProbe.Sample(band.outer - band.inner, null, atLimit)
    // A 1 L* observability floor also rejects nominally noiseless flat/near-flat profiles.
    if (atLimit || best == 0 || best == strengths.lastIndex || abs(contrast) < 1.0 ||
        profile[best] * contrast <= 0 || strengths[best] < maxOf(0.5, 3 * noise)
    ) {
        return rejected()
    }
    if (strengths.indices.any { i ->
            abs(i - best) > 1 && strengths[i] >= 0.7 * strengths[best] &&
                (i == 0 || strengths[i] >= strengths[i - 1]) &&
                (i == strengths.lastIndex || strengths[i] >= strengths[i + 1])
        }
    ) {
        return rejected()
    }
    val before = strengths[best - 1]
    val after = strengths[best + 1]
    val curvature = before - 2 * strengths[best] + after
    if (curvature >= 0) return rejected()
    val vertex = 0.5 * (before - after) / curvature
    val offset = (best - SNAP_STEPS + vertex) * STEP
    if (abs(vertex) > 0.5 || abs(offset) >= 3.0 || offset !in band.inner - 1..band.outer + 1) return rejected()
    return EdgeRefineProbe.Sample(band.outer - band.inner, offset, false)
}

private fun confidenceBand(raster: EdgeRefineSampler, p: EdgeRefineVec, normal: EdgeRefineVec): Band? {
    val value = raster.probability(p) ?: return null
    if (value !in 0.3..0.7) return null
    fun crossing(direction: Int, threshold: Double): Double? {
        var previous = value
        for (i in 1..BAND_STEPS) {
            val sample = raster.probability(p + normal * (direction * i * STEP)) ?: return null
            // Refuse reversal before the crossing: the two levels must describe one local transition.
            if (direction * (sample - previous) > 1e-6) return null
            if (direction * (sample - threshold) <= 0) {
                val fraction = if (sample == previous) 0.0 else (threshold - previous) / (sample - previous)
                return direction * (i - 1 + fraction) * STEP
            }
            previous = sample
        }
        return null
    }
    val inner = crossing(-1, 0.7) ?: return null
    val outer = crossing(1, 0.3) ?: return null
    return Band(inner, outer)
}

internal fun median(values: DoubleArray): Double {
    values.sort()
    return (values[(values.size - 1) / 2] + values[values.size / 2]) / 2
}
