package com.onelastcut.core.drafting

import com.onelastcut.core.model.AllowanceClass
import com.onelastcut.core.model.Axis
import com.onelastcut.core.model.BorderChoice
import com.onelastcut.core.model.CurveMode
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.Turn
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

object TemplateLoader {
    fun load(source: String): TemplateLoadResult {
        if (source.length > 262_144) return TemplateLoadResult.Invalid("$", "Template is too large")
        return try {
            JsonKeys(source).check()
            TemplateLoadResult.Loaded(Reader().read(Field("", Json.parseToJsonElement(source))))
        } catch (error: InvalidField) {
            TemplateLoadResult.Invalid(error.path, error.reason)
        } catch (_: SerializationException) {
            TemplateLoadResult.Invalid("$", "Expected a JSON template document")
        }
    }
}

private class Reader {
    private var measurements = emptyMap<String, MeasurementSpec>()
    private var derivedFields = emptyMap<String, Field>()
    private val derived = linkedMapOf<String, Expr>()
    private val depths = mutableMapOf<String, Int>()
    private val active = mutableSetOf<String>()

    fun read(root: Field): Template {
        root.keys("template", "version", "units", "measurements", "rules", "derived", "pieces", "joins", "variants")
        val id = root["template"].id()
        val version = root["version"].integer()
        if (version != 1) root["version"].fail("Only version 1 is supported")
        val units = root["units"].choice("inch" to TemplateUnits.INCH)
        measurements = root["measurements"].entries(expressionNames = true).mapValues { measurement(it.value) }
        derivedFields = root["derived"].optionalEntries(expressionNames = true)
        for ((key, field) in derivedFields) {
            if (key in measurements) field.fail("Identifier is already a measurement")
            derive(key, field, field)
        }
        val rules = root["rules"].optionalItems().map(::rule)
        val pieceFields = root["pieces"].entries()
        if (pieceFields.isEmpty()) root["pieces"].fail("Expected at least one piece")
        val pieces = pieceFields.mapValues { piece(it.value) }
        val twins = mutableSetOf<String>()
        for ((key, piece) in pieces) {
            val twin = piece.pairOf ?: continue
            if (twin in pieces || !twins.add(twin)) {
                pieceFields.getValue(key)["pair_of"].fail("Mirrored twin ID must be unused")
            }
        }
        val joins = root["joins"].optionalEntries().mapValues { join(it.value, pieces) }
        val variants = variants(root["variants"])
        return Template(id, version, units, measurements, rules, derived.toMap(), pieces, joins, variants)
    }

    private fun measurement(field: Field): MeasurementSpec {
        field.keys("label", "range", "step", "required", "use")
        val range = field["range"].items(2).map { it.number() }
        if (range[0] < 0 || range[0] >= range[1] || range[1] > 1_000) {
            field["range"].fail("Expected an increasing range within 0 to 1000 inches")
        }
        val step = field["step"].number()
        if (step < 1.0 / 64 || step > range[1] - range[0]) {
            field["step"].fail("Step must be at least 1/64 inch and no wider than the range")
        }
        return MeasurementSpec(
            field["label"].id(), range[0]..range[1], step, field["required"].boolean(),
            field["use"].optional { enum<MeasurementUse>() } ?: MeasurementUse.DRAFT,
        )
    }

    private fun derive(key: String, reference: Field, root: Field): Int {
        depths[key]?.let { return it }
        if (!active.add(key)) reference.fail("Cyclic reference to '$key'")
        if (active.size > MAX_DERIVED_DEPTH) root.fail("Derived dependency chain is too long")
        val field = derivedFields.getValue(key)
        val dependencies = linkedSetOf<String>()
        val expression = parser(field, condition = false) { dependencies.add(it) }.expression()
        val depth = 1 + (dependencies.maxOfOrNull { derive(it, field, root) } ?: 0)
        if (depth > MAX_DERIVED_DEPTH) field.fail("Derived dependency chain is too long")
        derived[key] = expression
        depths[key] = depth
        active.remove(key)
        return depth
    }

    private fun expr(field: Field): Expr = parser(field, condition = false).expression()

