package com.onelastcut.core.drafting

import com.onelastcut.core.model.BorderChoice
import com.onelastcut.core.model.AllowanceClass
import com.onelastcut.core.model.Axis
import com.onelastcut.core.model.CaptureMode
import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.CurveMode
import com.onelastcut.core.model.DraftPoint
import com.onelastcut.core.model.DraftResult
import com.onelastcut.core.model.EdgeAllowances
import com.onelastcut.core.model.Flaw
import com.onelastcut.core.model.FlawId
import com.onelastcut.core.model.FlawSource
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.Layout
import com.onelastcut.core.model.MarkingStep
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.OrderOptions
import com.onelastcut.core.model.Piece
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.Placement
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Polygon
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Reference
import com.onelastcut.core.model.Rigid2D
import com.onelastcut.core.model.StepKind
import com.onelastcut.core.model.TapeUnit
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.UncertainPolygon
import com.onelastcut.core.model.VecMm
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Synthetic geometry in eighths of an inch. Nothing here is a field measurement. */
class FlatGuidanceBuilderTest {
    private val id = PieceId("test_strip")
    private val edges = listOf("top", "right", "bottom", "left")
    private val seam = rect(1, 2, 6, 20)
    private val piece = Piece(
        id, "piece.strip", seam, rect(0, 0, 8, 24), null, null, Axis.Y, Turn.entries.toSet(), emptySet(), null,
        seam.vertices.mapIndexed { i, at -> DraftPoint("p$i", at, setOf(edges[(i + 3) % 4], edges[i]), "mark.corner") },
    )

    // The table frame is offset from the cloth frame, so the builder must apply tableToCloth itself.
    private val cloth = ClothRecord(
        UncertainPolygon(shift(rect(0, 0, 180, 120)).vertices, List(4) { Mm(0.0) }),
        emptyList(), emptyList(), emptyList(), PrintRepeat.None, Axis.X, false,
        Rigid2D(0.0, VecMm(Mm(-10.0), Mm(-20.0))), CaptureMode.MANUAL, 0, false,
    )
    private val layout = Layout(listOf(Placement(id, Turn.DEG_0, false, pt(40, 58), 1)), emptyList(), null)
    private val builder = FlatGuidanceBuilder(baseGuard = Um(10_000), pieceGap = Um(5_000), grid = Um(25))

    @Test
    fun `a verified flat layout yields tape steps that replay the cut on paper`() {
        val plan = assertIs<GuidanceResult.Ready>(builder.build(cloth, layout, listOf(piece))).plan
        assertEquals(plan, builder.marking(cloth, layout, listOf(piece)))
        val steps = plan.steps
        assertEquals(StepKind.REFERENCE, steps.first().kind)
        assertEquals(StepKind.CUT, steps.last().kind)
        assertTrue(steps.flatMap { it.distances }.all { it.unit == TapeUnit.EIGHTH_INCH })
        val anchor = steps.single { it.kind == StepKind.ANCHOR }
        assertEquals(listOf(Reference.Border, Reference.Selvedge), anchor.from)
        assertEquals(listOf(40, 50), anchor.distances.map { it.count })
        // Paper replay: anchor plus each seam offset lands on the seam the solver placed, exactly.
        val replayed = steps.filter { it.kind == StepKind.POINT }.map {
            pt(40 + it.distances[0].count.toLong(), 50 + it.distances[1].count.toLong())
        }
        assertEquals(listOf(pt(42, 52), pt(42, 57), pt(60, 57), pt(60, 52)).toSet(), replayed.toSet())
    }

