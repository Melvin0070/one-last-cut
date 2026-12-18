package com.onelastcut.core.drafting

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class TemplateLoaderTest {
    private val template = """
        {
          "template": "test.panel", "version": 1, "units": "inch",
          "measurements": {"W": {"label": "width", "range": [10, 40], "step": 0.25, "required": true}},
          "derived": {"half": "W / 2", "offset": "max(half, 1/2)"},
          "pieces": {
            "panel": {
              "name": "panel", "grain": "warp", "turns": [0, 180], "fold": "fold",
              "points": {"A": [0, 0], "B": ["offset", 0], "C": [0, "half"]},
              "edges": [
                {"id": "top", "from": "A", "to": "B", "shape": "line", "class": "HEM"},
                {"id": "side", "from": "B", "to": "C", "shape": "line", "class": "SIDE"},
                {"id": "fold", "from": "C", "to": "A", "shape": "line", "class": "FOLD"}
              ],
              "border_capable": ["top"]
            }
          }
        }
    """.trimIndent()

    @Test
    fun loadsGarmentDataWithoutBuiltInGarmentIds() {
        val result = assertIs<TemplateLoadResult.Loaded>(TemplateLoader.load(template))
        assertEquals("test.panel", result.template.id)
        assertEquals(listOf("half", "offset"), result.template.derived.keys.toList())
        assertEquals("fold", result.template.pieces.getValue("panel").fold)
    }

    @Test
    fun reportsTheInvalidField() {
        val cases = listOf(
            ("\"version\": 1" to "\"version\": 2") to "version",
            ("\"version\": 1" to "\"vers\\u0069on\": 2, \"version\": 1") to "version",
            ("[10, 40]" to "[40, 10]") to "measurements.W.range",
            ("[10, 40]" to "[10, 1e308]") to "measurements.W.range",
            ("0.25" to "1e-300") to "measurements.W.step",
            ("\"name\": \"panel\"" to "\"name\": \"panel\", \"copies\": 2147483647") to "pieces.panel.copies",
            ("\"name\": \"panel\"" to "\"name\": \"first\", \"name\": \"panel\"") to "pieces.panel.name",
            ("W / 2" to "UNDECLARED / 2") to "derived.half",
            ("W / 2" to "offset / 2") to "derived.offset",
            ("W / 2" to "band(W, [10:2, 5:none])") to "derived.half",
            ("max(half, 1/2)" to "external(half)") to "derived.offset",
            ("[\"offset\", 0]" to "[\"offset +\", 0]") to "pieces.panel.points.B[0]",
            ("\"to\": \"B\"" to "\"to\": \"Z\"") to "pieces.panel.edges[0].to",
            ("\"from\": \"B\"" to "\"from\": \"A\"") to "pieces.panel.edges[1].from",
            ("\"fold\": \"fold\"" to "\"fold\": \"side\"") to "pieces.panel.fold",
            ("[\"top\"]" to "[\"missing\"]") to "pieces.panel.border_capable[0]",
            ("[0, 180]" to "[0, 0]") to "pieces.panel.turns[1]",
            ("\"required\": true" to "\"required\": \"true\"") to "measurements.W.required",
            ("\"required\": true" to "\"requred\": true") to "measurements.W.requred",
        )
        for ((replacement, field) in cases) {
            val (old, new) = replacement
            val invalid = assertIs<TemplateLoadResult.Invalid>(TemplateLoader.load(template.replace(old, new)))
            assertEquals(field, invalid.field)
        }
    }

    @Test
    fun preservesRulesBandsJoinsAndVariantOrder() {
        val options = """
            "rules": [{"warn": "W >= 10 and W < 40", "field": "W", "message": "width.warning"}],
            "joins": {"centre": {"worn": "join.centre", "split": {"fold": "panel"}}},
            "variants": {"fold_schemes": ["gate", "flat"], "border": ["none", "panel.top"]},
        """.trimIndent()
        val source = template.replace("\"pieces\":", "$options\n\"pieces\":")
            .replace("max(half, 1/2)", "band(half, [5:1/2, 20:none])")
        val result = assertIs<TemplateLoadResult.Loaded>(TemplateLoader.load(source)).template
        val band = assertIs<Expr.Band>(result.derived.getValue("offset"))
        assertEquals(listOf(BandEntry(5.0, 0.5), BandEntry(20.0, null)), band.entries)
        assertEquals(2, assertIs<Condition.All>(result.rules.single().condition).conditions.size)
        assertEquals(JoinSplit.Fold("panel"), result.joins.getValue("centre").split)
        assertEquals(listOf("GATE", "FLAT"), result.variants.foldSchemes.map { it.name })
        assertEquals(listOf("none", "panel.top"), result.variants.borders.map { it.value })
    }

    @Test
    fun rejectsMalformedDocument() {
        assertEquals("$", assertIs<TemplateLoadResult.Invalid>(TemplateLoader.load("{")).field)
    }

    @Test
    fun loadsTwoFoldHalvesAndMirroredSleeve() {
        val panel = template.substringAfter("\"panel\": ").substringBeforeLast("\n  }").trim()
        val source = """
            {
              "template": "test.three_pieces", "version": 1, "units": "inch",
              "measurements": {"W": {"label": "width", "range": [10, 40], "step": 0.25, "required": true}},
              "derived": {"half": "W/2", "offset": "half"},
              "pieces": {
                "front": $panel,
                "back": $panel,
                "sleeve": {
                  "name": "sleeve", "grain": "warp", "turns": [0, 90, 180, 270], "pair_of": "sleeve_r",
                  "rect": {"w": "half", "h": 8, "class": "NONE"}, "border_capable": ["bottom"]
                }
              },
              "variants": {
                "sleeve_length": "from_order", "border": ["none", "sleeve_hem"], "fold_schemes": ["gate", "flat"]
              }
            }
        """.trimIndent()
        val loaded = assertIs<TemplateLoadResult.Loaded>(TemplateLoader.load(source)).template
        assertEquals("fold", loaded.pieces.getValue("front").fold)
        assertEquals("fold", loaded.pieces.getValue("back").fold)
        assertEquals("sleeve_r", loaded.pieces.getValue("sleeve").pairOf)
        assertEquals(true, loaded.variants.sleeveLengthFromOrder)
    }

    @Test
    fun rejectsLongDerivedChainsRegardlessOfDeclarationOrder() {
        val definitions = (0..64).map { index ->
            val expression = if (index == 0) "1" else "d${index - 1}"
            "\"d$index\": \"$expression\""
        }
        for (entries in listOf(definitions, definitions.reversed())) {
            val source = template.replace("\"derived\": {", "\"derived\": {${entries.joinToString()}, ")
            val result = assertIs<TemplateLoadResult.Invalid>(TemplateLoader.load(source))
            assertEquals("derived.d64", result.field)
        }
    }

    @Test
    fun rejectsRawControlCharactersButAcceptsEscapedWhitespace() {
        val invalid = assertIs<TemplateLoadResult.Invalid>(TemplateLoader.load(template.replace("W / 2", "W\n/ 2")))
        assertEquals("derived.half", invalid.field)
        assertIs<TemplateLoadResult.Loaded>(TemplateLoader.load(template.replace("W / 2", "W\\n/ 2")))
    }

    @Test
    fun rejectsAmbiguousAllowanceIdentifiersInJoinConditions() {
        val options = """
            "joins": {"centre": {"worn": "join.centre", "split": {"fold": "panel"}, "requires": "SIDE >= 1"}},
        """.trimIndent()
        val source = template.replace("\"pieces\":", "$options\n\"pieces\":")
            .replace("\"derived\": {", "\"derived\": {\"SIDE\": 1,")
        val result = assertIs<TemplateLoadResult.Invalid>(TemplateLoader.load(source))
        assertEquals("joins.centre.requires", result.field)
    }
}
