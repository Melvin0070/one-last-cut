package com.onelastcut.vision.reading

import com.onelastcut.core.geometry.TransformResult
import com.onelastcut.core.geometry.TransformUm
import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.CutCheck
import com.onelastcut.core.model.EdgeRef
import com.onelastcut.core.model.Layout
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Rigid2D
import com.onelastcut.core.model.UncertainPolygon
import com.onelastcut.core.model.VecUm
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/** Why a cut could not be measured. Every case asks for a new photo or a hand check, never a pass. */
enum class CutRefusal {
    NO_CLOTH_FRAME,
    CLOTH_MOVED,
    PARTIAL_READ,
    UNKNOWN_PIECE,
    NO_NEW_HOLE,
    AMBIGUOUS_HOLE,
    READ_TOO_UNCERTAIN,
}

sealed interface CutOutcome {
    val pieceId: PieceId

    /** `guard` is the band the deviation was judged against; `readUncertainty` is the worst hole edge uncertainty. */
    data class Measured(val check: CutCheck, val guard: Mm, val readUncertainty: Mm) : CutOutcome {
        override val pieceId get() = check.pieceId
    }

    data class Refused(override val pieceId: PieceId, val reason: CutRefusal) : CutOutcome
}

/**
 * Compares each planned piece with the hole that appeared where it was cut. `cutLines` are the pieces' cut lines in
 * the solver frame (the frame [Layout] placements apply to); the [Layout] contract does not carry them.
 * Deviations are sampled along both rings every [sampleStep], so a straight cut that strays between corners counts.
 */
