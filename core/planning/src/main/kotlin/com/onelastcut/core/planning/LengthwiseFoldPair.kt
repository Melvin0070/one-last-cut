package com.onelastcut.core.planning

import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.TransformUm
import com.onelastcut.core.geometry.isSeparatedFrom
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.SolvePiece
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VecUm

/** A proper placement of a named twin on its original open-cloth layer. */
data class FoldPairLayer(val pieceId: PieceId, val turn: Turn, val at: PointUm, val cut: PolygonUm)

/** One cut through two layers. The front is on the same face as the marked fold halves. */
data class FoldPairPlacement(val front: FoldPairLayer, val back: FoldPairLayer)

internal data class FoldPairOrientation(
    val turn: Turn,
    val front: SolvePiece,
    val back: SolvePiece,
    val rotated: PolygonUm,
    private val backRotated: PolygonUm,
) {
    fun verify(at: PointUm, creaseY: Um, below: Boolean, env: FoldEnvironment, gap: Um): FoldPairPlacement? {
        val cut = place(front, at) ?: return null
        if (cut.cut.vertices.any { if (below) it.y.value > creaseY.value else it.y.value < creaseY.value }) return null
        val target = env.reflection.apply(cut.cut).valueOrNull() ?: return null
        val backAt = PointUm(
            Um(target.vertices.minOf { it.x.value } - backRotated.vertices.minOf { it.x.value }),
            Um(target.vertices.minOf { it.y.value } - backRotated.vertices.minOf { it.y.value }),
        )
        val backCut = place(back, backAt) ?: return null
        if (!target.sameBoundary(backCut.cut)) return null
        val a = PolygonRegionUm(cut.cut)
        val b = PolygonRegionUm(backCut.cut)
        if (!env.clearsCloth(a) || !env.clearsCloth(b) || !a.isSeparatedFrom(b, gap)) return null
        return FoldPairPlacement(cut, backCut)
    }

    private fun place(piece: SolvePiece, at: PointUm): FoldPairLayer? {
        if (!at.isBounded() || turn !in piece.turns) return null
        val cut = TransformUm(turn, VecUm(at.x, at.y)).apply(piece.cutLine).valueOrNull() ?: return null
        return FoldPairLayer(piece.id, turn, at, cut.foldSnapshot())
    }
}

internal fun prepareFoldPair(a: SolvePiece, b: SolvePiece): List<FoldPairOrientation>? {
    val pieces = listOf(a, b)
    if (pieces.any { piece ->
            piece.fold != null || piece.borderEdges.isNotEmpty() || piece.turns.isEmpty() ||
                !piece.cutLine.vertices.all { it.isBounded() } || !PolygonRegionUm(piece.cutLine).isSupportedRegion()
        }
    ) {
        return null
    }
    // Keep grain direction (+x) unchanged. Translation allows independently drafted solve origins.
    val mirror = TransformUm(reflected = true).apply(a.cutLine).valueOrNull() ?: return null
    if (!mirror.normalized().sameBoundary(b.cutLine.normalized())) return null
    return listOf(Turn.DEG_0, Turn.DEG_180).filter { it in a.turns && it in b.turns }.flatMap { turn ->
        val rotation = TransformUm(turn)
        val ar = rotation.apply(a.cutLine).valueOrNull() ?: return null
        val br = rotation.apply(b.cutLine).valueOrNull() ?: return null
        listOf(FoldPairOrientation(turn, a, b, ar, br), FoldPairOrientation(turn, b, a, br, ar))
    }
}

private fun PolygonUm.normalized(): PolygonUm {
    val x = vertices.minOf { it.x.value }
    val y = vertices.minOf { it.y.value }
    return PolygonUm(vertices.map { PointUm(Um(it.x.value - x), Um(it.y.value - y)) })
}

/** Equal ordered boundaries, irrespective of ring winding and starting vertex. */
private fun PolygonUm.sameBoundary(other: PolygonUm): Boolean {
    val n = vertices.size
    if (other.vertices.size != n) return false
    val start = other.vertices.indexOf(vertices.first())
    return start >= 0 && (
        vertices.indices.all { vertices[it] == other.vertices[(start + it) % n] } ||
            vertices.indices.all { vertices[it] == other.vertices[(start - it + n) % n] }
        )
}
