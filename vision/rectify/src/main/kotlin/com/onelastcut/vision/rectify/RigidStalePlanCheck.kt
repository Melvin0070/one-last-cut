package com.onelastcut.vision.rectify

import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.Rigid2D
import com.onelastcut.core.model.StalePlanCheck
import com.onelastcut.core.model.StaleResult
import com.onelastcut.core.model.UncertainPolygon
import com.onelastcut.core.model.VecMm
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

sealed interface ClothRegistration {
    /**
     * [move] takes the planned photo's frame to the new one's. [doubt] is the 95th percentile of the distance left
     * between the two outlines, as an estimate of how far the move may be out. It is not a proven bound.
     */
    data class Registered(val move: Rigid2D, val doubt: Mm) : ClothRegistration

    data class Refused(val reason: Reason) : ClothRegistration

    enum class Reason {
        UNREADABLE,

        /** The outline is no longer the planned one, so nothing says where the plan lies on it. */
        NO_MATCH,

        /** The cloth matches as well or better after turning it round, so the photo does not say which way it lies. */
        TURNED,
    }

    companion object {
        internal val UNREADABLE = Refused(Reason.UNREADABLE)
        internal val NO_MATCH = Refused(Reason.NO_MATCH)
        internal val TURNED = Refused(Reason.TURNED)
    }
}

/**
 * Aligns the new outline and holes rigidly onto the planned ones (capture and measurement, section 9; decision 0015).
 *
 * `Slid.move` maps the planned photo's table frame onto the new photo's table frame; `Changed.where` is in the new
 * photo's table frame. `Same` and `Slid` carry the 95th-percentile residual of the spec, which leaves out what either
 * read's own uncertainty explains. The worst deviation leaves out nothing and must also stay within half the guard, or
 * two uncertain reads could excuse a local change of a whole guard and more. `Changed` carries that one, because a fold
 * can be too short to move the percentile.
 *
 * Kept free of other `vision:reading` code: the system architecture places this check in `vision:rectify`.
 */
class RigidStalePlanCheck(private val sampleStep: Mm = Mm(2.0)) : StalePlanCheck {
    init {
        require(sampleStep.value.isFinite() && sampleStep.value > 0) { "Sample step must be positive" }
    }

    override fun compare(planned: ClothRecord, now: ClothRecord, guard: Mm): StaleResult {
        val refuse = { StaleResult.Changed(NOT_MEASURED, fallbackWhere(now)) }
        val g = guard.value
        if (!g.isFinite() || g <= 0) return refuse()
        // A clipped outline cannot prove the shape is unchanged.
        if (planned.partial || now.partial) return refuse()
        val from = boundary(planned) ?: return refuse()
        val to = boundary(now) ?: return refuse()

        val toIndex = Index(to)
        val best = candidates(from, to)
            .mapNotNull { start -> align(from, toIndex, start) }
            .map { move -> score(from, to, toIndex, move) }
            // Among alignments within noise of the best, the smallest motion wins, so a symmetric cloth that did not
            // move is not reported as turned.
            .let { scored ->
                val floor = scored.minOfOrNull { it.p95 } ?: return refuse()
                scored.filter { it.p95 <= floor + TIE_MM }.minBy { it.motion }
            }

        if (best.p95 > g / 2 || best.worst > g / 2) {
            return StaleResult.Changed(best.worst, PointMm(Mm(best.whereX), Mm(best.whereY)))
        }
        if (best.motion <= g / 2) return StaleResult.Same(best.p95)
        val deg = normaliseDeg(Math.toDegrees(best.move.angle))
        return StaleResult.Slid(Rigid2D(deg, VecMm(Mm(best.move.tx), Mm(best.move.ty))), best.p95)
    }