    @Test
    fun `size M patti marks replay rigidly but a complete blouse gives no partial plan`() {
        for (mode in CurveMode.entries) {
            val drafter = TemplateDrafter.bundledPlainDartedBlouse()
            val pieces = assertIs<DraftResult.Drafted>(drafter.draft(blouseOrder(mode))).pieces
            val patti = pieces.filter { it.name == "patti" }
            assertEquals(4, patti.size)
            val poses = patti.mapIndexed { i, strip ->
                val at = pt(10, 40 + 24L * i)
                Placement(strip.id, Turn.DEG_0, false, at.shifted(1000, -1200), 1)
            }
            val strips = layout.copy(placements = poses)
            val steps = assertIs<GuidanceResult.Ready>(builder.build(cloth, strips, patti)).plan.steps
            assertEquals(patti.map { it.id }, steps.takeLast(4).map { it.pieceId })
            assertTrue(steps.takeLast(4).all { it.kind == StepKind.CUT })
            assertTrue(steps.dropLast(4).none { it.kind == StepKind.CUT })
            for ((i, strip) in patti.withIndex()) {
                val marks = steps.filter { it.pieceId == strip.id }
                val across = 40 + 24L * i
                val anchor = marks.single { it.kind == StepKind.ANCHOR }.readFrom(pt(0, 0))
                // Architecture 05 §5.1 size M: patti has no allowance, 2½ in wide and W/4 + 1 = 8½ in long.
                assertEquals(pt(10, across - 20), anchor)
                assertEquals(
                    listOf(pt(10, across - 20), pt(78, across - 20), pt(78, across), pt(10, across)),
                    marks.filter { it.kind == StepKind.POINT }.map { it.readFrom(anchor) },
                )
                val allowances = marks.filter { it.kind == StepKind.ALLOWANCE }
                assertEquals(List(4) { 0 }, allowances.map { it.distances.single().count })
            }
            assertEquals(GuidanceResult.Refused(GuidanceRefusal.GEOMETRY), builder.build(cloth, strips, patti.drop(1)))
            val bodiesAndSleeves = (pieces - patti.toSet()).map {
                Placement(it.id, Turn.DEG_0, false, pt(90, 50), 1)
            }
            val blouse = strips.copy(placements = poses + bodiesAndSleeves)
            assertEquals(GuidanceResult.Refused(GuidanceRefusal.UNSUPPORTED), builder.build(cloth, blouse, pieces))
            assertTrue(builder.marking(cloth, blouse, pieces).steps.isEmpty())
        }
    }

    @Test
    fun `nearest eighth replay refuses a diagonal shift greater than two millimetres`() {
        val offTape = layout.copy(placements = layout.placements.map { it.copy(at = it.at.shifted(1500, 1500)) })
        assertEquals(GuidanceResult.Refused(GuidanceRefusal.OFF_TAPE), builder.build(cloth, offTape, listOf(piece)))
    }

    @Test
    fun `safe original refuses when snap loses exact flaw clearance`() {
        val shifted = layout.copy(placements = layout.placements.map { it.copy(at = it.at.shifted(1, 0)) })
        // Table x of cut's original left edge minus 10 mm. Snapping reduces the gap by 1 µm.
        val right = 40 * EIGHTH_MM + 0.001
        val flaw = Polygon(
            listOf(right - 5 to 185.0, right to 185.0, right to 190.0, right - 5 to 190.0)
                .map { (x, y) -> PointMm(Mm(x), Mm(y)) },
        )
        assertIs<GuidanceResult.Ready>(builder.build(cloth, shifted, listOf(piece)))
        val flawed = cloth.copy(flaws = listOf(Flaw(FlawId("snap"), flaw, null, FlawSource.TAILOR)))
        assertEquals(
            GuidanceResult.Refused(GuidanceRefusal.NOT_VERIFIED),
            builder.build(flawed, shifted, listOf(piece)),
        )
    }

    @Test
    fun `a hole can block a tape path without blocking the cut`() {
        val hole = UncertainPolygon(shift(rect(10, 10, 12, 12)).vertices, List(4) { Mm(0.0) })
        assertEquals(
            GuidanceResult.Refused(GuidanceRefusal.REFERENCES),
            builder.build(cloth.copy(holes = listOf(hole)), layout, listOf(piece)),
        )
    }