    private fun parser(
        field: Field,
        condition: Boolean,
        allowances: Boolean = false,
        onDerived: (String) -> Unit = {},
    ): ExpressionParser =
        ExpressionParser(if (condition) field.text() else field.expressionText(), { key ->
            val allowance = allowances && AllowanceClass.entries.any { it.name == key }
            when {
                allowance && (key in derivedFields || key in measurements) ->
                    field.fail("Identifier '$key' also names an allowance class")
                key in derivedFields -> onDerived(key)
                measurements[key]?.let { condition || it.use == MeasurementUse.DRAFT } == true -> Unit
                allowance -> Unit
                else -> field.fail("Unknown or unavailable identifier '$key'")
            }
        }, field::fail)

    private fun rule(field: Field): PlausibilityRule {
        field.keys("error", "warn", "field", "message")
        val error = field["error"].present
        if (error == field["warn"].present) field.fail("Expected exactly one of error or warn")
        val key = field["field"].id()
        if (key !in measurements) field["field"].fail("Unknown measurement '$key'")
        val condition = parser(field[if (error) "error" else "warn"], condition = true).condition()
        return PlausibilityRule(condition, if (error) Severity.ERROR else Severity.WARN, key, field["message"].id())
    }

    private fun point(field: Field): PointExpr {
        val (x, y) = field.items(2)
        return PointExpr(expr(x), expr(y))
    }

    private fun piece(field: Field): PieceSpec {
        field.keys(
            "name", "optional", "copies", "points", "edges", "rect", "fold", "pair_of", "grain", "turns",
            "border_capable", "match_group", "marks",
        )
        val (points, edges) = if (field["rect"].present) {
            if (field["points"].present || field["edges"].present) field["rect"].fail("Cannot combine rect and outline")
            rectangle(field["rect"])
        } else {
            val points = field["points"].entries().mapValues { point(it.value) }
            points to outline(field["edges"], points.keys)
        }
        val byId = edges.associateBy { it.id }
        val fold = field["fold"].optional { id() }
        val foldEdges = edges.filter { it.allowanceClass == AllowanceClass.FOLD }
        val validFold = if (fold == null) {
            foldEdges.isEmpty()
        } else {
            foldEdges.singleOrNull()?.let { it.id == fold && it.shape == EdgeShape.Line } == true
        }
        if (!validFold) {
            field["fold"].fail("Expected the only straight FOLD edge")
        }
        val pair = field["pair_of"].optional { id() }
        if (pair != null && fold != null) field["pair_of"].fail("A folded half cannot also have a mirrored twin")
        val copies = field["copies"].optional { integer() } ?: 1
        if (copies !in 1..64) field["copies"].fail("Expected 1 to 64 copies")
        val border = field["border_capable"].unique { edge ->
            val id = edge.id()
            if (id !in byId || id == fold) edge.fail("Expected an existing non-fold edge")
            id
        }
        val turns = field["turns"].unique(required = true) { turn ->
            val degrees = turn.integer()
            Turn.entries.firstOrNull { it.name == "DEG_$degrees" } ?: turn.fail("Unsupported turn")
        }
        if (turns.isEmpty()) field["turns"].fail("Expected at least one turn")
        return PieceSpec(
            field["name"].id(), field["optional"].optional { boolean() } ?: false, copies, points, edges, fold, pair,
            field["grain"].choice("warp" to Axis.Y, "weft" to Axis.X), turns, border,
            field["match_group"].optional { id() }, field["marks"].optionalItems().map(::dart),
        )
    }

    private fun rectangle(field: Field): Pair<Map<String, PointExpr>, List<EdgeSpec>> {
        field.keys("w", "h", "class")
        val w = expr(field["w"])
        val h = expr(field["h"])
        val zero = Expr.Number(0.0)
        val points = linkedMapOf(
            "TL" to PointExpr(zero, zero), "TR" to PointExpr(w, zero),
            "BR" to PointExpr(w, h), "BL" to PointExpr(zero, h),
        )
        val allowance = field["class"].enum<AllowanceClass>()
        if (allowance == AllowanceClass.FOLD) field["class"].fail("A rectangle cannot have FOLD on every edge")
        val corners = points.keys.toList()
        val edges = listOf("top", "right", "bottom", "left").mapIndexed { index, id ->
            EdgeSpec(id, corners[index], corners[(index + 1) % corners.size], EdgeShape.Line, allowance)
        }
        return points to edges
    }

