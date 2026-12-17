package com.onelastcut.core.model

import kotlinx.serialization.Serializable

/** `done` holds the pieces already cut. */
@Serializable
data class Order(
    val templateId: String,
    val measurements: Map<String, Mm>,
    val options: OrderOptions,
    val allowances: EdgeAllowances,
    val done: Set<PieceId>,
)

@Serializable
data class OrderOptions(
    val sleeveLength: Mm,
    val acceptableSleeveLengths: List<Mm>,
    val borderEdges: Set<BorderChoice>,
    val optionalPieces: Set<String>,
    val foldSchemes: Set<FoldScheme>,
    val boxMode: Boolean,
    val curveMode: CurveMode,
    val allowedJoins: Set<JoinId>,
    val nudges: List<Nudge>,
)

@Serializable
enum class FoldScheme { FLAT, LENGTHWISE, GATE, STRIP_THEN_FOLD }

/** `ENVELOPE` plans with a superset of any curve the tailor might chalk. */
@Serializable
enum class CurveMode { ENVELOPE, DRAWN }

/** The tailor's move of one drafting point, in the piece's seam frame. */
@Serializable
data class Nudge(val pieceId: PieceId, val pointId: String, val by: VecMm)

@Serializable
enum class AllowanceClass { SIDE, SHOULDER, ARMHOLE, NECK, HEM, JOIN, FOLD, NONE }

@Serializable
data class EdgeAllowances(val byClass: Map<AllowanceClass, Mm>)
