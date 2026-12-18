package com.onelastcut.core.drafting

import com.onelastcut.core.model.Mm
import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MeasurementValidatorTest {
    private val baseline = mapOf(
        "B" to 36.0, "W" to 30.0, "SH" to 14.0, "BL" to 14.0,
        "SL" to 8.0, "SG" to 11.0, "FND" to 7.0, "BND" to 5.5,
    )
    private val rules = listOf(
        Rule("W", "W <= B + 6", "waist", "W" to 42.0, "W" to 42.25),
        Rule("SH", "SH < B / 2", "shoulder", "SH" to 17.75, "SH" to 18.0),
        Rule("SH", "SH / 2 - 2 >= 0.5", "neck_clearance", "SH" to 5.0, "SH" to 4.75),
        Rule("FND", "FND < BL", "front_neck", "FND" to 13.75, "FND" to 14.0),
        Rule("BND", "BND < BL", "back_neck", "BND" to 13.75, "BND" to 14.0),
        Rule("SL", "SL >= B / 8 + 1 / 2", "cap_clearance", "SL" to 5.0, "SL" to 4.75),
        Rule("SG", "SG / 2 <= B / 6 + 1", "sleeve_hem", "SG" to 14.0, "SG" to 14.25, warning = true),
        Rule("B", "B >= 30 and B < 45", "apex", "B" to 30.0, "B" to 29.75, warning = true),
    )

    @Test
    fun eachPreDraftRuleReportsItsFieldAndDisposition() {
        // Isolate each predicate, including failures normally caught by a field range first.
        val template = fixture()
        for (rule in rules) {
            val isolated = template.copy(rules = template.rules.filter { it.message == rule.message })
            val passing = validate(isolated, baseline + rule.passing)
            assertTrue(passing.errors.isEmpty() && passing.warnings.isEmpty(), rule.message)
            val failing = validate(isolated, baseline + rule.failing)
            assertEquals(if (rule.warning) emptyList() else listOf(rule.field), failing.errors.map { it.field })
            assertEquals(if (rule.warning) listOf(rule.field) else emptyList(), failing.warnings.map { it.field })
            val message = failing.errors.singleOrNull()?.message ?: failing.warnings.single().message
            assertEquals(rule.message, message.textKey)
        }
        val upper = template.copy(rules = template.rules.filter { it.message == "apex" })
        assertTrue(validate(upper, baseline + ("B" to 44.75)).warnings.isEmpty())
        assertEquals("apex", validate(upper, baseline + ("B" to 45.0)).warnings.single().message.textKey)
    }

    @Test
    fun acceptsReferenceSizeInputs() {
        val template = fixture()
        val sizes = listOf(
            mapOf("B" to 32.0, "W" to 26.0, "SH" to 13.0, "BL" to 13.5, "SL" to 7.0, "SG" to 10.0),
            emptyMap(),
            mapOf("B" to 40.0, "W" to 34.0, "SH" to 15.0, "BL" to 14.5, "SL" to 8.5, "SG" to 12.5),
        )
        for (size in sizes) {
            val report = validate(template, baseline + size)
            assertTrue(report.errors.isEmpty() && report.warnings.isEmpty(), size.toString())
        }
    }

    @Test
    fun validatesInclusiveRangesAndOptionalMeasurementsWithoutRounding() {
        val template = fixture().copy(rules = emptyList())
        val narrowed = template.copy(
            measurements = template.measurements + (
                "B" to template.measurements.getValue("B").copy(range = 28.0..48.0)
                ),
        )
        val input = baseline.mapValues { metric(it.value) }
        val report = MeasurementValidator.validate(narrowed, input - "W" + ("B" to Mm(Double.NaN)) + ("AH" to Mm(-1.0)))
        assertEquals(listOf("B", "W", "AH"), report.errors.map { it.field })
        for (endpoint in listOf(28.0, 48.0, 28.0625)) {
            assertTrue(validate(narrowed, baseline + ("B" to endpoint)).errors.isEmpty())
        }
        for (outside in listOf(27.999, 48.001)) {
            assertEquals("B", validate(narrowed, baseline + ("B" to outside)).errors.single().field)
        }
    }

    @Test
    fun evaluatesDerivedBandsAndDistinguishesUnavailableOptionalFromInvalidArithmetic() {
        val template = fixture("\"lower\": \"max(1, B / 2)\", \"threshold\": \"band(lower, [0:2, 18:4])\"")
        val condition = Condition.Compare(Comparison.GT, Expr.Ref("AH"), Expr.Ref("threshold"))
        val rule = PlausibilityRule(condition, Severity.WARN, "AH", "threshold")
        val isolated = template.copy(rules = listOf(rule))
        assertTrue(validate(isolated, baseline).warnings.isEmpty())
        assertEquals("threshold", validate(isolated, baseline + ("AH" to 4.0)).warnings.single().message.textKey)
        assertTrue(validate(isolated, baseline + ("AH" to 4.25)).warnings.isEmpty())
        val broken = isolated.copy(
            derived = isolated.derived + (
                "threshold" to Expr.Binary(
                    Arithmetic.DIVIDE, Expr.Number(1.0), Expr.Number(0.0),
                )
                ),
        )
        assertEquals("AH", validate(broken, baseline + ("AH" to 4.25)).errors.single().field)
    }

    @Test
    fun acceptsLiteralMetricEndpointsButNotTheirNextRepresentableOutsideValues() {
        val fixture = fixture().copy(rules = emptyList())
        val endpoints = listOf(48.0 to 1219.2, 46.0 to 1168.4, 24.0 to 609.6, 48.125 to 1222.375)
        for ((inches, mm) in endpoints) {
            val measurement = fixture.measurements.getValue("B").copy(range = 24.0..inches)
            val template = fixture.copy(measurements = mapOf("B" to measurement))
            for (endpoint in listOf(609.6, mm)) {
                assertTrue(MeasurementValidator.validate(template, mapOf("B" to Mm(endpoint))).errors.isEmpty())
            }
            for (outside in listOf(Math.nextDown(609.6), Math.nextUp(mm))) {
                val report = MeasurementValidator.validate(template, mapOf("B" to Mm(outside)))
                assertEquals("B", report.errors.single().field)
            }
        }
    }

    private fun validate(template: Template, inches: Map<String, Double>) =
        MeasurementValidator.validate(template, inches.mapValues { metric(it.value) })

    private fun metric(inches: Double) = Mm(BigDecimal.valueOf(inches).multiply(BigDecimal("25.4")).toDouble())

    private fun fixture(derived: String = ""): Template {
        val fields = (baseline.keys + "AH").joinToString { key ->
            "\"$key\": {\"label\": \"$key\", \"range\": [0, 100], \"step\": 0.25, \"required\": ${key != "AH"}}"
        }
        val conditions = rules.joinToString { rule ->
            val severity = if (rule.warning) "warn" else "error"
            "{\"$severity\": \"${rule.expression}\", \"field\": \"${rule.field}\", \"message\": \"${rule.message}\"}"
        }
        val json = """
            {"template": "test.measurements", "version": 1, "units": "inch", "measurements": {$fields},
             "rules": [$conditions], "derived": {$derived},
             "pieces": {"test": {"name": "test", "grain": "warp", "turns": [0],
               "rect": {"w": 1, "h": 1, "class": "NONE"}}}}
        """.trimIndent()
        return (TemplateLoader.load(json) as TemplateLoadResult.Loaded).template
    }

    private data class Rule(
        val field: String,
        val expression: String,
        val message: String,
        val passing: Pair<String, Double>,
        val failing: Pair<String, Double>,
        val warning: Boolean = false,
    )
}
