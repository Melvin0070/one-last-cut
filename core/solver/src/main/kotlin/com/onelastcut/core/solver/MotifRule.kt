package com.onelastcut.core.solver

import com.onelastcut.core.geometry.TransformResult
import com.onelastcut.core.geometry.TransformUm
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.VecUm
import kotlin.math.floor

/**
 * US-409: `point` (the piece's own frame, before its turn) must land within `tolerance` of a motif centre. The motif
 * centres are `motif + m * v1 + n * v2` for whole m and n, in the cloth frame; `v2` is null for a single row of motifs.
 * The caller resolves the named place on the named piece to `point` and the printed repeat to the lattice.
 */
data class MotifRule(
    val piece: PieceId,
    val point: PointUm,
    val motif: PointUm,
    val v1: VecUm,
    val v2: VecUm?,
    val tolerance: Long,
)

internal fun List<MotifRule>.validate(pieces: Set<PieceId>) {
    requireSolver(size <= 32, "Motif rule cap")
    requireSolver(map { it.piece }.toSet().size == size, "One motif rule per piece")
    for (rule in this) {
        requireSolver(rule.piece in pieces, "Motif rule names an unknown piece")
        requireSolver(rule.tolerance in 0..COORDINATE_CAP, "Invalid motif tolerance")
        val coordinates = listOfNotNull(rule.point.x, rule.point.y, rule.motif.x, rule.motif.y) +
            listOfNotNull(rule.v1.dx, rule.v1.dy, rule.v2?.dx, rule.v2?.dy)
        requireSolver(coordinates.all { kotlin.math.abs(it.value) <= COORDINATE_CAP }, "Motif rule out of range")
        requireSolver(rule.v1.dx.value != 0L || rule.v1.dy.value != 0L, "Zero motif repeat")
        rule.v2?.let { v2 -> requireSolver(cross(rule.v1, v2) != 0L, "Motif repeat vectors are parallel") }
    }
}

private fun cross(a: VecUm, b: VecUm) = a.dx.value * b.dy.value - a.dy.value * b.dx.value

/** Exact on whole micrometres: candidate lattice indices come from doubles, the distance test is integer. */
internal fun MotifRule.accepts(placement: TransformUm): Boolean {
    val placed = (placement.apply(point) as? TransformResult.Success)?.value ?: return false
    val px = placed.x.value - motif.x.value
    val py = placed.y.value - motif.y.value
    val v2 = v2
    val (m0, n0) = if (v2 == null) {
        val len = v1.dx.value.toDouble() * v1.dx.value + v1.dy.value.toDouble() * v1.dy.value
        floor((px.toDouble() * v1.dx.value + py.toDouble() * v1.dy.value) / len).toLong() to 0L
    } else {
        val det = cross(v1, v2).toDouble()
        floor((px.toDouble() * v2.dy.value - py.toDouble() * v2.dx.value) / det).toLong() to
            floor((v1.dx.value.toDouble() * py - v1.dy.value.toDouble() * px) / det).toLong()
    }
    val limit = tolerance * tolerance
    for (m in m0 - 1..m0 + 2) {
        for (n in if (v2 == null) 0L..0L else n0 - 1..n0 + 2) {
            val dx = px - m * v1.dx.value - n * (v2?.dx?.value ?: 0)
            val dy = py - m * v1.dy.value - n * (v2?.dy?.value ?: 0)
            if (dx * dx + dy * dy <= limit) return true
        }
    }
    return false
}