    private fun outline(field: Field, points: Set<String>): List<EdgeSpec> {
        val fields = field.items()
        if (fields.size < 3) field.fail("Expected at least three edges")
        val ids = mutableSetOf<String>()
        val vertices = mutableSetOf<String>()
        val edges = fields.map { edge ->
            edge.keys("id", "from", "to", "shape", "class")
            val id = edge["id"].id()
            if (!ids.add(id)) edge["id"].fail("Duplicate edge '$id'")
            val from = edge["from"].id()
            val to = edge["to"].id()
            if (from !in points) edge["from"].fail("Unknown point '$from'")
            if (to !in points || from == to) edge["to"].fail("Expected a different declared point")
            EdgeSpec(id, from, to, shape(edge["shape"]), edge["class"].enum())
        }
        for ((index, edge) in edges.withIndex()) {
            val previous = edges[(index + edges.lastIndex) % edges.size]
            if (edge.from != previous.to) fields[index]["from"].fail("Edge must start where the previous edge ends")
            if (!vertices.add(edge.from)) fields[index]["from"].fail("Repeated vertex in outline")
        }
        return edges
    }

    private fun shape(field: Field): EdgeShape {
        if (field.value is JsonPrimitive) return field.choice("line" to EdgeShape.Line)
        field.keys("concave", "convex")
        if (field["concave"].present == field["convex"].present) field.fail("Expected one curve shape")
        if (field["concave"].present) return EdgeShape.Concave(point(field["concave"]))
        val controls = field["convex"].items().map(::point)
        if (controls.isEmpty()) field["convex"].fail("Expected at least one control point")
        return EdgeShape.Convex(controls)
    }

    private fun dart(field: Field): DartSpec {
        field.keys("dart")
        val spec = field["dart"]
        spec.keys("centre", "intake", "length")
        return DartSpec(point(spec["centre"]), expr(spec["intake"]), spec["length"].optional { expr(this) })
    }

    private fun join(field: Field, pieces: Map<String, PieceSpec>): JoinSpec {
        field.keys("worn", "match_group", "split", "requires")
        val split = field["split"]
        split.keys("fold", "parallel")
        if (split["fold"].present == split["parallel"].present) split.fail("Expected one split type")
        val spec = if (split["fold"].present) {
            val piece = split["fold"].id()
            if (pieces[piece]?.fold == null) split["fold"].fail("Expected a piece with a fold")
            JoinSplit.Fold(piece)
        } else {
            val parallel = split["parallel"]
            parallel.keys("edges", "offsets", "side")
            val edges = parallel["edges"].entries().mapValues { (piece, edge) ->
                edge.id().also { id ->
                    if (pieces[piece]?.edges?.any { it.id == id && it.shape == EdgeShape.Line } != true) {
                        edge.fail("Expected a straight edge on a declared piece")
                    }
                }
            }
            if (edges.isEmpty()) parallel["edges"].fail("Expected at least one target edge")
            val offsets = parallel["offsets"].items().map(::expr)
            if (offsets.isEmpty()) parallel["offsets"].fail("Expected at least one offset")
            val side = parallel["side"].choice("inside" to SplitSide.INSIDE, "outside" to SplitSide.OUTSIDE)
            JoinSplit.Parallel(edges, offsets, side)
        }
        val requires = field["requires"].optional { parser(this, condition = true, allowances = true).condition() }
        return JoinSpec(spec, field["worn"].id(), field["match_group"].optional { id() }, requires)
    }

