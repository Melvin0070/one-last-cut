package com.onelastcut.vision.rectify

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

internal data class PlanePoint(val x: Double, val y: Double) {
    operator fun minus(other: PlanePoint) = PlanePoint(x - other.x, y - other.y)
    fun cross(other: PlanePoint) = x * other.y - y * other.x
    fun norm() = hypot(x, y)
    fun isFinite() = x.isFinite() && y.isFinite()
}

/** Scale-free numerical guards, not measurement acceptance thresholds. */
private const val NUMERIC_EPS = 1e-10

internal fun List<PlanePoint>.winds(sign: Int): Boolean = size == 4 && indices.all { i ->
    val a = this[(i + 1) % 4] - this[i]
    val b = this[(i + 2) % 4] - this[(i + 1) % 4]
    val angle = sign * a.cross(b) / (a.norm() * b.norm())
    angle.isFinite() && angle > NUMERIC_EPS
}

internal fun List<PlanePoint>.diagonalCentre(): PlanePoint? {
    val (a, b, c, d) = this
    val r = c - a
    val s = d - b
    val det = r.cross(s)
    val sin = det / (r.norm() * s.norm())
    if (!sin.isFinite() || abs(sin) <= NUMERIC_EPS) return null
    val t = (b - a).cross(s) / det
    return PlanePoint(a.x + t * r.x, a.y + t * r.y).takeIf { t > 0 && t < 1 && it.isFinite() }
}

internal class FitNormalization(val origin: PlanePoint, val scale: Double) {
    fun normalize(p: PlanePoint) = PlanePoint((p.x - origin.x) * scale, (p.y - origin.y) * scale)
    fun matrix() = doubleArrayOf(scale, 0.0, -origin.x * scale, 0.0, scale, -origin.y * scale, 0.0, 0.0, 1.0)
    fun inverse() = doubleArrayOf(1 / scale, 0.0, origin.x, 0.0, 1 / scale, origin.y, 0.0, 0.0, 1.0)
}

private fun similarity(points: List<PlanePoint>): FitNormalization? {
    val n = points.size.toDouble()
    val origin = PlanePoint(points.sumOf { it.x / n }, points.sumOf { it.y / n })
    val meanRadius = points.sumOf { (it - origin).norm() / n }
    val scale = sqrt(2.0) / meanRadius
    return FitNormalization(origin, scale).takeIf { origin.isFinite() && scale.isFinite() && scale > 0 }
}

internal class Projective private constructor(private val coefficients: DoubleArray) {
    fun rowMajor(): List<Double> = coefficients.toList()

    private fun denominator(p: PlanePoint) = coefficients[6] * p.x + coefficients[7] * p.y + coefficients[8]

    fun map(p: PlanePoint): PlanePoint? {
        val (a, b, c, d, e) = coefficients
        val w = denominator(p)
        return PlanePoint((a * p.x + b * p.y + c) / w, (d * p.x + e * p.y + coefficients[5]) / w)
            .takeIf { it.isFinite() }
    }

    private fun supportsHull(points: List<PlanePoint>): Boolean {
        val ds = points.map(::denominator)
        if (ds.any { !it.isFinite() }) return false
        val guard = ds.maxOf(::abs) * NUMERIC_EPS
        // The denominator is affine. Equal strict signs on every corner exclude a horizon across the hull.
        return ds.all { it > guard } || ds.all { it < -guard }
    }

    companion object {
        fun reflectedPair(
            normalized: DoubleArray,
            source: FitNormalization,
            target: FitNormalization,
        ): ProjectivePair? {
            val inv = adjugate(normalized)
            val det = (0..2).sumOf { normalized[it] * inv[3 * it] }
            val norm = normalized.maxOf(::abs)
            // With h33=1 and no horizon on the normalized hull, the sign at its centroid is det(H).
            // The unmirrored sensor image (y down) and the table (y toward the far side) have opposite winding.
            if (!det.isFinite() || det >= -NUMERIC_EPS * norm * norm * norm) return null
            val forward = multiply(target.inverse(), multiply(normalized, source.matrix()))
            val backward = multiply(source.inverse(), multiply(inv, target.matrix()))
            if ((forward + backward).any { !it.isFinite() }) return null
            return ProjectivePair(Projective(forward), Projective(backward))
        }
    }

    internal data class ProjectivePair(val tableToImage: Projective, val imageToTable: Projective) {
        fun supports(table: List<PlanePoint>, image: List<PlanePoint>) =
            tableToImage.supportsHull(table) && imageToTable.supportsHull(image)
    }
}

internal fun adjugate(h: DoubleArray): DoubleArray {
    val (a, b, c, d, e) = h
    val f = h[5]
    val g = h[6]
    val i = h[7]
    val j = h[8]
    return doubleArrayOf(
        e * j - f * i, c * i - b * j, b * f - c * e,
        f * g - d * j, a * j - c * g, c * d - a * f,
        d * i - e * g, b * g - a * i, a * e - b * d,
    )
}

private fun multiply(a: DoubleArray, b: DoubleArray) = DoubleArray(9) { i ->
    (0..2).sumOf { a[(i / 3) * 3 + it] * b[it * 3 + i % 3] }
}

/** Normalized, deterministic all-point linear fit. Not USAC/MAGSAC or geometric (LM) refinement. */
internal fun fitTableToImage(table: List<PlanePoint>, image: List<PlanePoint>): Projective.ProjectivePair? {
    if (table.size != image.size || table.size < 4) return null
    val source = similarity(table) ?: return null
    val target = similarity(image) ?: return null
    // A horizon-free transform can be normalized to h33=1 at the source centroid.
    val rows = Array(table.size * 2) { i ->
        val (x, y) = source.normalize(table[i / 2])
        val (u, v) = target.normalize(image[i / 2])
        if (i % 2 == 0) {
            doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y, u)
        } else {
            doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y, v)
        }
    }
    val h = solveQr(rows) ?: return null
    return Projective.reflectedPair(h, source, target)
}

