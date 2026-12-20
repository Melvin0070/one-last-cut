package com.onelastcut.core.drafting

import com.onelastcut.core.model.AllowanceClass
import com.onelastcut.core.model.Axis
import com.onelastcut.core.model.CurveMode
import com.onelastcut.core.model.DraftResult
import com.onelastcut.core.model.EdgeAllowances
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.OrderOptions
import com.onelastcut.core.model.Piece
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.Turn
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * T-307. Shared outline rows come from architecture 05 §5.1 (spec examples, not physical measurements). Princess
 * rows come from R4 set D (S4): apex A at (AD/2 - 1/2, SA + 1/2), back dart 4 1/2 from the fold, 1 wide, 4 long,
 * front waist dart intake from B - W, princess seams at 1/4. SA and AD are example inputs, not references.
 */
class PrincessDraftTest {
    @Test
    fun smallReference() = checkReference(REFERENCE[0])

    @Test
    fun mediumReference() = checkReference(REFERENCE[1])

    @Test
    fun largeReference() = checkReference(REFERENCE[2])

    @Test
    fun frontSidePanelsAreAMirroredPairWithTheSameSeams() {
        val pieces = draft(REFERENCE[1].order()).associateBy { it.id.value }
        val left = pieces.getValue("front_side")
        val right = pieces.getValue("front_side_r")
        assertEquals(left.id, right.mirrorOf)
        assertEquals(left.cutLine.vertices.width(), right.cutLine.vertices.width(), 0.001)
        assertEquals(left.cutLine.vertices.height(), right.cutLine.vertices.height(), 0.001)
        assertEquals(left.point("A").y, right.point("A").y)
    }

    @Test
    fun centreAndSidePanelsShareTheLAMSeamLine() {
        val pieces = draft(REFERENCE[1].order()).associateBy { it.id.value }
        val centre = pieces.getValue("front_centre")
        val side = pieces.getValue("front_side")
        for (id in listOf("L", "A", "M")) assertEquals(centre.point(id), side.point(id), id)
        // Seam widths of the two panels add up to the plain front's B/4 + 1/2 chest line.
        val row = REFERENCE[1]
        near(row, "centre to side chest", side.point("CP").x.value, row.bust / 4 + 0.5)
        near(row, "centre panel seam width", centre.point("A").x.value, row.apexDistance / 2 - 0.5)
    }

    @Test
    fun apexAndBackDartFollowSourceD() {
        for (row in REFERENCE) {
            val pieces = draft(row.order()).associateBy { it.id.value }
            val apex = pieces.getValue("front_centre").point("A")
            near(row, "apex across (A-B)", apex.x.value, row.apexDistance / 2 - 0.5)
            near(row, "apex down (A-C)", apex.y.value, row.shoulderToApex + 0.5)
        }
    }

    @Test
    fun waistDartIntakeBandsFromBustMinusWaist() {
        // D: under 4 gives 1, over 4 gives 2, over 6 gives 3. Bands as adopted in architecture 05 §3.2.
        fun intake(bust: Double, waist: Double): Double {
            val order = REFERENCE[1].order()
            val pieces = draft(
                order.copy(
                    measurements =
                    order.measurements + mapOf("B" to inch(bust), "W" to inch(waist)),
                ),
            )
            val centre = pieces.single { it.id.value == "front_centre" }
            return (centre.point("dart_0_r").x.value - centre.point("dart_0_l").x.value) / 25.4
        }
        assertEquals(1.0, intake(36.0, 33.0), 1e-3)
        assertEquals(1.0, intake(36.0, 32.0), 1e-3)
        assertEquals(2.0, intake(36.0, 31.0), 1e-3)
        assertEquals(2.0, intake(36.0, 30.0), 1e-3)
        assertEquals(3.0, intake(36.0, 29.0), 1e-3)
    }

    @Test
    fun backDartSitsFourAndAHalfFromTheFold() {
        val back = draft(REFERENCE[1].order()).single { it.id.value == "back" }
        val left = back.point("dart_0_l").x.value
        val right = back.point("dart_0_r").x.value
        near(REFERENCE[1], "back dart centre", (left + right) / 2, 4.5)
        near(REFERENCE[1], "back dart width", right - left, 1.0)
        near(REFERENCE[1], "back dart length", back.point("dart_0_l").y.value - back.point("dart_0_apex").y.value, 4.0)
    }

    @Test
    fun princessSeamsCarryTheJoinAllowance() {
        val row = REFERENCE[1]
        val plain = draft(row.order()).associateBy { it.id.value }
        val wider = draft(row.order(join = 0.5)).associateBy { it.id.value }
        // A wider princess seam allowance adds cloth to both panels and leaves the back unchanged.
        for (id in listOf("front_centre", "front_side")) {
            val grow = wider.getValue(id).cutLine.vertices.winding() - plain.getValue(id).cutLine.vertices.winding()
            assertTrue(grow > 0.0, "$id cut did not grow")
        }
        assertEquals(plain.getValue("back").cutLine, wider.getValue("back").cutLine)
    }

    @Test
    fun optionalPlacketsUseS4CutDimensions() {
        for (row in REFERENCE) {
            val order = row.order()
            val selected = mapOf("placket_hook" to 1.5, "placket_bar" to 2.5)
            val pieces = draft(order.copy(options = order.options.copy(optionalPieces = selected.keys)))
            for ((id, width) in selected) {
                val placket = pieces.single { it.id.value == id }
                assertEquals(inch(width).value, placket.cutLine.vertices.width(), 0.001, id)
                assertEquals(inch(row.length + 2.5).value, placket.cutLine.vertices.height(), 0.001, id)
                assertEquals(placket.seamLine, placket.cutLine)
                assertEquals(Axis.Y, placket.grain)
            }
        }
    }