    /**
     * Where the [planned] cloth lies in the photo of [now], from the outline alone, for a cloth that kept its way round.
     * Unlike [compare] it allows holes that differ, so that a wrong cut can be found and measured.
     *
     * [planned] should already have the holes the cuts were meant to leave: they show a cloth that was turned round,
     * which the outline of a rectangle cannot.
     */
    fun register(planned: ClothRecord, now: ClothRecord, guard: Mm): ClothRegistration {
        val g = guard.value
        if (!g.isFinite() || g <= 0 || planned.partial || now.partial) return ClothRegistration.UNREADABLE
        val from = boundary(planned) ?: return ClothRegistration.UNREADABLE
        val to = boundary(now) ?: return ClothRegistration.UNREADABLE
        val outline = boundary(planned.copy(holes = emptyList())) ?: return ClothRegistration.UNREADABLE
        val seen = Index(boundary(now.copy(holes = emptyList())) ?: return ClothRegistration.UNREADABLE)

        val starts = candidates(outline, seen.boundary)
        val (upright, turned) = starts.partition { abs(normaliseDeg(Math.toDegrees(it.angle))) <= UPRIGHT_DEG }
        val best = upright.mapNotNull { align(outline, seen, it) }
            .filter { abs(normaliseDeg(Math.toDegrees(it.angle))) <= UPRIGHT_DEG }
            .map { move ->
                val off = outline.samples.map { p ->
                    seen.distance(seen.boundary, move.x(p.x, p.y), move.y(p.x, p.y)).first
                }.sorted()
                Triple(move, off, off[max(0, ceil(off.size * 0.95).toInt() - 1)])
            }
            .minByOrNull { it.third }
        val all = Index(to)
        val asLaid = best?.let { score(from, to, all, it.first) }
        if (asLaid == null || asLaid.worst > g / 2) {
            // A wrong cut fits neither way, so the turned cloth need only explain the holes better.
            val round = turned.mapNotNull { align(outline, seen, it) }.map { score(from, to, all, it) }
                .filter { it.outlineP95 <= g / 2 }
            if (round.any { asLaid == null || it.mean < asLaid.mean }) return ClothRegistration.TURNED
        }
        if (best == null || best.third > g / 2) return ClothRegistration.NO_MATCH
        val move = best.first
        return ClothRegistration.Registered(
            Rigid2D(normaliseDeg(Math.toDegrees(move.angle)), VecMm(Mm(move.tx), Mm(move.ty))),
            Mm(best.third),
        )
    }

    private class Sample(val x: Double, val y: Double, val nx: Double, val ny: Double, val band: Double)

    // Samples of every ring; `next[i]` is the following sample on the same ring, for point-to-segment distances.
    private class Boundary(val samples: List<Sample>, val next: IntArray, val outlineCount: Int)

    private data class Move(val angle: Double, val tx: Double, val ty: Double) {
        val c = cos(angle)
        val s = sin(angle)
        fun x(x: Double, y: Double) = c * x - s * y + tx
        fun y(x: Double, y: Double) = s * x + c * y + ty
    }

    private class Scored(
        val move: Move,
        val p95: Double,
        val worst: Double,
        val whereX: Double,
        val whereY: Double,
        val motion: Double,
        val mean: Double,
        val outlineP95: Double,
    )

    private fun boundary(record: ClothRecord): Boundary? {
        val rings = listOf(record.outline) + record.holes
        val samples = ArrayList<Sample>()
        val next = ArrayList<Int>()
        var outlineCount = 0
        for ((r, ring) in rings.withIndex()) {
            if (!valid(ring)) return null
            val start = samples.size
            val n = ring.vertices.size
            for (i in 0 until n) {
                val a = ring.vertices[i]
                val b = ring.vertices[(i + 1) % n]
                val dx = b.x.value - a.x.value
                val dy = b.y.value - a.y.value
                val len = hypot(dx, dy)
                if (len == 0.0) continue
                val steps = max(1, ceil(len / sampleStep.value).toInt())
                for (k in 0 until steps) {
                    val t = k.toDouble() / steps
                    samples +=
                        Sample(a.x.value + dx * t, a.y.value + dy * t, -dy / len, dx / len, ring.uncertainty[i].value)
                }
            }
            for (i in start until samples.size) next += if (i + 1 < samples.size) i + 1 else start
            if (r == 0) outlineCount = samples.size
        }
        return Boundary(samples, next.toIntArray(), outlineCount)
    }

    private fun valid(ring: UncertainPolygon): Boolean {
        val v = ring.vertices
        if (v.size < 3 || ring.uncertainty.size != v.size) return false
        if (v.any { !it.x.value.isFinite() || !it.y.value.isFinite() }) return false
        // An endless band would excuse any deviation.
        if (ring.uncertainty.any { !it.value.isFinite() || it.value < 0 }) return false
        var area = 0.0
        for (i in v.indices) {
            val a = v[i]
            val b = v[(i + 1) % v.size]
            area += a.x.value * b.y.value - b.x.value * a.y.value
        }
        return abs(area) / 2 >= MIN_AREA_MM2
    }

    private class Shape(val cx: Double, val cy: Double, val axis: Double, val isotropic: Boolean)

    private fun shape(b: Boundary): Shape {
        val pts = b.samples.subList(0, b.outlineCount)
        val cx = pts.sumOf { it.x } / pts.size
        val cy = pts.sumOf { it.y } / pts.size
        var sxx = 0.0
        var syy = 0.0
        var sxy = 0.0
        for (p in pts) {
            sxx += (p.x - cx) * (p.x - cx)
            syy += (p.y - cy) * (p.y - cy)
            sxy += (p.x - cx) * (p.y - cy)
        }
        val spread = sqrt((sxx - syy) * (sxx - syy) + 4 * sxy * sxy)
        val l1 = (sxx + syy + spread) / 2
        val l2 = (sxx + syy - spread) / 2
        return Shape(cx, cy, 0.5 * atan2(2 * sxy, sxx - syy), l2 > ISOTROPIC_RATIO * l1)
    }

