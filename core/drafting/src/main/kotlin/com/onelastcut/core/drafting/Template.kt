package com.onelastcut.core.drafting

import com.onelastcut.core.model.AllowanceClass
import com.onelastcut.core.model.Axis
import com.onelastcut.core.model.BorderChoice
import com.onelastcut.core.model.CurveMode
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.Turn

sealed interface TemplateLoadResult {
    data class Loaded(val template: Template) : TemplateLoadResult
    data class Invalid(val field: String, val reason: String) : TemplateLoadResult
}

data class Template(
    val id: String,
    val version: Int,
    val units: TemplateUnits,
    val measurements: Map<String, MeasurementSpec>,
    val rules: List<PlausibilityRule>,
    val derived: Map<String, Expr>,
    val pieces: Map<String, PieceSpec>,
    val joins: Map<String, JoinSpec>,
    val variants: VariantSpec,
)

enum class TemplateUnits { INCH }
enum class MeasurementUse { DRAFT, CHECK_ONLY }

/** These numbers belong to the inch-based file grammar, not to generated geometry. */
data class MeasurementSpec(
    val label: String,
    val range: ClosedFloatingPointRange<Double>,
    val step: Double,
    val required: Boolean,
    val use: MeasurementUse,
)

enum class Severity { ERROR, WARN }
data class PlausibilityRule(val condition: Condition, val severity: Severity, val field: String, val message: String)

data class PointExpr(val x: Expr, val y: Expr)

data class PieceSpec(
    val name: String,
    val optional: Boolean,
    val copies: Int,
    val points: Map<String, PointExpr>,
    val edges: List<EdgeSpec>,
    val fold: String?,
    val pairOf: String?,
    val grain: Axis,
    val turns: Set<Turn>,
    val borderCapable: Set<String>,
    val matchGroup: String?,
    val marks: List<DartSpec>,
)

data class DartSpec(val centre: PointExpr, val intake: Expr, val length: Expr?)

data class EdgeSpec(
    val id: String,
    val from: String,
    val to: String,
    val shape: EdgeShape,
    val allowanceClass: AllowanceClass,
)

sealed interface EdgeShape {
    data object Line : EdgeShape
    data class Concave(val control: PointExpr) : EdgeShape
    data class Convex(val controls: List<PointExpr>) : EdgeShape
}

data class JoinSpec(val split: JoinSplit, val worn: String, val matchGroup: String?, val requires: Condition?)

sealed interface JoinSplit {
    data class Fold(val piece: String) : JoinSplit
    data class Parallel(
        val edgesByPiece: Map<String, String>,
        val offsets: List<Expr>,
        val side: SplitSide,
    ) : JoinSplit
}

enum class SplitSide { INSIDE, OUTSIDE }
data class VariantSpec(
    val sleeveLengthFromOrder: Boolean,
    val borders: List<BorderChoice>,
    val foldSchemes: List<FoldScheme>,
    val curveMode: CurveMode,
)

sealed interface Expr {
    data class Number(val value: Double) : Expr
    data class Ref(val key: String) : Expr
    data class Negate(val argument: Expr) : Expr
    data class Binary(val operator: Arithmetic, val left: Expr, val right: Expr) : Expr
    data class Band(val input: Expr, val entries: List<BandEntry>) : Expr
}

enum class Arithmetic { ADD, SUBTRACT, MULTIPLY, DIVIDE, MIN, MAX }
data class BandEntry(val lowerBound: Double, val value: Double?)

sealed interface Condition {
    data class Compare(val operator: Comparison, val left: Expr, val right: Expr) : Condition
    data class All(val conditions: List<Compare>) : Condition
}

enum class Comparison { LT, LE, EQ, NE, GE, GT }