    private fun variants(field: Field): VariantSpec {
        if (field.present) field.keys("sleeve_length", "border", "fold_schemes", "curve_mode")
        val sleeve = field["sleeve_length"].optional { choice("from_order" to true) } ?: false
        val borders = field["border"].optional { unique { BorderChoice(it.id()) }.toList() }
            ?: listOf(BorderChoice("none"))
        val folds = field["fold_schemes"].optional { unique { it.lowercaseEnum<FoldScheme>() }.toList() }
            ?: listOf(FoldScheme.LENGTHWISE, FoldScheme.GATE, FoldScheme.STRIP_THEN_FOLD, FoldScheme.FLAT)
        if (folds.isEmpty()) field["fold_schemes"].fail("Expected at least one fold scheme")
        val curveMode = field["curve_mode"].optional { lowercaseEnum<CurveMode>() } ?: CurveMode.ENVELOPE
        return VariantSpec(sleeve, borders, folds, curveMode)
    }
}

private const val MAX_DERIVED_DEPTH = 64

internal class InvalidField(val path: String, val reason: String) : RuntimeException(null, null, false, false)

private data class Field(val path: String, val value: JsonElement?) {
    val present: Boolean get() = value != null

    operator fun get(key: String): Field =
        Field(if (path.isEmpty()) key else "$path.$key", (value as? JsonObject)?.get(key))

    fun fail(reason: String): Nothing = throw InvalidField(path.ifEmpty { "$" }, reason)

    fun keys(vararg allowed: String) {
        val obj = value as? JsonObject ?: fail("Expected an object")
        obj.keys.firstOrNull { it !in allowed }?.let { this[it].fail("Unknown field") }
    }

    fun entries(expressionNames: Boolean = false): Map<String, Field> {
        val obj = value as? JsonObject ?: fail("Expected an object")
        val pattern = if (expressionNames) ExpressionParser.IDENTIFIER else ID
        return obj.keys.associateWith { key ->
            val field = this[key]
            if (!pattern.matches(key) || (expressionNames && key == "and")) field.fail("Invalid identifier")
            field
        }
    }

    fun optionalEntries(expressionNames: Boolean = false): Map<String, Field> =
        optional { entries(expressionNames) }.orEmpty()

    fun items(size: Int? = null): List<Field> {
        val array = value as? JsonArray ?: fail("Expected an array")
        if (size != null && array.size != size) fail("Expected $size entries")
        return array.mapIndexed { index, element -> Field("$path[$index]", element) }
    }

    fun optionalItems(): List<Field> = optional { items() }.orEmpty()

    fun <T> unique(required: Boolean = false, parse: (Field) -> T): Set<T> = buildSet {
        for (item in if (required) items() else optionalItems()) {
            if (!add(parse(item))) item.fail("Duplicate entry")
        }
    }

    fun text(): String = (value as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotBlank() }?.content
        ?: fail("Expected a nonempty string")

    fun expressionText(): String = (value as? JsonPrimitive)?.let { if (it.isString) text() else numeric() }
        ?: fail("Expected an expression")

    private fun numeric(): String =
        (value as? JsonPrimitive)?.takeIf { !it.isString && NUMBER.matches(it.content) }?.content
            ?: fail("Expected a number")

    fun number(): Double = numeric().toDoubleOrNull()?.takeIf { it.isFinite() } ?: fail("Expected a finite number")

    fun integer(): Int = numeric().toIntOrNull() ?: fail("Expected an integer")

    fun boolean(): Boolean = (value as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toBooleanStrictOrNull()
        ?: fail("Expected a boolean")

    fun id(): String = text().takeIf(ID::matches) ?: fail("Invalid identifier")

    fun <T> choice(vararg choices: Pair<String, T>): T {
        val key = text()
        return choices.firstOrNull { it.first == key }?.second ?: fail("Unknown value '$key'")
    }

    inline fun <reified T : Enum<T>> enum(): T = enumValues<T>().firstOrNull { it.name == text() }
        ?: fail("Unknown value")

    inline fun <reified T : Enum<T>> lowercaseEnum(): T =
        enumValues<T>().firstOrNull { it.name.lowercase() == text() } ?: fail("Unknown value")

    fun <T> optional(read: Field.() -> T): T? = if (present) read() else null

    companion object {
        private val ID = Regex("[A-Za-z_][A-Za-z_0-9.-]*")
        private val NUMBER = Regex("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?")
    }
}
