package com.onelastcut.vision.reading

import com.onelastcut.core.model.BorderBand
import com.onelastcut.core.model.ClothEdgeId
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.Polygon
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.time.TimeSource

/**
 * A straight cloth edge in crop-local pixels (0.5 mm/px). The cloth lies to the right of [from] -> [to]
 * (clockwise outline in image coordinates, y down), matching the classic tracer.
 */
data class StraightEdge(val id: ClothEdgeId, val fromX: Double, val fromY: Double, val toX: Double, val toY: Double) {
    val lengthMm: Double get() = hypot(toX - fromX, toY - fromY) * CLASSIC_MM_PER_PIXEL
}

/** A width from one source. `parallelSpreadMm` is the spread of the inner line along the edge (classic only). */
data class BandWidth(val widthMm: Double, val parallelSpreadMm: Double?)

sealed interface BorderCandidate {
    val edge: StraightEdge

    /** Classic and AI agree within 5 mm. The inner line is the classic one. */
    data class Strong(override val edge: StraightEdge, val widthMm: Double, val aiWidthMm: Double) : BorderCandidate

    /** Only one source found a band. */
    data class Single(override val edge: StraightEdge, val widthMm: Double, val source: Source) : BorderCandidate

    /** Both found a band but disagree: both lines are drawn and the tailor picks one. */
    data class Disagree(override val edge: StraightEdge, val classicMm: Double, val aiMm: Double) : BorderCandidate

    enum class Source { CLASSIC, MODEL }
}

data class BorderProfileLog(val edges: Int, val candidates: Int, val elapsedMs: Long)

/**
 * Section 3.6 step 2: the classic edge profile. For every distance from the edge, Lab is averaged along the edge;
 * a two-segment least-squares split within 300 mm gives the band width. [aiWidths] carries the merged model
 * widths per edge (step 3), computed by the caller from decodes; absent entries mean no model band.
 */
class BorderProfiler(private val record: (BorderProfileLog) -> Unit) {
    fun propose(
        crop: ReadingCrop,
        edges: List<StraightEdge>,
        aiWidths: Map<ClothEdgeId, Double> = emptyMap(),
    ): List<BorderCandidate> {
        val start = TimeSource.Monotonic.markNow()
        val out = edges.filter { it.lengthMm >= MIN_EDGE_MM }.mapNotNull { edge ->
            val classic = classicWidth(crop, edge)?.takeIf { (it.parallelSpreadMm ?: 0.0) <= MAX_PARALLEL_SPREAD_MM }
            val ai = aiWidths[edge.id]?.takeIf { it in MIN_BAND_MM..MAX_BAND_MM }
            when {
                classic != null && ai != null ->
                    if (abs(classic.widthMm - ai) <= AGREE_MM) {
                        BorderCandidate.Strong(edge, classic.widthMm, ai)
                    } else {
                        BorderCandidate.Disagree(edge, classic.widthMm, ai)
                    }
                classic != null -> BorderCandidate.Single(edge, classic.widthMm, BorderCandidate.Source.CLASSIC)
                ai != null -> BorderCandidate.Single(edge, ai, BorderCandidate.Source.MODEL)
                else -> null
            }
        }
        record(BorderProfileLog(edges.size, out.size, start.elapsedNow().inWholeMilliseconds))
        return out
    }

    /** Null when no band stands out from the body. */
    fun classicWidth(crop: ReadingCrop, edge: StraightEdge): BandWidth? {
        val whole = profile(crop, edge, 0.0, 1.0) ?: return null
        val split = split(whole) ?: return null
        // The inner line must be parallel: split each quarter of the edge on its own and compare.
        val parts = (0 until CHUNKS).map { k ->
            profile(crop, edge, k / CHUNKS.toDouble(), (k + 1) / CHUNKS.toDouble())?.let(::split) ?: return null
        }
        val widths = parts.map { it * STEP_MM }
        return BandWidth(split * STEP_MM, widths.max() - widths.min())
    }

    /** Mean Lab per depth step, over the cloth pixels along the edge between fractions [t0] and [t1]. */
    private fun profile(crop: ReadingCrop, edge: StraightEdge, t0: Double, t1: Double): Array<DoubleArray>? {
        val lengthPx = hypot(edge.toX - edge.fromX, edge.toY - edge.fromY)
        val ux = (edge.toX - edge.fromX) / lengthPx
        val uy = (edge.toY - edge.fromY) / lengthPx
        // Cloth on the right of the direction of travel in a y-down image.
        val nx = -uy
        val ny = ux
        val depths = (MAX_DEPTH_MM / STEP_MM).toInt()
        val sums = Array(depths) { DoubleArray(3) }
        val counts = IntArray(depths)
        val lab = DoubleArray(3)
        // Keep clear of the corners, where the neighbouring edge's band would leak in.
        val margin = minOf(MAX_BAND_MM / CLASSIC_MM_PER_PIXEL, lengthPx * CORNER_FRACTION)
        val usable = lengthPx - 2 * margin
        val along0 = margin + t0 * usable
        val along1 = margin + t1 * usable
        if (along1 - along0 < 2) return null
        var s = along0
        while (s < along1) {
            for (d in 0 until depths) {
                val dp = (d + 0.5) * STEP_MM / CLASSIC_MM_PER_PIXEL
                val x = (edge.fromX + ux * s + nx * dp).roundToInt()
                val y = (edge.fromY + uy * s + ny * dp).roundToInt()
                if (x !in 0 until crop.width || y !in 0 until crop.height) break
                val i = y * crop.width + x
                if (!crop.cloth[i]) break
                ClassicMatColor.lab(crop.rgb[i], lab)
                for (c in 0..2) sums[d][c] += lab[c]
                counts[d]++
            }
            s += 1.0
        }
        val used = counts.indexOfFirst { it == 0 }.let { if (it < 0) depths else it }
        if (used < 2 * MIN_BAND_STEPS) return null
        return Array(used) { d -> DoubleArray(3) { c -> sums[d][c] / counts[d] } }
    }

