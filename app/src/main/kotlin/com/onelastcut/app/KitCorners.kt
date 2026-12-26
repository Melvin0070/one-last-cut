package com.onelastcut.app

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

internal data class ScanPoint(val x: Double, val y: Double) {
    operator fun minus(p: ScanPoint) = ScanPoint(x - p.x, y - p.y)
    operator fun plus(p: ScanPoint) = ScanPoint(x + p.x, y + p.y)
    operator fun times(s: Double) = ScanPoint(x * s, y * s)
    fun cross(p: ScanPoint) = x * p.y - y * p.x
    fun length() = hypot(x, y)
}

private data class Line(val a: ScanPoint, val delta: ScanPoint) {
    fun intersect(other: Line): ScanPoint? {
        val t = (other.a - a).cross(other.delta) / delta.cross(other.delta)
        return if (t.isFinite()) a + delta * t else null
    }
}

// Black cells in the six 8×8 grids of kit/marker-kit.pdf, row-major, top left in the low bit.
private val kit = listOf(
    0xff95c5cfafd3f7ffuL, 0xff93d187cfa5edffuL, 0xff91dbbfedf7e3ffuL,
    0xff8df1b1ad9bcfffuL, 0xff8b87a1ebbfbbffuL, 0xff879d93a9e3a7ffuL,
)

// Reads one row at a time, because a full-size still as an IntArray would take another 64 MB of heap.
internal class KitCorners(private val w: Int, private val h: Int, readRow: (Int, IntArray) -> Unit) {
    private val gray = ByteArray(w * h).also { gray ->
        val row = IntArray(w)
        for (y in 0 until h) {
            readRow(y, row)
            for (x in 0 until w) {
                val p = row[x]
                gray[y * w + x] =
                    (((p shr 16 and 255) * 77 + (p shr 8 and 255) * 150 + (p and 255) * 29) shr 8).toByte()
            }
        }
    }
    private val queue = IntArray(gray.size)
    private val mask = BooleanArray(gray.size)
    private fun at(i: Int) = gray[i].toInt() and 255

    fun unscaledOutline(): List<ImageFraction> {
        val rim = gray.indices.step(7).filter {
            it % w < 5 || it % w >= w - 5 || it / w < 5 || it / w >= h - 5
        }.map(::at).sorted()
        if (rim.isEmpty() || rim[rim.size * 9 / 10] - rim[rim.size / 10] > 40) return emptyList()
        val base = rim[rim.size / 2]
        for (i in mask.indices) mask[i] = abs(at(i) - base) >= 40
        var candidate = emptyList<ScanPoint>()
        for (i in mask.indices) {
            if (!mask[i]) continue
            val quad = component(i, true) ?: continue
            if (candidate.isNotEmpty()) return emptyList()
            candidate = quad
        }
        return candidate.map { ImageFraction(it.x / w, it.y / h) }
    }

    fun find(): List<List<ScanPoint>>? {
        for (threshold in listOf(100, 65, 145)) {
            val tags = sortedMapOf<Int, List<ScanPoint>>()
            for (i in gray.indices) mask[i] = at(i) < threshold
            for (i in mask.indices) {
                if (!mask[i]) continue
                val quad = component(i) ?: continue
                val id = identify(quad, threshold) ?: continue
                val lines = quad.indices.map { j ->
                    edge(quad[j], quad[(j + 1) % 4]) ?: continue
                }
                val refined = lines.indices.map { j ->
                    lines[(j + 3) % 4].intersect(lines[j]) ?: continue
                }
                if (id in tags) return null
                tags[id] = refined
            }
            if (tags.size == 6) return tags.values.toList()
        }
        return null
    }

