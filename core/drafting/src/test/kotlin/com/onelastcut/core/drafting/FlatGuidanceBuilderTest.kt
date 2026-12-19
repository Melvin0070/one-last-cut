package com.onelastcut.core.drafting

import com.onelastcut.core.model.Axis
import com.onelastcut.core.model.CaptureMode
import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.DraftPoint
import com.onelastcut.core.model.Flaw
import com.onelastcut.core.model.FlawId
import com.onelastcut.core.model.FlawSource
import com.onelastcut.core.model.Layout
import com.onelastcut.core.model.Mm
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
    fun `an unsafe or unverifiable layout gives no steps`() {
        val flawed = cloth.copy(
            flaws = listOf(Flaw(FlawId("f1"), shift(rect(50, 52, 54, 56)), null, FlawSource.TAILOR)),
        )
        // A guard-grown flaw ring may be too complex to re-check exactly, which is also a refusal.
        assertIs<GuidanceResult.Refused>(builder.build(flawed, layout, listOf(piece)))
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
}

private const val EIGHTH_MM = 3.175

private fun pt(x: Long, y: Long) = PointUm(Um(x * 3175), Um(y * 3175))

private fun rect(x0: Long, y0: Long, x1: Long, y1: Long) = Polygon(
    listOf(x0 to y0, x1 to y0, x1 to y1, x0 to y1).map { (x, y) -> PointMm(Mm(x * EIGHTH_MM), Mm(y * EIGHTH_MM)) },
)

private fun shift(p: Polygon) = Polygon(p.vertices.map { PointMm(Mm(it.x.value + 10.0), Mm(it.y.value + 20.0)) })
