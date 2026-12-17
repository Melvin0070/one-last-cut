package com.onelastcut.core.model

import kotlinx.serialization.Serializable

@Serializable
data class MarkingPlan(val fold: FoldInstruction?, val steps: List<MarkingStep>)

@Serializable
data class FoldInstruction(
    val scheme: FoldScheme,
    val distances: List<TapeDistance>,
    val stripDepth: TapeDistance?,
    val text: SpokenText,
)

@Serializable
enum class StepKind { FOLD, REFERENCE, ANCHOR, POINT, CURVE, DART, ALLOWANCE, CUT }

@Serializable
sealed interface Reference {
    @Serializable
    data object Fold : Reference

    @Serializable
    data object Selvedge : Reference

    @Serializable
    data object Border : Reference

    @Serializable
    data object ReferenceLine : Reference

    @Serializable
    data object PieceCorner : Reference

    @Serializable
    data class Point(val id: String) : Reference
}

/** `distances[i]` is measured from `from[i]`. */
@Serializable
data class MarkingStep(
    val index: Int,
    val pieceId: PieceId?,
    val kind: StepKind,
    val from: List<Reference>,
    val distances: List<TapeDistance>,
    val text: SpokenText,
)
