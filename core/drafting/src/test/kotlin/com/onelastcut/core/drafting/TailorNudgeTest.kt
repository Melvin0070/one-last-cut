package com.onelastcut.core.drafting

import com.onelastcut.core.model.AllowanceClass
import com.onelastcut.core.model.CurveMode
import com.onelastcut.core.model.DraftResult
import com.onelastcut.core.model.EdgeAllowances
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Nudge
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.OrderOptions
import com.onelastcut.core.model.Piece
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.SpokenText
import com.onelastcut.core.model.VecMm
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** T-308 / US-305: a tailor moves one drafting point by tape steps and the piece is drafted again. */
class TailorNudgeTest {
    private val drafter = TemplateDrafter(
        (TemplateLoader.load(TEMPLATE) as TemplateLoadResult.Loaded).template,
    )

    @Test
    fun `a nudge moves the seam corner and the cut line follows`() {
        val before = piece(order())
        val after = piece(order(nudge("BR", 1.0, 0.5)))
        assertEquals(point(2.0, 4.0), before.seamLine.vertices[2])
        assertEquals(point(3.0, 4.5), after.seamLine.vertices[2])
        assertEquals(point(3.0, 4.5), after.draftPoints.single { it.id == "BR" }.at)
        assertNotEquals(before.cutLine, after.cutLine)
        // The other corners stay where the formula put them.
        assertEquals(before.seamLine.vertices.take(2), after.seamLine.vertices.take(2))
    }

    @Test
    fun `a move up to two inches drafts without a warning`() {
        val drafted = assertIs<DraftResult.Drafted>(drafter.draft(order(nudge("BR", 2.0, 0.0))))
        assertTrue(drafted.warnings.isEmpty(), drafted.warnings.toString())
    }

    @Test
    fun `a move over two inches still drafts but warns`() {
        val drafted = assertIs<DraftResult.Drafted>(drafter.draft(order(nudge("BR", 2.0, 0.125))))
        assertEquals(listOf("nudges.0"), drafted.warnings.map { it.field })
        assertEquals(SpokenText("draft.nudge.large"), drafted.warnings.single().message)
        // Diagonal distance counts, not each axis on its own.
        val diagonal = assertIs<DraftResult.Drafted>(drafter.draft(order(nudge("BR", 1.5, 1.5))))
        assertEquals(1, diagonal.warnings.size)
    }

    @Test
    fun `moves off the eighth inch step, unknown points and repeats are refused`() {
        val cases = mapOf(
            order(Nudge(PieceId("panel"), "BR", VecMm(Mm(1.0), Mm(0.0)))) to "draft.nudge.step",
            order(Nudge(PieceId("panel"), "XX", VecMm(Mm(3.175), Mm(0.0)))) to "draft.nudge.unknown_point",
            order(Nudge(PieceId("cape"), "BR", VecMm(Mm(3.175), Mm(0.0)))) to "draft.nudge.unknown_point",
            order(nudge("BR", 13.0, 0.0)) to "draft.nudge.step",
            order(Nudge(PieceId("panel"), "BR", VecMm(Mm(Double.NaN), Mm(0.0)))) to "draft.nudge.step",
            order(nudge("BR", 0.25, 0.0), nudge("BR", 0.5, 0.0)) to "draft.nudge.duplicate",
        )
        for ((input, key) in cases) {
            val invalid = assertIs<DraftResult.Invalid>(drafter.draft(input), input.options.nudges.toString())
            assertEquals(key, invalid.errors.last().message.textKey)
        }
    }

    @Test
    fun `a nudge that breaks the outline is refused, never silently dropped`() {
        // Pulling BR past BL folds the ring over itself.
        val invalid = assertIs<DraftResult.Invalid>(drafter.draft(order(nudge("BR", -3.0, 0.0))))
        assertEquals(listOf("panel"), invalid.errors.map { it.field })
    }