    private fun component(start: Int, cloth: Boolean = false): List<ScanPoint>? {
        var n = 0
        fun push(i: Int) {
            if (mask[i]) {
                mask[i] = false
                queue[n++] = i
            }
        }
        push(start)
        var head = 0
        var clipped = false
        while (head < n) {
            val i = queue[head++]
            val x = i % w
            if (i < w || i >= gray.size - w || x == 0 || x == w - 1) clipped = true
            if (x > 0) push(i - 1)
            if (x < w - 1) push(i + 1)
            if (i >= w) push(i - w)
            if (i < gray.size - w) push(i + w)
        }
        if (clipped || n < 600) return null
        if ((cloth && n < gray.size / 8) || (!cloth && n > gray.size / 6)) return null
        // Farthest pair is a diagonal for near-overhead views, even with a rotated sheet.
        fun point(i: Int) = ScanPoint((queue[i] % w) + 0.5, (queue[i] / w) + 0.5)
        fun far(p: ScanPoint) = point(
            (0 until n).maxBy {
                val dx = queue[it] % w + 0.5 - p.x
                val dy = queue[it] / w + 0.5 - p.y
                dx * dx + dy * dy
            },
        )
        val a = far(point(0))
        val c = far(a)
        val d = c - a
        fun side(i: Int) = d.x * (queue[i] / w) - d.y * (queue[i] % w)
        val b = point((0 until n).minBy { side(it) })
        val e = point((0 until n).maxBy { side(it) })
        val p = listOf(a, b, c, e)
        val sides = p.indices.map { (p[it] - p[(it + 1) % 4]).length() }
        if (cloth) {
            val area = abs(d.cross(e - b)) / 2
            return p.takeIf { n.toDouble() in area * 0.93..area * 1.07 && sides.min() >= 36 }
        }
        return p.takeIf { sides.min() >= 36 && sides.max() < 2 * sides.min() }
    }

    private fun identify(quad: List<ScanPoint>, threshold: Int): Int? {
        for (rotation in 0..3) {
            val p = List(4) { quad[(it + rotation) % 4] }
            var bits = 0uL
            for (y in 0..7) {
                val v = (y + 0.5) / 8
                val left = p[0] * (1 - v) + p[3] * v
                val right = p[1] * (1 - v) + p[2] * v
                for (x in 0..7) {
                    val q = left + (right - left) * ((x + 0.5) / 8)
                    if (at(q.y.toInt() * w + q.x.toInt()) < threshold) bits = bits or (1uL shl (8 * y + x))
                }
            }
            val id = kit.indexOf(bits)
            if (id >= 0) return id
        }
        return null
    }

    private fun sample(p: ScanPoint): Double {
        val x = p.x - 0.5
        val y = p.y - 0.5
        if (x < 0 || y < 0 || x >= w - 1 || y >= h - 1) return Double.NaN
        val i = y.toInt() * w + x.toInt()
        val u = x - x.toInt()
        val v = y - y.toInt()
        return (at(i) * (1 - u) + at(i + 1) * u) * (1 - v) +
            (at(i + w) * (1 - u) + at(i + w + 1) * u) * v
    }

    // Fit a line through subpixel light-to-dark crossings, ignoring the printed centre ticks.
    private fun edge(a: ScanPoint, b: ScanPoint): Line? {
        val d = b - a
        // The same blur covers more pixels in a larger photo. A fixed 3 px never reaches clean white and black on a
        // full-size still, so the fitted side comes out wrong. This looks 6 mm out and 4 mm in, well inside one cell.
        val reach = (d.length() / 60).coerceAtLeast(1.0)
        val normal = ScanPoint(-d.y, d.x) * (reach / d.length())
        val samples = mutableListOf<Pair<Double, Double>>()
        val count = d.length().roundToInt()
        for (i in 0 until count) {
            val t = i.toDouble() / count
            if (t !in 0.08..0.92 || abs(t - 0.5) < 0.04) continue
            val p = a + d * t
            val white = sample(p - normal * 3.0)
            val black = sample(p + normal * 2.0)
            if (white - black < 60) continue
            // Integrating coverage across a blurred transition is less sensitive to pixel phase.
            var crossing = -3.0
            for (k in 0 until 20) {
                val intensity = sample(p + normal * (-3.0 + (k + 0.5) / 4))
                crossing += ((intensity - black) / (white - black)).coerceIn(0.0, 1.0) / 4
            }
            samples.add(t to crossing)
        }
        if (samples.size < count / 2) return null
        val x = samples.map { it.first }.average()
        val y = samples.map { it.second }.average()
        val slope = samples.sumOf { (it.first - x) * (it.second - y) } /
            samples.sumOf { (it.first - x) * (it.first - x) }
        return Line(a + normal * (y - slope * x), d + normal * slope)
    }
}