    @Test
    fun `one-way cloth refuses a reversed piece`() {
        val reversed = layout.copy(placements = listOf(Placement(id, Turn.DEG_180, false, pt(64, 50), 1)))
        assertIs<GuidanceResult.Ready>(builder.build(cloth, reversed, listOf(piece)))
        assertEquals(
            GuidanceResult.Refused(GuidanceRefusal.NOT_VERIFIED),
            builder.build(cloth.copy(oneWay = true), reversed, listOf(piece)),
        )
    }

    @Test
    fun `an unsafe or unverifiable layout gives no steps`() {
        val flawed = cloth.copy(
            flaws = listOf(Flaw(FlawId("f1"), shift(rect(50, 52, 54, 56)), null, FlawSource.TAILOR)),
        )
        assertEquals(GuidanceResult.Refused(GuidanceRefusal.NOT_VERIFIED), builder.build(flawed, layout, listOf(piece)))
        assertTrue(builder.marking(flawed, layout, listOf(piece)).steps.isEmpty())

        val offCloth = Layout(listOf(Placement(id, Turn.DEG_0, false, pt(178, 58), 1)), emptyList(), null)
        assertEquals(
            GuidanceResult.Refused(GuidanceRefusal.NOT_VERIFIED),
            builder.build(cloth, offCloth, listOf(piece)),
        )
    }

    @Test
    fun `unsupported cloth is refused rather than guessed`() {
        assertEquals(
            GuidanceResult.Refused(GuidanceRefusal.UNSUPPORTED),
            builder.build(cloth.copy(partial = true), layout, listOf(piece)),
        )
        assertEquals(
            GuidanceResult.Refused(GuidanceRefusal.CLOTH),
            builder.build(cloth.copy(tableToCloth = null), layout, listOf(piece)),
        )
        assertEquals(
            GuidanceResult.Refused(GuidanceRefusal.CLOTH),
            builder.build(cloth.copy(tableToCloth = Rigid2D(10.0, VecMm(Mm(0.0), Mm(0.0)))), layout, listOf(piece)),
        )
    }

    @Test
    fun `non-corner draft points are refused, not marked as rectangles`() {
        val curved = piece.copy(draftPoints = piece.draftPoints.map { it.copy(textKey = "mark.curve_point") })
        assertIs<GuidanceResult.Refused>(builder.build(cloth, layout, listOf(curved)))
    }

    private fun blouseOrder(mode: CurveMode): Order {
        fun inch(value: Double) = Mm(value * 25.4)
        return Order(
            "blouse.plain_darted",
            mapOf("B" to 36.0, "W" to 30.0, "SH" to 14.0, "BL" to 14.0, "SG" to 11.0, "FND" to 7.0, "BND" to 5.5)
                .mapValues { inch(it.value) },
            OrderOptions(
                inch(8.0), emptyList(), setOf(BorderChoice("patti")), emptySet(), setOf(FoldScheme.FLAT),
                false, mode, emptySet(), emptyList(),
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
}

private const val EIGHTH_MM = 3.175

private fun pt(x: Long, y: Long) = PointUm(Um(x * 3175), Um(y * 3175))

private fun PointUm.shifted(dx: Long, dy: Long) = PointUm(Um(x.value + dx), Um(y.value + dy))

private fun MarkingStep.readFrom(origin: PointUm): PointUm {
    assertEquals(2, distances.size)
    val (along, across) = distances.map {
        assertEquals(TapeUnit.EIGHTH_INCH, it.unit)
        it.count.toLong() * 3175
    }
    return origin.shifted(along, across)
}

private fun rect(x0: Long, y0: Long, x1: Long, y1: Long) = Polygon(
    listOf(x0 to y0, x1 to y0, x1 to y1, x0 to y1).map { (x, y) -> PointMm(Mm(x * EIGHTH_MM), Mm(y * EIGHTH_MM)) },
)

private fun shift(p: Polygon) = Polygon(p.vertices.map { PointMm(Mm(it.x.value + 10.0), Mm(it.y.value + 20.0)) })