    @Test
    fun missingApexMeasurementsAreFieldErrors() {
        val order = REFERENCE[1].order()
        val result = drafter().draft(order.copy(measurements = order.measurements - "SA" - "AD"))
        val fields = assertIs<DraftResult.Invalid>(result).errors.map { it.field }.toSet()
        assertTrue("SA" in fields && "AD" in fields, fields.toString())
    }

    @Test
    fun apexOutsideTheFrontIsRefused() {
        val order = REFERENCE[1].order()
        // M blouse length 14 gives a front of 15 1/2; an apex at 16 + 1/2 would fall below the hem.
        val belowHem = order.copy(measurements = order.measurements + ("SA" to inch(16.0)))
        val fields = assertIs<DraftResult.Invalid>(drafter().draft(belowHem)).errors.map { it.field }
        assertTrue("SA" in fields, fields.toString())
    }

    private fun checkReference(row: Reference) {
        val pieces = draft(row.order()).associateBy { it.id.value }
        assertEquals(setOf("back", "front_centre", "front_side", "front_side_r", "sleeve", "sleeve_r"), pieces.keys)
        near(row, "back height", pieces.getValue("back").cutLine.vertices.height(), row.backHeight)
        near(row, "back width", pieces.getValue("back").cutLine.vertices.width(), row.bodyWidth)
        near(row, "front centre height", pieces.getValue("front_centre").cutLine.vertices.height(), row.frontHeight)
        near(row, "back armhole", pieces.getValue("back").point("CP").y.value, row.armhole)
        near(row, "sleeve height", pieces.getValue("sleeve").cutLine.vertices.height(), row.sleeveHeight)
        near(row, "sleeve cap", pieces.getValue("sleeve").point("UL").y.value, row.cap)
        // The two front panels' seam lines together span B/4 + 1/2, the plain front's chest line.
        near(
            row, "front seam span",
            pieces.getValue("front_side").seamLine.vertices.maxOf { it.x.value }, row.bust / 4 + 0.5,
        )
        for (piece in pieces.values) {
            assertEquals(Axis.Y, piece.grain)
            assertEquals(setOf(Turn.DEG_0, Turn.DEG_180), piece.turns)
            assertTrue(piece.seamLine.vertices.winding() > 0, "${piece.id} seam winding")
            assertTrue(piece.cutLine.vertices.winding() > 0, "${piece.id} cut winding")
        }
        for ((id, edge) in listOf("back" to "cb", "front_centre" to "cf")) {
            val piece = pieces.getValue(id)
            assertEquals(edge, piece.foldEdge?.edgeId)
            assertEquals(PieceId(id), piece.foldEdge?.pieceId)
            assertEquals(0.0, piece.cutLine.vertices.minOf { it.x.value })
        }
        assertEquals(null, pieces.getValue("front_side").foldEdge)
    }

    private fun draft(order: Order): List<Piece> {
        val result = drafter().draft(order)
        return assertIs<DraftResult.Drafted>(result, result.toString()).pieces
    }

    private fun template(): Template = assertIs<TemplateLoadResult.Loaded>(
        TemplateLoader.load(assertNotNull(javaClass.getResource("/templates/blouse.princess.v1.json")).readText()),
    ).template

    private fun drafter() = TemplateDrafter(template())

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
        assertTrue(
            abs(actualMm - expectedMm) <= 5.0,
            "${row.size} $dimension: $actualMm mm, expected $expectedMm ± 5 mm",
        )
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
        val sleeveHeight: Double,
        val armhole: Double,
        val cap: Double,
        val shoulderToApex: Double,
        val apexDistance: Double,
    ) {
        fun order(join: Double = 0.25): Order = Order(
            "blouse.princess",
            mapOf(
                "B" to bust, "W" to waist, "SH" to shoulder, "BL" to length, "SL" to sleeve, "SG" to round,
                "FND" to 7.0, "BND" to 5.5, "SA" to shoulderToApex, "AD" to apexDistance,
            ).mapValues { inch(it.value) },
            OrderOptions(
                inch(sleeve), emptyList(), emptySet(), emptySet(), setOf(FoldScheme.LENGTHWISE),
                false, CurveMode.ENVELOPE, emptySet(), emptyList(),
            ),
            EdgeAllowances(
                mapOf(
                    AllowanceClass.SIDE to inch(1.5), AllowanceClass.HEM to inch(1.5),
                    AllowanceClass.SHOULDER to inch(0.5), AllowanceClass.ARMHOLE to inch(0.5),
                    AllowanceClass.NECK to inch(0.25), AllowanceClass.JOIN to inch(join),
                ),
            ),
            emptySet(),
        )
    }

    private companion object {
        fun inch(value: Double) = Mm(value * 25.4)

        // §5.1 rows (S, M, L). SA and AD are example inputs chosen inside the template's ranges.
        val REFERENCE = listOf(
            Reference("S", 32.0, 26.0, 13.0, 13.5, 7.0, 10.0, 10.0, 15.5, 17.0, 9.0, 35.0 / 6, 3.5, 9.0, 6.5),
            Reference("M", 36.0, 30.0, 14.0, 14.0, 8.0, 11.0, 11.0, 16.0, 17.5, 10.0, 6.5, 4.0, 10.0, 7.0),
            Reference("L", 40.0, 34.0, 15.0, 14.5, 8.5, 12.5, 12.0, 16.5, 18.0, 10.5, 43.0 / 6, 4.5, 10.5, 7.5),
        )
    }
}
