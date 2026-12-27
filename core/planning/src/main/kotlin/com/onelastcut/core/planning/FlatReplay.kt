package com.onelastcut.core.planning

import com.onelastcut.core.geometry.ClearanceResult
import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.TransformUm
import com.onelastcut.core.geometry.coversWithClearance
import com.onelastcut.core.geometry.isSeparatedFrom
import com.onelastcut.core.geometry.minimumLayoutClearance
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.Layout
import com.onelastcut.core.model.LineUm
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.RectUm
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VecUm
import com.onelastcut.core.model.Verdict
import kotlin.math.sqrt

/** One whole cut line where it lies on the cloth, in the cloth frame. */
data class PlacedPiece(val id: PieceId, val cutLine: PolygonUm)

/**
 * Checks a stored or fresh fit again, exactly, on the problem it claims to answer. Null means it must not be shown,
 * approved or marked. Nothing in [fit] but its placements is trusted.
 */
fun replayFit(problem: Problem, fit: Verdict.Fits): List<PlacedPiece>? {
    val basis = fit.basis
    if (basis.proof != Proof.SAFE_LAYOUT || fit.scheme != FoldScheme.FLAT || basis.grid != problem.grid ||
        basis.pieceGap != problem.pieceGap || basis.guard != problem.edgeGuard.maxByOrNull { it.value }
    ) {
        return null
    }
    return problem.placedCutLines(fit.layout)
}

/** Border, print and fold rules are not checked here, so a problem that has them is refused. */
internal fun Problem.placedCutLines(layout: Layout): List<PlacedPiece>? {
    if (links.isNotEmpty() || pieces.any { it.fold != null || it.borderEdges.isNotEmpty() } ||
        layout.foldLines.isNotEmpty() || layout.stripDepth != null || layout.placements.size != pieces.size ||
        edgeGuard.size != cloth.vertices.size + holes.sumOf { it.vertices.size }
    ) {
        return null
    }
    val turns = layout.placements.associate { it.pieceId to it.turn }
    if (pieces.any { it.pairOf != null && turns[it.id] != turns[it.pairOf] }) return null
    val stock = PolygonRegionUm(cloth, holes)
    val leastGuard = edgeGuard.minBy { it.value }
    val guarded = guardedEdges().filter { (_, guard) -> guard != leastGuard }
    val avoid = flaws.map { PolygonRegionUm(it) }
    val placed = mutableListOf<PolygonRegionUm>()
    return pieces.map { piece ->
        val pose = layout.placements.singleOrNull { it.pieceId == piece.id } ?: return null
        if (pose.mirrored || pose.layers != 1 || pose.turn !in piece.turns) return null
        if (pose.at.x.value % grid.value != 0L || pose.at.y.value % grid.value != 0L) return null
        val ring = TransformUm(pose.turn, VecUm(pose.at.x, pose.at.y)).apply(piece.cutLine).valueOrNull()
            ?: return null
        val region = PolygonRegionUm(ring)
        if (avoid.any { !it.isSeparatedFrom(region, Um(0)) } || !stock.coversWithClearance(region, leastGuard) ||
            guarded.any { (edge, guard) -> edge.distanceTo(ring) < guard.value } ||
            placed.any { !it.isSeparatedFrom(region, pieceGap) }
        ) {
            return null
        }
        placed += region
        PlacedPiece(piece.id, ring)
    }
}

/**
 * Solver spec section 5: the smallest distance from a grown piece to an obstacle. Each distance loses only its own
 * margin: an edge its guard, a neighbour the piece gap, and a flaw nothing because it is already grown.
 */
internal fun Problem.residualClearance(placed: List<PlacedPiece>): Um? {
    val regions = placed.map { PolygonRegionUm(it.cutLine) }
    val avoid = flaws.map { PolygonRegionUm(it) }
    val slack = mutableListOf<Long>()
    fun measure(result: ClearanceResult, margin: Long): Boolean = when (result) {
        is ClearanceResult.Measured -> slack.add(result.distance.value - margin)
        ClearanceResult.NoConstraints -> true
        ClearanceResult.OutOfRange -> false
    }
    if (!measure(minimumLayoutClearance(regions), pieceGap.value)) return null
    for (region in regions) {
        if (!measure(minimumLayoutClearance(listOf(region), null, avoid), 0)) return null
        guardedEdges().mapTo(slack) { (edge, guard) -> edge.distanceTo(region.outer) - guard.value }
    }
    return slack.minOrNull()?.takeIf { it >= 0 }?.let(::Um)
}

/** Cloth left past the last piece and the edge margin, clear of flaws. Null unless the cloth is a plain rectangle. */
internal fun Problem.endStrip(placed: List<PlacedPiece>): RectUm? {
    if (holes.isNotEmpty() || !cloth.isRectangleAtOrigin()) return null
    val stock = cloth.box()
    val used = (placed.map { it.cutLine } + flaws).maxOf { ring -> ring.vertices.maxOf { it.x.value } }
    val start = minOf(used + edgeGuard.maxOf { it.value }, stock.width.value)
    return RectUm(Um(start), Um(0), Um(stock.width.value - start), stock.height)
}

private fun Problem.guardedEdges(): List<Pair<LineUm, Um>> =
    (listOf(cloth) + holes).flatMap { it.edges() }.zip(edgeGuard)

private fun PolygonUm.edges() = vertices.indices.map { LineUm(vertices[it], vertices[(it + 1) % vertices.size]) }

/** Whole micrometres, rounded down. The caller has ruled out crossings, so an endpoint attains the minimum. */
private fun LineUm.distanceTo(ring: PolygonUm): Long {
    val squared = ring.edges().minOf { edge ->
        minOf(squaredTo(edge.from), squaredTo(edge.to), edge.squaredTo(from), edge.squaredTo(to))
    }
    var root = sqrt(squared.toDouble()).toLong()
    while (root * root > squared) root--
    while ((root + 1) * (root + 1) <= squared) root++
    return root
}

/** Squared distance rounded down. Coordinates are within [GEOMETRY_LIMIT], so only the squared cross product is big. */
private fun LineUm.squaredTo(p: PointUm): Long {
    val dx = to.x.value - from.x.value
    val dy = to.y.value - from.y.value
    val vx = p.x.value - from.x.value
    val vy = p.y.value - from.y.value
    val along = dx * vx + dy * vy
    val length = dx * dx + dy * dy
    if (along <= 0) return vx * vx + vy * vy
    if (along >= length) {
        val wx = p.x.value - to.x.value
        val wy = p.y.value - to.y.value
        return wx * wx + wy * wy
    }
    val cross = (dx * vy - dy * vx).toBigInteger()
    return (cross * cross / length.toBigInteger()).toLong()
}
