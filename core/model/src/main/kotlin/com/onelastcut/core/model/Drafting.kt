package com.onelastcut.core.model

import kotlinx.serialization.Serializable

@Serializable
data class EdgeRef(val pieceId: PieceId, val edgeId: String)

/**
 * `at` is in the piece's seam frame. `edges` holds the edges the point lies on: one on an edge, two at a corner,
 * none for an interior mark such as a dart apex.
 */
@Serializable
data class DraftPoint(val id: String, val at: PointMm, val edges: Set<String>, val textKey: String)

/**
 * A piece with a `foldEdge` is a half. A mirrored pair (`mirrorOf`) is one placement through two layers under a
 * fold and two placements when flat.
 */
@Serializable
data class Piece(
    val id: PieceId,
    val name: String,
    val seamLine: Polygon,
    val cutLine: Polygon,
    val foldEdge: EdgeRef?,
    val mirrorOf: PieceId?,
    val grain: Axis,
    val turns: Set<Turn>,
    val borderEdges: Set<EdgeRef>,
    val matchGroup: String?,
    val draftPoints: List<DraftPoint>,
)

@Serializable
data class DraftWarning(val field: String?, val message: SpokenText)

@Serializable
data class FieldError(val field: String, val message: SpokenText)

@Serializable
sealed interface DraftResult {
    @Serializable
    data class Drafted(val pieces: List<Piece>, val warnings: List<DraftWarning>) : DraftResult

    @Serializable
    data class Invalid(val errors: List<FieldError>) : DraftResult
}
