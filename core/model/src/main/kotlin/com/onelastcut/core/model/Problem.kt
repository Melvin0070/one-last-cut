package com.onelastcut.core.model

import kotlinx.serialization.Serializable

/**
 * All the solver sees. Everything is in the cloth frame, so x is the grain.
 *
 * `edgeGuard` runs over the segments of `cloth`, then of each hole in order; each entry is the base guard plus that
 * segment's reading uncertainty. `flaws` are already grown by the base guard. `pieceGap` is the clearance between
 * two pieces and is separate from the guard.
 */
@Serializable
data class Problem(
    val cloth: PolygonUm,
    val holes: List<PolygonUm>,
    val edgeGuard: List<Um>,
    val flaws: List<PolygonUm>,
    val bands: List<Band>,
    val repeat: PrintRepeat,
    val pieces: List<SolvePiece>,
    val pieceGap: Um,
    val grid: Um,
    val links: List<Link>,
)

@Serializable
data class Band(val edge: ClothEdgeId, val polygon: PolygonUm)

/**
 * Geometry is in the piece's own frame, already rotated by planning from its drafted frame: at
 * [Turn.DEG_0] the drafted y-down direction (the grain) points along cloth +x.
 * `pairOf` marks the twin when both halves of a pair are placed separately.
 */
@Serializable
data class SolvePiece(
    val id: PieceId,
    val cutLine: PolygonUm,
    val turns: Set<Turn>,
    val borderEdges: List<BorderEdge>,
    val fold: FoldMark?,
    val pairOf: PieceId?,
)

/** `edge` must lie in the band that follows `band`, `depth` in from the cloth edge. */
@Serializable
data class BorderEdge(val edge: LineUm, val band: ClothEdgeId, val depth: Um)

/** `edge` (piece frame) must land on one of `onto` (cloth frame). */
@Serializable
data class FoldMark(val edge: LineUm, val onto: List<LineUm>)

@Serializable
sealed interface Link {
    @Serializable
    data class SameTurn(val a: PieceId, val b: PieceId) : Link

    /** The anchor difference less `draftedOffset`, modulo the repeat, must be within `tolerance`. */
    @Serializable
    data class PrintPhase(val a: PieceId, val b: PieceId, val draftedOffset: VecUm, val tolerance: Um) : Link

    @Serializable
    data class RigidGroup(val pieces: Set<PieceId>) : Link
}

@Serializable
data class Budget(val millis: Long, val nodes: Long)
