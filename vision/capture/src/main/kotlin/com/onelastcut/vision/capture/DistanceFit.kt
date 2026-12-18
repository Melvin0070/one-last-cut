package com.onelastcut.vision.capture

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

private const val DIMENSIONS = 9
private const val STEP_TOLERANCE_MM = 1e-6

// A negative index denotes a coordinate constrained to zero by the table frame.
private fun xIndex(tag: Int) = if (tag == 0) -1 else maxOf(0, (tag - 2) * 2 + 1)
private fun yIndex(tag: Int) = if (tag < 2) -1 else xIndex(tag) + 1
private fun DoubleArray.coordinate(index: Int) = if (index < 0) 0.0 else this[index]

internal class DistanceFit(private val p: DoubleArray, val residuals: Map<TagPair, Double>) {
    val rms = sqrt(residuals.values.sumOf { it * it } / residuals.size)
    fun x(tag: Int) = p.coordinate(xIndex(tag))
    fun y(tag: Int) = p.coordinate(yIndex(tag))
    fun length(pair: TagPair) = hypot(
        x(pair.first.value) - x(pair.second.value),
        y(pair.first.value) - y(pair.second.value),
    )
}

internal fun rectangleSeed(data: Map<TagPair, Double>): DoubleArray {
    val left = data.getValue(TagPair.T0_T1)
    val right = data.getValue(TagPair.T1_T2)
    val far = data.getValue(TagPair.T3_T0)
    return doubleArrayOf(left, left + right, 0.0, 0.0, far, left, far, left + right, far)
}

internal fun fitDistances(data: Map<TagPair, Double>, seed: DoubleArray): DistanceFit? {
    var p = seed.copyOf()
    var fit = evaluate(p, data)
    repeat(80) {
        val step = gaussNewtonStep(p, fit) ?: return null
        if (step.maxOf { abs(it) } <= STEP_TOLERANCE_MM) return fit.takeIf { plausibleLayout(it) }
        // Backtrack on the actual distance objective rather than accepting a worse linearized step.
        var scale = 1.0
        var improved = false
        while (scale >= 1.0 / 4096) {
            val candidate = DoubleArray(DIMENSIONS) { p[it] + scale * step[it] }
            val next = evaluate(candidate, data)
            if (next.rms < fit.rms) {
                p = candidate
                fit = next
                improved = true
                break
            }
            scale /= 2
        }
        if (!improved) return null
    }
    return null
}

private fun evaluate(p: DoubleArray, data: Map<TagPair, Double>): DistanceFit {
    val positions = DistanceFit(p, emptyMap())
    return DistanceFit(p, data.mapValues { (pair, measured) -> positions.length(pair) - measured })
}

private fun gaussNewtonStep(p: DoubleArray, fit: DistanceFit): DoubleArray? {
    val augmented = fit.residuals.entries.map { (pair, residual) ->
        val ax = xIndex(pair.first.value)
        val ay = yIndex(pair.first.value)
        val bx = xIndex(pair.second.value)
        val by = yIndex(pair.second.value)
        val dx = p.coordinate(ax) - p.coordinate(bx)
        val dy = p.coordinate(ay) - p.coordinate(by)
        val length = hypot(dx, dy)
        if (length <= 1e-9 || !length.isFinite()) return null
        DoubleArray(DIMENSIONS + 1).apply {
            if (ax >= 0) this[ax] = dx / length
            if (ay >= 0) this[ay] = dy / length
            if (bx >= 0) this[bx] = -dx / length
            if (by >= 0) this[by] = -dy / length
            this[DIMENSIONS] = -residual
        }
    }
    return qrSolve(augmented)
}

private fun qrSolve(rows: List<DoubleArray>): DoubleArray? {
    // Givens QR avoids squaring the condition number of nearly degenerate tag layouts.
    for (col in 0 until DIMENSIONS) {
        val pivot = rows[col]
        for (row in col + 1 until rows.size) {
            val lower = rows[row]
            if (lower[col] == 0.0) continue
            val norm = hypot(pivot[col], lower[col])
            val cos = pivot[col] / norm
            val sin = lower[col] / norm
            for (j in col..DIMENSIONS) {
                val top = pivot[j]
                pivot[j] = cos * top + sin * lower[j]
                lower[j] = -sin * top + cos * lower[j]
            }
        }
        if (abs(pivot[col]) < 1e-8) return null
    }
    val step = DoubleArray(DIMENSIONS)
    for (i in step.indices.reversed()) {
        val row = rows[i]
        val known = (i + 1 until DIMENSIONS).sumOf { row[it] * step[it] }
        step[i] = (row[DIMENSIONS] - known) / row[i]
    }
    return step.takeIf { it.all(Double::isFinite) }
}

private fun plausibleLayout(fit: DistanceFit): Boolean {
    // The physical kit resolves the reflection and any folded quad ambiguity.
    if (fit.x(1) <= 0 || fit.x(2) <= fit.x(1) || !(fit.x(3) < fit.x(4) && fit.x(4) < fit.x(5))) return false
    if ((3..5).any { fit.y(it) <= maxOf(0.0, fit.y(2)) }) return false
    return listOf(listOf(0, 1, 4, 3), listOf(1, 2, 5, 4)).all { quad ->
        quad.indices.all { i ->
            val a = quad[i]
            val b = quad[(i + 1) % 4]
            val c = quad[(i + 2) % 4]
            val ux = fit.x(b) - fit.x(a)
            val uy = fit.y(b) - fit.y(a)
            val vx = fit.x(c) - fit.x(b)
            val vy = fit.y(c) - fit.y(b)
            // Refuse essentially collinear corners where the tape cannot locate a centre robustly.
            ux * vy - uy * vx > 0.01 * hypot(ux, uy) * hypot(vx, vy)
        }
    }
}