    // The spec seeds from the principal axis both ways; a near-round outline has no reliable axis, so it also gets a
    // ring of turns, and the identity is always tried so an unmoved cloth never depends on the axis estimate.
    private fun candidates(from: Boundary, to: Boundary): List<Move> {
        val a = shape(from)
        val b = shape(to)
        val turns = mutableListOf(b.axis - a.axis, b.axis - a.axis + PI)
        if (a.isotropic || b.isotropic) turns += List(12) { it * PI / 6 }
        return listOf(Move(0.0, 0.0, 0.0)) + turns.map { t ->
            val c = cos(t)
            val s = sin(t)
            Move(t, b.cx - (c * a.cx - s * a.cy), b.cy - (s * a.cx + c * a.cy))
        }
    }

    /** Trimmed point-to-line ICP; null when it does not settle, which the caller treats as no alignment. */
    private fun align(from: Boundary, to: Index, start: Move): Move? {
        var move = start
        val radius = from.samples.maxOf { hypot(it.x, it.y) } + 1.0
        repeat(MAX_ITERATIONS) {
            val rows = from.samples.map { p ->
                val x = move.x(p.x, p.y)
                val y = move.y(p.x, p.y)
                val q = to.samples[to.nearest(x, y)]
                doubleArrayOf(x, y, q.nx, q.ny, (x - q.x) * q.nx + (y - q.y) * q.ny)
            }.sortedBy { abs(it[4]) }
            // Folded or cut stretches have no partner; dropping the worst tenth keeps them from dragging the fit.
            val kept = rows.subList(0, max(3, (rows.size * KEEP_FRACTION).toInt()))
            val m = Array(3) { DoubleArray(3) }
            val v = DoubleArray(3)
            for (r in kept) {
                val j = doubleArrayOf(r[0] * r[3] - r[1] * r[2], r[2], r[3])
                for (i in 0..2) {
                    for (k in 0..2) m[i][k] += j[i] * j[k]
                    v[i] -= j[i] * r[4]
                }
            }
            val step = solve(m, v) ?: return null
            val c = cos(step[0])
            val s = sin(step[0])
            move = Move(move.angle + step[0], c * move.tx - s * move.ty + step[1], s * move.tx + c * move.ty + step[2])
            val shift = hypot(step[1], step[2]) + abs(step[0]) * (radius + hypot(move.tx, move.ty))
            if (shift < CONVERGED_MM) return move
        }
        return null
    }

    private fun score(from: Boundary, to: Boundary, toIndex: Index, move: Move): Scored {
        val placed = Boundary(
            from.samples.map { Sample(move.x(it.x, it.y), move.y(it.x, it.y), 0.0, 0.0, it.band) },
            from.next,
            from.outlineCount,
        )
        val placedIndex = Index(placed)
        val deviations = ArrayList<Double>(placed.samples.size + to.samples.size)
        var worst = -1.0
        var total = 0.0
        var whereX = 0.0
        var whereY = 0.0
        fun visit(source: Boundary, target: Boundary, index: Index) {
            for (p in source.samples) {
                val (d, band) = index.distance(target, p.x, p.y)
                // Deviation inside either read's own uncertainty band cannot be told from a misread edge.
                val excess = max(0.0, d - p.band - band)
                deviations += excess
                total += d
                if (d > worst) {
                    worst = d
                    whereX = p.x
                    whereY = p.y
                }
            }
        }
        visit(placed, to, toIndex)
        visit(to, placed, placedIndex)
        deviations.sort()
        val p95 = deviations[max(0, ceil(deviations.size * 0.95).toInt() - 1)]
        val outline = placed.samples.take(placed.outlineCount).map { toIndex.distance(to, it.x, it.y).first }.sorted()
        val outlineP95 = outline[max(0, ceil(outline.size * 0.95).toInt() - 1)]
        val motion = from.samples.maxOf { hypot(move.x(it.x, it.y) - it.x, move.y(it.x, it.y) - it.y) }
        return Scored(move, p95, worst, whereX, whereY, motion, total / deviations.size, outlineP95)
    }

    /** A uniform grid over one boundary's samples. */
    private class Index(val boundary: Boundary) {
        val samples = boundary.samples
        private val minX = samples.minOf { it.x }
        private val minY = samples.minOf { it.y }
        private val cell = max(max(samples.maxOf { it.x } - minX, samples.maxOf { it.y } - minY) / 64, 5.0)
        private val cols = floor((samples.maxOf { it.x } - minX) / cell).toInt() + 1
        private val rows = floor((samples.maxOf { it.y } - minY) / cell).toInt() + 1
        private val cells = HashMap<Int, MutableList<Int>>().also { map ->
            samples.forEachIndexed { i, p -> map.getOrPut(key(col(p.x), row(p.y))) { mutableListOf() } += i }
        }