class PlannedCutVerifier(
    private val cutLines: Map<PieceId, PolygonUm>,
    private val guard: Mm,
    private val sampleStep: Mm = Mm(1.0),
) {
    init {
        require(guard.value.isFinite() && guard.value > 0) { "Guard must be positive" }
        require(sampleStep.value.isFinite() && sampleStep.value > 0) { "Sample step must be positive" }
    }

    fun verify(planned: Layout, before: ClothRecord, after: ClothRecord): List<CutOutcome> {
        val refuseAll = { reason: CutRefusal -> planned.placements.map { CutOutcome.Refused(it.pieceId, reason) } }
        val frame = after.tableToCloth ?: return refuseAll(CutRefusal.NO_CLOTH_FRAME)
        val earlier = before.tableToCloth ?: return refuseAll(CutRefusal.NO_CLOTH_FRAME)
        if (!sameFrame(earlier, frame)) return refuseAll(CutRefusal.CLOTH_MOVED)
        if (after.partial) return refuseAll(CutRefusal.PARTIAL_READ)

        val oldHoles = before.holes.map { it.toCloth(frame) }
        val newHoles = after.holes.map { it to it.toCloth(frame) }
            .filter { (_, ring) -> oldHoles.none { old -> sameRing(old, ring) } }

        return planned.placements.map { placement ->
            val local = cutLines[placement.pieceId]
                ?: return@map CutOutcome.Refused(placement.pieceId, CutRefusal.UNKNOWN_PIECE)
            val transform = TransformUm(placement.turn, VecUm(placement.at.x, placement.at.y), placement.mirrored)
            val placed = (transform.apply(local) as? TransformResult.Success)?.value
                ?: return@map CutOutcome.Refused(placement.pieceId, CutRefusal.UNKNOWN_PIECE)
            val plan = placed.vertices.map { P(it.x.value / 1000.0, it.y.value / 1000.0) }
            val matches = newHoles.filter { (_, ring) ->
                contains(ring, centroid(plan)) || contains(plan, centroid(ring))
            }
            when {
                matches.isEmpty() -> CutOutcome.Refused(placement.pieceId, CutRefusal.NO_NEW_HOLE)
                matches.size > 1 -> CutOutcome.Refused(placement.pieceId, CutRefusal.AMBIGUOUS_HOLE)
                else -> measure(placement.pieceId, plan, matches.single())
            }
        }
    }

    private fun measure(pieceId: PieceId, plan: List<P>, hole: Pair<UncertainPolygon, List<P>>): CutOutcome {
        val (read, ring) = hole
        val uncertainty = read.uncertainty.maxOfOrNull { it.value } ?: Double.POSITIVE_INFINITY
        // A read band as wide as the guard cannot tell a good cut from a bad one.
        if (!uncertainty.isFinite() || uncertainty >= guard.value) {
            return CutOutcome.Refused(pieceId, CutRefusal.READ_TOO_UNCERTAIN)
        }
        var inward = 0.0
        var outward = 0.0
        var worst = 0.0
        var worstSegment = 0
        var worstAmbiguous = true

        // A corner sample is equally near two edges; prefer a sample at the same deviation that names one edge.
        fun note(distance: Double, at: P) {
            val near = plan.indices.map { segmentDistance(plan[it], plan[(it + 1) % plan.size], at) }
            val best = near.min()
            val ambiguous = near.count { it - best < 1e-9 } > 1
            if (distance > worst + 1e-9 || (distance > worst - 1e-9 && worstAmbiguous && !ambiguous)) {
                worst = distance
                worstSegment = near.indexOf(best)
                worstAmbiguous = ambiguous
            }
        }
        // Hole edge inside the plan, or plan edge outside the hole: the piece came out smaller than drawn.
        for (p in densify(ring)) {
            val d = distanceToRing(plan, p)
            note(d, p)
            if (contains(plan, p)) inward = max(inward, d) else outward = max(outward, d)
        }
        for (p in densify(plan)) {
            val d = distanceToRing(ring, p)
            note(d, p)
            if (contains(ring, p)) outward = max(outward, d) else inward = max(inward, d)
        }
        val check = CutCheck(
            pieceId, Mm(inward), Mm(outward), EdgeRef(pieceId, "cut_$worstSegment"),
            withinGuard = max(inward, outward) <= guard.value,
        )
        return CutOutcome.Measured(check, guard, Mm(uncertainty))
    }

    private fun densify(ring: List<P>): List<P> = ring.indices.flatMap { i ->
        val a = ring[i]
        val b = ring[(i + 1) % ring.size]
        val n = max(1, ceil(hypot(b.x - a.x, b.y - a.y) / sampleStep.value).toInt())
        List(n) { k -> P(a.x + (b.x - a.x) * k / n, a.y + (b.y - a.y) * k / n) }
    }

    private fun UncertainPolygon.toCloth(frame: Rigid2D): List<P> {
        val r = Math.toRadians(frame.rotationDeg)
        return vertices.map {
            val x = it.x.value
            val y = if (frame.reflected) -it.y.value else it.y.value
            val t = frame.translation
            P(x * cos(r) - y * sin(r) + t.dx.value, x * sin(r) + y * cos(r) + t.dy.value)
        }
    }

    private fun sameFrame(a: Rigid2D, b: Rigid2D) = a.reflected == b.reflected &&
        abs(a.rotationDeg - b.rotationDeg) < 1e-9 &&
        abs(a.translation.dx.value - b.translation.dx.value) < 1e-6 &&
        abs(a.translation.dy.value - b.translation.dy.value) < 1e-6

    private fun sameRing(a: List<P>, b: List<P>) =
        a.size == b.size && a.zip(b).all { (p, q) -> hypot(p.x - q.x, p.y - q.y) < 1e-6 }

    private data class P(val x: Double, val y: Double)

    private fun centroid(ring: List<P>) = P(ring.sumOf { it.x } / ring.size, ring.sumOf { it.y } / ring.size)

    private fun contains(ring: List<P>, p: P): Boolean {
        var inside = false
        for (i in ring.indices) {
            val a = ring[i]
            val b = ring[(i + 1) % ring.size]
            if ((a.y > p.y) != (b.y > p.y) && p.x < (b.x - a.x) * (p.y - a.y) / (b.y - a.y) + a.x) inside = !inside
        }
        return inside
    }

    private fun segmentDistance(a: P, b: P, p: P): Double {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val len = dx * dx + dy * dy
        val t = if (len == 0.0) 0.0 else (((p.x - a.x) * dx + (p.y - a.y) * dy) / len).coerceIn(0.0, 1.0)
        return hypot(p.x - (a.x + t * dx), p.y - (a.y + t * dy))
    }

    private fun distanceToRing(ring: List<P>, p: P) =
        ring.indices.minOf { segmentDistance(ring[it], ring[(it + 1) % ring.size], p) }
}