    @Test
    fun `nudged blouse front moves for every size`() {
        val blouse = TemplateDrafter.bundledPlainDartedBlouse()
        for (size in listOf(SIZE_S, SIZE_M, SIZE_L)) {
            val base = blouseOrder(size)
            val plain = assertIs<DraftResult.Drafted>(blouse.draft(base)).pieces.single { it.id.value == "front" }
            val corner = plain.draftPoints.single { it.id == "CP" }.at
            val moved = base.copy(
                options = base.options.copy(nudges = listOf(Nudge(PieceId("front"), "CP", VecMm(Mm(6.35), Mm(0.0))))),
            )
            val result = blouse.draft(moved)
            val after = assertIs<DraftResult.Drafted>(result, "$result").pieces.single { it.id.value == "front" }
            val at = after.draftPoints.single { it.id == "CP" }.at
            assertTrue(abs(at.x.value - corner.x.value - 6.35) < 1e-6, "${size.toList()} $at")
            // A waist point dropped below the level hem breaks the hem curve rule, so it is refused, not ignored.
            val tilted = base.copy(
                options = base.options.copy(nudges = listOf(Nudge(PieceId("front"), "WP", VecMm(Mm(0.0), Mm(6.35))))),
            )
            assertEquals(listOf("front"), assertIs<DraftResult.Invalid>(blouse.draft(tilted)).errors.map { it.field })
            assertNotEquals(plain.cutLine, after.cutLine)
        }
    }

    private fun piece(order: Order): Piece {
        val result = drafter.draft(order)
        return assertIs<DraftResult.Drafted>(result, result.toString()).pieces.single()
    }

    private fun nudge(point: String, dxIn: Double, dyIn: Double) =
        Nudge(PieceId("panel"), point, VecMm(Mm(dxIn * 25.4), Mm(dyIn * 25.4)))

    private fun point(x: Double, y: Double) = PointMm(Mm(x * 25_400 / 1000), Mm(y * 25_400 / 1000))

    private fun order(vararg nudges: Nudge) = Order(
        "nudge.v1", mapOf("L" to Mm(4 * 25.4)),
        OrderOptions(
            Mm(0.0), emptyList(), emptySet(), emptySet(), setOf(FoldScheme.FLAT), false,
            CurveMode.ENVELOPE, emptySet(), nudges.toList(),
        ),
        EdgeAllowances(mapOf(AllowanceClass.SIDE to Mm(12.7))), emptySet(),
    )

    private fun blouseOrder(size: DoubleArray): Order {
        val (bust, waist, shoulder, length, sleeve, round) = size.toList()
        fun inch(value: Double) = Mm(value * 25.4)
        return Order(
            "blouse.plain_darted",
            mapOf(
                "B" to bust, "W" to waist, "SH" to shoulder, "BL" to length,
                "SL" to sleeve, "SG" to round, "FND" to 7.0, "BND" to 5.5,
            ).mapValues { inch(it.value) },
            OrderOptions(
                inch(sleeve), emptyList(), emptySet(), emptySet(), setOf(FoldScheme.LENGTHWISE),
                false, CurveMode.ENVELOPE, emptySet(), emptyList(),
            ),
            EdgeAllowances(
                mapOf(
                    AllowanceClass.SIDE to inch(1.5), AllowanceClass.HEM to inch(1.5),
                    AllowanceClass.SHOULDER to inch(0.5), AllowanceClass.ARMHOLE to inch(0.5),
                    AllowanceClass.NECK to inch(0.25),
                ),
            ),
            emptySet(),
        )
    }

    private operator fun <T> List<T>.component6() = this[5]

    private companion object {
        val TEMPLATE = """
            {
              "template": "nudge.v1", "version": 1, "units": "inch",
              "measurements": {"L": {"label": "length", "range": [1, 10], "step": 0.5, "required": true}},
              "pieces": {"panel": {"name": "panel", "grain": "warp", "turns": [0, 180],
                           "rect": {"w": "2", "h": "L", "class": "SIDE"}}},
              "variants": {"fold_schemes": ["flat"]}
            }
        """.trimIndent()

        // The S, M and L reference rows used by BlouseDraftTest (architecture 05 section 5.1, spec examples).
        val SIZE_S = doubleArrayOf(32.0, 26.0, 13.0, 13.5, 7.0, 10.0)
        val SIZE_M = doubleArrayOf(36.0, 30.0, 14.0, 14.0, 8.0, 11.0)
        val SIZE_L = doubleArrayOf(40.0, 34.0, 15.0, 14.5, 8.5, 12.5)
    }
}
