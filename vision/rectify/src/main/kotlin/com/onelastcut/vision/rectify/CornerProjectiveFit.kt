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

private fun adjugate(h: DoubleArray): DoubleArray {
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

@Suppress("UNUSED_PARAMETER")
internal fun refineTableToImage(
    table: List<PlanePoint>,
    image: List<PlanePoint>,
    linear: Projective.ProjectivePair,
    maxIterations: Int = 30,
): RefinedProjective = RefinedProjective(linear, FitRefinement.LINEAR_FALLBACK)
