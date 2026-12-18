package com.onelastcut.core.drafting

import com.onelastcut.core.model.AllowanceClass
import com.onelastcut.core.model.Axis
import com.onelastcut.core.model.BorderChoice
import com.onelastcut.core.model.CurveMode
import com.onelastcut.core.model.DraftResult
import com.onelastcut.core.model.EdgeAllowances
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.OrderOptions
import com.onelastcut.core.model.Piece
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.Turn
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BlouseDraftTest {
    @Test
    fun referenceTableUsesIndependentExplicitValues() {
        for (row in REFERENCE) {
            val pieces = draft(row.order()).associateBy { it.id.value }
            assertEquals(setOf("back", "front", "sleeve", "sleeve_r"), pieces.keys)
            for ((id, width, height) in listOf(
                Triple("back", row.bodyWidth, row.backHeight),
                Triple("front", row.bodyWidth, row.frontHeight),
                Triple("sleeve", row.sleeveWidth, row.sleeveHeight),
                Triple("sleeve_r", row.sleeveWidth, row.sleeveHeight),
            )) {
                val vertices = pieces.getValue(id).cutLine.vertices
                near(row, "$id width", vertices.width(), width)
                near(row, "$id height", vertices.height(), height)
            }
            near(row, "back armhole", pieces.getValue("back").point("CP").y.value, row.armhole)
            near(row, "sleeve cap", pieces.getValue("sleeve").point("UL").y.value, row.cap)
            for (piece in pieces.values) {
                assertEquals(Axis.Y, piece.grain)
                assertEquals(setOf(Turn.DEG_0, Turn.DEG_180), piece.turns)
                assertTrue(piece.seamLine.vertices.winding() > 0, "${piece.id} seam winding")
                assertTrue(piece.cutLine.vertices.winding() > 0, "${piece.id} cut winding")
            }
            for ((id, edge) in listOf("back" to "cb", "front" to "cf")) {
                val piece = pieces.getValue(id)
                assertEquals(edge, piece.foldEdge?.edgeId)
                assertEquals(piece.id, piece.foldEdge?.pieceId)
                assertEquals(0.0, piece.cutLine.vertices.minOf { it.x.value })
                assertEquals(2, piece.draftPoints.count { edge in it.edges && it.at.x == Mm(0.0) })
            }
            val left = pieces.getValue("sleeve")
            val right = pieces.getValue("sleeve_r")
            assertEquals(left.id, right.mirrorOf)
            near(row, "mirrored underarm point", left.point("UL").x.value + right.point("UL").x.value,
                left.seamLine.vertices.width() / 25.4)
            assertEquals(left.point("UL").y, right.point("UL").y)
        }
    }

    @Test
    fun sleeveAndBorderVariantsAndOptionalPattiChangeOnlyRelevantPieces() {
        val order = REFERENCE[1].order()
        val original = draft(order).associateBy { it.id }
        val changed = draft(order.copy(options = order.options.copy(
            sleeveLength = inch(7.0),
            borderEdges = setOf(BorderChoice("sleeve_hem")),
            optionalPieces = setOf("patti"),
        )))
        val patti = changed.filterNot { it.id in original }
        assertEquals(4, patti.size)
        assertEquals(4, patti.map { it.id }.toSet().size)
        for (piece in patti) {
            assertEquals(63.5, piece.cutLine.vertices.width(), 0.001)
            assertEquals(215.9, piece.cutLine.vertices.height(), 0.001)
        }
        for (piece in changed.filter { it.id in original }) {
            val old = original.getValue(piece.id)
            if (piece.id.value in setOf("sleeve", "sleeve_r")) {
                assertEquals(Turn.entries.toSet(), piece.turns)
                assertTrue(piece.borderEdges.any { it.pieceId == piece.id && it.edgeId == "hem" })
                assertEquals(25.4, old.seamLine.vertices.height() - piece.seamLine.vertices.height(), 0.001)
                assertTrue(old.seamLine.vertices != piece.seamLine.vertices)
            } else {
                assertEquals(old, piece)
            }
        }
    }

    @Test
    fun invalidInputsAreReportedByFieldRatherThanDrafted() {
        val order = REFERENCE[1].order()
        val missing = order.copy(measurements = order.measurements - "B" + ("W" to Mm(Double.NaN)))
        assertTrue(invalid(missing).containsAll(setOf("B", "W")))
        assertTrue("SL" in invalid(order.copy(options = order.options.copy(sleeveLength = inch(3.0)))))
        assertTrue("optionalPieces" in invalid(order.copy(options = order.options.copy(optionalPieces = setOf("binding")))))
        assertTrue("templateId" in invalid(order.copy(templateId = "unknown")))
    }

    private fun draft(order: Order): List<Piece> = assertIs<DraftResult.Drafted>(drafter().draft(order)).pieces

    private fun invalid(order: Order): Set<String> =
        assertIs<DraftResult.Invalid>(drafter().draft(order)).errors.map { it.field }.toSet()

    private fun drafter(): com.onelastcut.core.model.Drafter {
        val entry = assertNotNull(javaClass.getResource("/templates/blouse.plain_darted.v1.json"))
        val template = assertIs<TemplateLoadResult.Loaded>(TemplateLoader.load(entry.readText())).template
        val type = Class.forName("com.onelastcut.core.drafting.TemplateDrafter")
        return assertIs<com.onelastcut.core.model.Drafter>(type.getConstructor(Template::class.java).newInstance(template))
    }

    private fun Piece.point(id: String): PointMm = draftPoints.single { it.id == id }.at

    private fun List<PointMm>.width(): Double = maxOf { it.x.value } - minOf { it.x.value }

    private fun List<PointMm>.height(): Double = maxOf { it.y.value } - minOf { it.y.value }

    private fun List<PointMm>.winding(): Double = indices.sumOf { index ->
        val a = this[index]
        val b = this[(index + 1) % size]
        a.x.value * b.y.value - a.y.value * b.x.value
    }

    private fun near(row: Reference, dimension: String, actualMm: Double, expectedInches: Double) {
        val expectedMm = inch(expectedInches).value
        assertTrue(abs(actualMm - expectedMm) <= 5.0, "${row.size} $dimension: $actualMm mm, expected $expectedMm ± 5 mm")
    }

    private data class Reference(
        val size: String,
        val bust: Double,
        val waist: Double,
        val shoulder: Double,
        val length: Double,
        val sleeve: Double,
        val round: Double,
        val bodyWidth: Double,
        val backHeight: Double,
        val frontHeight: Double,
        val sleeveWidth: Double,
        val sleeveHeight: Double,
        val armhole: Double,
        val cap: Double,
    ) {
        fun order(): Order = Order(
            "blouse.plain_darted",
            mapOf("B" to bust, "W" to waist, "SH" to shoulder, "BL" to length,
                "SL" to sleeve, "SG" to round, "FND" to 7.0, "BND" to 5.5).mapValues { inch(it.value) },
            OrderOptions(inch(sleeve), emptyList(), emptySet(), emptySet(), setOf(FoldScheme.LENGTHWISE),
                false, CurveMode.ENVELOPE, emptySet(), emptyList()),
            EdgeAllowances(mapOf(AllowanceClass.SIDE to inch(1.5), AllowanceClass.HEM to inch(1.5),
                AllowanceClass.SHOULDER to inch(0.5), AllowanceClass.ARMHOLE to inch(0.5),
                AllowanceClass.NECK to inch(0.25))),
            emptySet(),
        )
    }

    private companion object {
        fun inch(value: Double) = Mm(value * 25.4)

        // Architecture 05 §5.1, corrected rows. These are spec examples, not physical measurements.
        // Apply the ticket's 5 mm target even to sleeve width, which §5.1 currently marks warning-only.
        val REFERENCE = listOf(
            Reference("S", 32.0, 26.0, 13.0, 13.5, 7.0, 10.0, 10.0, 15.5, 17.0, 15.7, 9.0, 5.83, 3.5),
            Reference("M", 36.0, 30.0, 14.0, 14.0, 8.0, 11.0, 11.0, 16.0, 17.5, 17.0, 10.0, 6.5, 4.0),
            Reference("L", 40.0, 34.0, 15.0, 14.5, 8.5, 12.5, 12.0, 16.5, 18.0, 18.3, 10.5, 7.17, 4.5),
        )
    }
}
