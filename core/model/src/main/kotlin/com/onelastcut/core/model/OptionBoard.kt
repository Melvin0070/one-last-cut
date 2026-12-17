package com.onelastcut.core.model

import kotlinx.serialization.Serializable

/** Hashed as a document, so like every verdict in it, it holds lengths in [Um] only. */
@Serializable
data class OptionBoard(
    val asOrdered: Verdict,
    val variants: List<VariantResult>,
    val relaxations: List<Relaxation>,
)

@Serializable
data class Variant(
    val id: VariantId,
    val sleeveLength: Um,
    val border: BorderChoice?,
    val join: JoinId?,
)

@Serializable
data class VariantResult(val variant: Variant, val verdict: Verdict)

@Serializable
data class Relaxation(val change: Change, val verdict: Verdict)

/** One change to the order that can turn a miss into a fit. The guard band is never offered as one. */
@Serializable
sealed interface Change {
    @Serializable
    data class ShortenSleeve(val to: Um) : Change

    @Serializable
    data class NarrowSideAllowance(val to: Um) : Change

    @Serializable
    data class AllowCrossGrain(val pieceId: PieceId) : Change

    @Serializable
    data class ReleaseBorder(val border: BorderChoice) : Change

    @Serializable
    data class AllowJoin(val join: JoinId) : Change
}

/** The cloth with the pieces on it, and the cut pieces arranged as the garment, front then back. */
@Serializable
data class PreviewSet(val onCloth: FileRef, val asGarment: List<FileRef>)
