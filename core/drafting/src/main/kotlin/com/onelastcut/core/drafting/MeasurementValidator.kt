package com.onelastcut.core.drafting

import com.onelastcut.core.model.DraftWarning
import com.onelastcut.core.model.FieldError
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.SpokenText
import java.math.BigDecimal
import kotlin.math.abs

/** Measurement-only checks. Checks that require drafted geometry happen after this pass. */
object MeasurementValidator {
    fun validate(template: Template, measurements: Map<String, Mm>): MeasurementValidation {
        val errors = mutableListOf<FieldError>()
        val warnings = mutableListOf<DraftWarning>()
        val values = mutableMapOf<String, Evaluation>()
        for ((key, spec) in template.measurements) {
            val value = measurements[key]?.value
            values[key] = when {
                value == null -> {
                    if (spec.required) errors += FieldError(key, SpokenText("draft.measurement.required"))
                    Evaluation.Unavailable
                }
                !value.isFinite() -> {
                    errors += FieldError(key, SpokenText("draft.measurement.non_finite"))
                    Evaluation.Unavailable
                }
                !spec.contains(Mm(value)) -> {
                    errors += FieldError(key, SpokenText("draft.measurement.range"))
                    Evaluation.Unavailable
                }
                else -> Evaluation.Number(value / MM_PER_INCH)
            }
        }
        val evaluator = Evaluator(template.derived, values)
        for (rule in template.rules) {
            when (evaluator.check(rule.condition)) {
                Check.PASS, Check.UNAVAILABLE -> Unit
                Check.INVALID -> errors += FieldError(rule.field, SpokenText("draft.measurement.rule_invalid"))
                Check.FAIL -> when (rule.severity) {
                    Severity.ERROR -> errors += FieldError(rule.field, SpokenText(rule.message))
                    Severity.WARN -> warnings += DraftWarning(rule.field, SpokenText(rule.message))
                }
            }
        }
        return MeasurementValidation(errors.toList(), warnings.toList())
    }
}

data class MeasurementValidation(val errors: List<FieldError>, val warnings: List<DraftWarning>)

internal const val MM_PER_INCH = 25.4
private val DECIMAL_MM_PER_INCH = BigDecimal("25.4")

// Round once to the representation of the metric input, not once before multiplication as well.
private fun metricEndpoint(inches: Double): Mm = Mm(BigDecimal.valueOf(inches).multiply(DECIMAL_MM_PER_INCH).toDouble())

private fun MeasurementSpec.contains(value: Mm): Boolean =
    value.value in metricEndpoint(range.start).value..metricEndpoint(range.endInclusive).value

internal enum class Check { PASS, FAIL, UNAVAILABLE, INVALID }

internal sealed interface Evaluation {
    data class Number(val value: Double) : Evaluation
    data object Unavailable : Evaluation
    data object Invalid : Evaluation
}

internal class Evaluator(private val derived: Map<String, Expr>, private val values: MutableMap<String, Evaluation>) {
    private val active = mutableSetOf<String>()

    init {
        // The loader orders dependencies before their users, bounding the evaluation stack for loaded templates.
        derived.keys.forEach { reference(it) }
    }

    fun check(condition: Condition): Check = when (condition) {
        is Condition.Compare -> compare(condition)
        is Condition.All -> {
            val results = condition.conditions.map(::compare)
            when {
                Check.INVALID in results -> Check.INVALID
                Check.UNAVAILABLE in results -> Check.UNAVAILABLE
                Check.FAIL in results -> Check.FAIL
                else -> Check.PASS
            }
        }
    }

    private fun compare(condition: Condition.Compare): Check {
        val left = evaluate(condition.left)
        val right = evaluate(condition.right)
        if (left == Evaluation.Invalid || right == Evaluation.Invalid) return Check.INVALID
        if (left !is Evaluation.Number || right !is Evaluation.Number) return Check.UNAVAILABLE
        val order = compareNumbers(left.value, right.value)
        val passes = when (condition.operator) {
            Comparison.LT -> order < 0
            Comparison.LE -> order <= 0
            Comparison.EQ -> order == 0
            Comparison.NE -> order != 0
            Comparison.GE -> order >= 0
            Comparison.GT -> order > 0
        }
        return if (passes) Check.PASS else Check.FAIL
    }

    fun evaluate(expression: Expr): Evaluation = when (expression) {
        is Expr.Number -> number(expression.value)
        is Expr.Ref -> reference(expression.key)
        is Expr.Negate -> when (val argument = evaluate(expression.argument)) {
            is Evaluation.Number -> number(-argument.value)
            else -> argument
        }
        is Expr.Binary -> binary(expression)
        is Expr.Band -> when (val input = evaluate(expression.input)) {
            is Evaluation.Number -> {
                val entry = expression.entries.lastOrNull { compareNumbers(input.value, it.lowerBound) >= 0 }
                if (entry == null) Evaluation.Invalid else entry.value?.let(::number) ?: Evaluation.Unavailable
            }
            else -> input
        }
    }

    private fun reference(key: String): Evaluation {
        values[key]?.let { return it }
        val expression = derived[key] ?: return Evaluation.Invalid
        if (!active.add(key)) return Evaluation.Invalid
        val value = evaluate(expression)
        active.remove(key)
        values[key] = value
        return value
    }

    private fun binary(expression: Expr.Binary): Evaluation {
        val left = evaluate(expression.left)
        val right = evaluate(expression.right)
        if (left == Evaluation.Invalid || right == Evaluation.Invalid) return Evaluation.Invalid
        if (left !is Evaluation.Number || right !is Evaluation.Number) return Evaluation.Unavailable
        val a = left.value
        val b = right.value
        return number(
            when (expression.operator) {
                Arithmetic.ADD -> a + b
                Arithmetic.SUBTRACT -> a - b
                Arithmetic.MULTIPLY -> a * b
                Arithmetic.DIVIDE -> a / b
                Arithmetic.MIN -> minOf(a, b)
                Arithmetic.MAX -> maxOf(a, b)
            },
        )
    }

    private fun number(value: Double): Evaluation =
        if (value.isFinite()) Evaluation.Number(value) else Evaluation.Invalid

    private fun compareNumbers(a: Double, b: Double): Int {
        // Unit conversion and fractional formulas can move an exact tape endpoint by a few floating-point bits.
        val tolerance = 4 * Math.ulp(maxOf(abs(a), abs(b)))
        return if (abs(a - b) <= tolerance) 0 else a.compareTo(b)
    }
}