    /** Best two-segment split index in depth steps, or null if no step is a real colour change. */
    private fun split(p: Array<DoubleArray>): Int? {
        val n = p.size
        val prefix = Array(n + 1) { DoubleArray(3) }
        val prefixSq = DoubleArray(n + 1)
        for (i in 0 until n) {
            for (c in 0..2) prefix[i + 1][c] = prefix[i][c] + p[i][c]
            prefixSq[i + 1] = prefixSq[i] + p[i].sumOf { it * it }
        }
        fun cost(a: Int, b: Int): Double {
            val len = (b - a).toDouble()
            var sq = prefixSq[b] - prefixSq[a]
            for (c in 0..2) {
                val sum = prefix[b][c] - prefix[a][c]
                sq -= sum * sum / len
            }
            return sq
        }
        var best = -1
        var bestCost = Double.MAX_VALUE
        val minK = MIN_BAND_STEPS
        for (k in minK..n - minK) {
            val c = cost(0, k) + cost(k, n)
            if (c < bestCost) {
                bestCost = c
                best = k
            }
        }
        if (best < 0) return null
        val left = DoubleArray(3) { (prefix[best][it]) / best }
        val right = DoubleArray(3) { (prefix[n][it] - prefix[best][it]) / (n - best) }
        if (ClassicMatColor.distance(left, right) < MIN_STEP_DELTA_E) return null
        return best
    }

    companion object {
        const val MIN_EDGE_MM = 300.0
        const val MAX_DEPTH_MM = 300.0
        const val MIN_BAND_MM = 20.0
        const val MAX_BAND_MM = 200.0
        const val AGREE_MM = 5.0
        const val MAX_PARALLEL_SPREAD_MM = 3.0
        private const val STEP_MM = 1.0
        private const val MIN_BAND_STEPS = 20 // 20 mm, the narrowest band in section 3.6.
        private const val CHUNKS = 4
        private const val CORNER_FRACTION = 0.15
        private const val MIN_STEP_DELTA_E = 10.0
    }
}

/**
 * The one-tap confirmation (US-203). Nothing reaches `ClothRecord.borders` until the tailor confirms an edge.
 * For a [BorderCandidate.Disagree] the tailor's pick is the width passed to [confirm].
 */
class BorderReview(val candidates: List<BorderCandidate>) {
    private val confirmed = LinkedHashMap<ClothEdgeId, Double>()
    private val rejected = HashSet<ClothEdgeId>()

    fun confirm(edge: ClothEdgeId, widthMm: Double) {
        val candidate = candidates.single { it.edge.id == edge }
        val allowed = when (candidate) {
            is BorderCandidate.Strong -> listOf(candidate.widthMm)
            is BorderCandidate.Single -> listOf(candidate.widthMm)
            is BorderCandidate.Disagree -> listOf(candidate.classicMm, candidate.aiMm)
        }
        require(widthMm in allowed) { "Width must be one of the drawn lines" }
        rejected -= edge
        confirmed[edge] = widthMm
    }

    fun reject(edge: ClothEdgeId) {
        require(candidates.any { it.edge.id == edge })
        confirmed -= edge
        rejected += edge
    }

    val pending: List<ClothEdgeId>
        get() = candidates.map { it.edge.id }.filter { it !in confirmed && it !in rejected }

    /** Confirmed bands as crop-local mm quadrilaterals; the caller maps them to the table frame. */
    fun bands(): List<BorderBand> = confirmed.map { (id, width) ->
        val e = candidates.single { it.edge.id == id }.edge
        val len = hypot(e.toX - e.fromX, e.toY - e.fromY)
        val nx = -(e.toY - e.fromY) / len
        val ny = (e.toX - e.fromX) / len
        val d = width / CLASSIC_MM_PER_PIXEL
        fun pt(x: Double, y: Double) = PointMm(Mm(x * CLASSIC_MM_PER_PIXEL), Mm(y * CLASSIC_MM_PER_PIXEL))
        val band = Polygon(
            listOf(
                pt(e.fromX, e.fromY),
                pt(e.toX, e.toY),
                pt(e.toX + nx * d, e.toY + ny * d),
                pt(e.fromX + nx * d, e.fromY + ny * d),
            ),
        )
        BorderBand(id, band, Mm(width), confirmed = true)
    }
}

/** Width in inches for the confirmation chip, to the nearest eighth (US-203). */
fun borderWidthInches(widthMm: Double): String {
    val eighths = (widthMm / 25.4 * 8).roundToInt()
    val whole = eighths / 8
    val rest = eighths % 8
    if (rest == 0) return "$whole in"
    var num = rest
    var den = 8
    while (num % 2 == 0) {
        num /= 2
        den /= 2
    }
    return if (whole == 0) "$num/$den in" else "$whole $num/$den in"
}