        private fun col(x: Double) = floor((x - minX) / cell).toInt().coerceIn(0, cols - 1)
        private fun row(y: Double) = floor((y - minY) / cell).toInt().coerceIn(0, rows - 1)
        private fun key(c: Int, r: Int) = r * cols + c

        fun nearest(x: Double, y: Double): Int {
            val c0 = col(x)
            val r0 = row(y)
            var best = -1
            var bestD = Double.POSITIVE_INFINITY
            var ring = 0
            val last = max(max(c0, cols - 1 - c0), max(r0, rows - 1 - r0))
            while (ring <= last) {
                for (r in r0 - ring..r0 + ring) {
                    if (r !in 0 until rows) continue
                    for (c in c0 - ring..c0 + ring) {
                        if (c !in 0 until cols || (abs(r - r0) != ring && abs(c - c0) != ring)) continue
                        for (i in cells[key(c, r)] ?: continue) {
                            val d = hypot(samples[i].x - x, samples[i].y - y)
                            if (d < bestD || (d == bestD && i < best)) {
                                bestD = d
                                best = i
                            }
                        }
                    }
                }
                // Points outside the grid are clamped to its edge, so the cell bound is only safe once inside.
                val outside = max(max(minX - x, x - (minX + cols * cell)), max(minY - y, y - (minY + rows * cell)))
                if (best >= 0 && bestD <= max(0.0, outside) + ring * cell) break
                ring++
            }
            return best
        }

        /** Distance to the target's sampled boundary, with the band of the segment it lands on. */
        fun distance(target: Boundary, x: Double, y: Double): Pair<Double, Double> {
            val i = nearest(x, y)
            val prev = target.next.indexOfFirstFrom(i)
            val q = target.samples[i]
            val a = segment(target.samples[prev], q, x, y)
            val b = segment(q, target.samples[target.next[i]], x, y)
            return if (a < b) a to target.samples[prev].band else b to q.band
        }

        private fun IntArray.indexOfFirstFrom(i: Int): Int {
            val before = i - 1
            return if (before >= 0 && this[before] == i) before else indexOf(i)
        }

        private fun segment(a: Sample, b: Sample, x: Double, y: Double): Double {
            val dx = b.x - a.x
            val dy = b.y - a.y
            val len = dx * dx + dy * dy
            val t = if (len == 0.0) 0.0 else (((x - a.x) * dx + (y - a.y) * dy) / len).coerceIn(0.0, 1.0)
            return hypot(x - (a.x + t * dx), y - (a.y + t * dy))
        }
    }

    private fun solve(m: Array<DoubleArray>, v: DoubleArray): DoubleArray? {
        val a = Array(3) { i -> doubleArrayOf(m[i][0], m[i][1], m[i][2], v[i]) }
        for (col in 0..2) {
            val pivot = (col..2).maxBy { abs(a[it][col]) }
            if (abs(a[pivot][col]) < 1e-9) return null
            val tmp = a[col]
            a[col] = a[pivot]
            a[pivot] = tmp
            for (r in 0..2) {
                if (r == col) continue
                val f = a[r][col] / a[col][col]
                for (k in col..3) a[r][k] -= f * a[col][k]
            }
        }
        val x = DoubleArray(3) { a[it][3] / a[it][it] }
        return if (x.all { it.isFinite() }) x else null
    }

    private fun normaliseDeg(deg: Double): Double {
        var d = deg % 360.0
        if (d <= -180.0) d += 360.0
        if (d > 180.0) d -= 360.0
        return d
    }

    private fun fallbackWhere(now: ClothRecord): PointMm {
        val v = now.outline.vertices.filter { it.x.value.isFinite() && it.y.value.isFinite() }
        if (v.isEmpty()) return PointMm(Mm(0.0), Mm(0.0))
        return PointMm(Mm(v.sumOf { it.x.value } / v.size), Mm(v.sumOf { it.y.value } / v.size))
    }

    private companion object {
        // Spec values (section 9): at most 30 iterations, settled when a step moves the boundary less than 0.05 mm.
        const val MAX_ITERATIONS = 30
        const val CONVERGED_MM = 0.05
        const val KEEP_FRACTION = 0.9

        // Chosen here: alignments closer than this are indistinguishable at a 2 mm sample step.
        const val TIE_MM = 0.25
        const val ISOTROPIC_RATIO = 0.8
        const val UPRIGHT_DEG = 45.0
        const val MIN_AREA_MM2 = 1.0

        // A refusal with nothing measured still has to serialise into the run log, which rejects infinities.
        const val NOT_MEASURED = Double.MAX_VALUE
    }
}