private fun solveQr(rows: Array<DoubleArray>): DoubleArray? {
    val last = 8
    if (rows.size < last || rows.any { row -> row.any { !it.isFinite() } }) return null
    // Givens QR avoids forming normal equations, which would square the condition number.
    val columnScale = rows.maxOf { row -> row.take(last).maxOf(::abs) }
    for (col in 0 until last) {
        for (i in rows.lastIndex downTo col + 1) {
            val a = rows[col][col]
            val b = rows[i][col]
            if (b == 0.0) continue
            val r = hypot(a, b)
            val c = a / r
            val s = b / r
            for (j in col..last) {
                val value = rows[col][j]
                rows[col][j] = c * value + s * rows[i][j]
                rows[i][j] = -s * value + c * rows[i][j]
            }
        }
        if (!rows[col][col].isFinite() || abs(rows[col][col]) <= NUMERIC_EPS * columnScale) return null
    }
    val h = DoubleArray(9)
    h[last] = 1.0
    for (i in last - 1 downTo 0) {
        var rhs = rows[i][last]
        for (j in i + 1 until last) rhs -= rows[i][j] * h[j]
        h[i] = rhs / rows[i][i]
    }
    return h.takeIf { it.all(Double::isFinite) }
}

internal enum class FitRefinement { CONVERGED, LINEAR_FALLBACK }

internal data class RefinedProjective(val fit: Projective.ProjectivePair, val path: FitRefinement)

/** Bounded LM in normalized coordinates; similarity scaling preserves the pixel least-squares objective. */
internal fun refineTableToImage(
    table: List<PlanePoint>,
    image: List<PlanePoint>,
    linear: Projective.ProjectivePair,
    maxIterations: Int = 30,
): RefinedProjective {
    val fallback = RefinedProjective(linear, FitRefinement.LINEAR_FALLBACK)
    if (table.size != image.size || table.size < 4 || maxIterations <= 0) return fallback
    val source = similarity(table) ?: return fallback
    val target = similarity(image) ?: return fallback
    val points = table.map(source::normalize)
    val observed = image.map(target::normalize)
    val seed = multiply(target.matrix(), multiply(linear.tableToImage.rowMajor().toDoubleArray(), source.inverse()))
    var h = DoubleArray(9) { seed[it] / seed[8] }
    var cost = reprojectionCost(h, points, observed)
    if (!cost.isFinite()) return fallback
    // An exact seed needs no numerical perturbation or coefficient round trip.
    if (cost <= 1e-24) return RefinedProjective(linear, FitRefinement.CONVERGED)
    val linearCost = pixelCost(linear, table, image)
    var damping = 1e-6
    repeat(maxIterations.coerceAtMost(30)) {
        val rows = Array(points.size * 2 + 8) { DoubleArray(9) }
        for (i in points.indices) {
            val (x, y) = points[i]
            val w = h[6] * x + h[7] * y + 1
            val u = (h[0] * x + h[1] * y + h[2]) / w
            val v = (h[3] * x + h[4] * y + h[5]) / w
            rows[2 * i] = doubleArrayOf(x / w, y / w, 1 / w, 0.0, 0.0, 0.0, -u * x / w, -u * y / w, observed[i].x - u)
            rows[2 * i + 1] = doubleArrayOf(
                0.0, 0.0, 0.0, x / w, y / w, 1 / w, -v * x / w, -v * y / w, observed[i].y - v,
            )
        }
        for (j in 0..7) rows[points.size * 2 + j][j] = sqrt(damping)
        val step = solveQr(rows) ?: return fallback
        val candidate = DoubleArray(9) { if (it == 8) 1.0 else h[it] + step[it] }
        val nextCost = reprojectionCost(candidate, points, observed)
        val pair = Projective.reflectedPair(candidate, source, target)?.takeIf { it.supports(table, image) }
        if (pair != null && nextCost.isFinite() && nextCost <= cost) {
            val converged = step.take(8).maxOf(::abs) <= 1e-10 * h.maxOf(::abs) ||
                cost - nextCost <= 1e-14 * cost
            h = candidate
            cost = nextCost
            damping = (damping / 10).coerceAtLeast(1e-12)
            if (converged) {
                return if (pixelCost(pair, table, image) <= linearCost) {
                    RefinedProjective(pair, FitRefinement.CONVERGED)
                } else {
                    fallback
                }
            }
        } else {
            damping *= 10
        }
    }
    return fallback
}

private fun reprojectionCost(h: DoubleArray, table: List<PlanePoint>, image: List<PlanePoint>) =
    table.indices.sumOf { i ->
        val (x, y) = table[i]
        val w = h[6] * x + h[7] * y + h[8]
        val du = (h[0] * x + h[1] * y + h[2]) / w - image[i].x
        val dv = (h[3] * x + h[4] * y + h[5]) / w - image[i].y
        du * du + dv * dv
    }

private fun pixelCost(fit: Projective.ProjectivePair, table: List<PlanePoint>, image: List<PlanePoint>): Double {
    var cost = 0.0
    for (i in table.indices) {
        val residual = (fit.tableToImage.map(table[i]) ?: return Double.POSITIVE_INFINITY) - image[i]
        cost += residual.x * residual.x + residual.y * residual.y
    }
    return cost
}
