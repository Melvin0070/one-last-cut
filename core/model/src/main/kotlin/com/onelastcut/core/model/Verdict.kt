package com.onelastcut.core.model

import kotlinx.serialization.Serializable

/** The five answers of the solver spec, section 1. */
@Serializable
sealed interface Verdict {
    val basis: SearchBasis

    @Serializable
    data class Fits(
        val layout: Layout,
        val scheme: FoldScheme,
        val minClearance: Um,
        val remnant: RectUm?,
        override val basis: SearchBasis,
    ) : Verdict

    @Serializable
    data class FitsWithJoin(
        val layout: Layout,
        val scheme: FoldScheme,
        val join: JoinProposal,
        val minClearance: Um,
        override val basis: SearchBasis,
    ) : Verdict

    /** TOO TIGHT: no safe layout on this grid, not proven impossible. */
    @Serializable
    data class Tight(override val basis: SearchBasis, val diagnostics: List<Shortfall>) : Verdict

    /** Proven: no layout at any position. */
    @Serializable
    data class NoFit(override val basis: SearchBasis, val diagnostics: List<Shortfall>) : Verdict

    /** Shown as NOT DECIDED. */
    @Serializable
    data class Unresolved(override val basis: SearchBasis, val reason: String) : Verdict
}

@Serializable
enum class Proof { SAFE_LAYOUT, NONE_ON_GRID, NONE_ANYWHERE, INCOMPLETE }

/** `nodes` and `millis` go to the run log and never into a hashed document: they differ between phones. */
@Serializable
data class SearchBasis(
    val grid: Um,
    val turns: Set<Turn>,
    val guard: Um,
    val pieceGap: Um,
    val proof: Proof,
    val joinsTried: Int,
    val nodes: Long,
    val millis: Long,
)

/** In the cloth frame. `stripDepth` is set only for [FoldScheme.STRIP_THEN_FOLD]. */
@Serializable
data class Layout(val placements: List<Placement>, val foldLines: List<LineUm>, val stripDepth: Um?)

@Serializable
data class Placement(
    val pieceId: PieceId,
    val turn: Turn,
    val mirrored: Boolean,
    val at: PointUm,
    val layers: Int,
)

@Serializable
enum class JoinKind { HIDDEN, DESIGN }

/**
 * `pieces` are the sub-pieces that replace `splits`; the layout places these, and the marking plan needs their
 * drafting points. `wornKey` says where the seam sits when worn.
 */
@Serializable
data class JoinProposal(
    val join: JoinId,
    val kind: JoinKind,
    val splits: PieceId,
    val splitAt: Um,
    val pieces: List<Piece>,
    val wornKey: String,
)

@Serializable
sealed interface Shortfall {
    @Serializable
    data class Area(val shortMm2: Long, val shortLength: Um) : Shortfall

    @Serializable
    data class PieceTooLarge(val pieceId: PieceId, val needs: RectUm, val largestClear: RectUm) : Shortfall

    @Serializable
    data class CannotFitTogether(val pieces: Set<PieceId>) : Shortfall

    /** The smallest single change that would fit. */
    @Serializable
    data class NeedsChange(val change: Change) : Shortfall
}
