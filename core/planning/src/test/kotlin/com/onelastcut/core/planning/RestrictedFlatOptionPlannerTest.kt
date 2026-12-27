package com.onelastcut.core.planning

import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.coversWithClearance
import com.onelastcut.core.model.AllowanceClass
import com.onelastcut.core.model.Axis
import com.onelastcut.core.model.BorderBand
import com.onelastcut.core.model.BorderChoice
import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.CaptureMode
import com.onelastcut.core.model.ClothEdgeId
import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.CurveMode
import com.onelastcut.core.model.EdgeAllowances
import com.onelastcut.core.model.Flaw
import com.onelastcut.core.model.FlawId
import com.onelastcut.core.model.FlawSource
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.JoinId
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Nudge
import com.onelastcut.core.model.OptionBoard
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.OrderOptions
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Polygon
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.RepeatSource
import com.onelastcut.core.model.Rigid2D
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.UncertainPolygon
import com.onelastcut.core.model.VecMm
import com.onelastcut.core.model.Verdict
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.single
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking

class RestrictedFlatOptionPlannerTest {
    private val planner = RestrictedFlatOptionPlanner(template(), Um(5_000), Um(3_000))
    private val guard = Mm(2.0)
    private val frame = Rigid2D(90.0, VecMm(Mm(130.0), Mm(-20.0)))
    private val cloth = ClothRecord(
        ring(20.0, 30.0, 100.0, 130.0), emptyList(), emptyList(), emptyList(), PrintRepeat.None,
        Axis.X, true, frame, CaptureMode.MANUAL, 0, false,
    )
    private val order = Order(
        "straight.v1", emptyMap(),
        OrderOptions(
            Mm(50.8), listOf(Mm(25.4)), emptySet(), emptySet(), setOf(FoldScheme.FLAT), false,
            CurveMode.ENVELOPE, emptySet(), emptyList(),
        ),
        EdgeAllowances(mapOf(AllowanceClass.SIDE to Mm(2.0))), emptySet(),
    )

    @Test
    fun `confirmed rotated cloth and actual sleeve redraft stream verified flat witnesses`() = runBlocking<Unit> {
        val updates = planner.board(cloth, order, guard).toList()
        assertEquals(2, updates.size)
        val baseline = assertIs<Verdict.Fits>(updates.first().asOrdered)
        assertIs<Verdict.Unresolved>(updates.first().variants.single().verdict)
        val row = updates.last().variants.single()
        assertEquals(Um(25_400), row.variant.sleeveLength)
        assertEquals(null, row.variant.border)
        assertEquals(null, row.variant.join)
        val variant = assertIs<Verdict.Fits>(row.verdict)
        for (fit in listOf(baseline, variant)) {
            assertEquals(Proof.SAFE_LAYOUT, fit.basis.proof)
            assertEquals(FoldScheme.FLAT, fit.scheme)
            assertEquals(Um(5_000), fit.basis.guard)
            assertEquals(Um(3_000), fit.basis.pieceGap)
            val pose = fit.layout.placements.single()
            assertEquals(Turn.DEG_0, pose.turn)
            assertEquals(PieceId("sleeve"), pose.pieceId)
            assertEquals(1, pose.layers)
        }
        assertTrue(updates.all { it.relaxations.isEmpty() })
    }

    @Test
    fun `a shorter accepted sleeve can fit where the original has no verified witness`() = runBlocking<Unit> {
        val short = cloth.copy(
            outline = ring(20.0, 85.0, 100.0, 130.0),
        )
        val updates = planner.board(short, order, guard).toList()
        assertIs<Verdict.Unresolved>(updates.last().asOrdered)
        assertIs<Verdict.Fits>(updates.last().variants.single().verdict)
    }

    @Test
    fun `quarter turn preserves edge indexing and rounds safety margins upwards`() {
        val stock = assertIs<RestrictedFlatStock.Ready>(
            prepareRestrictedFlatStock(cloth, Um(2_001), Um(5_000), Um(3_000)),
        )
        assertEquals(
            listOf(100_000L to 0L, 100_000L to 80_000L, 0L to 80_000L, 0L to 0L)
                .map { PointUm(Um(it.first), Um(it.second)) },
            stock.problem.cloth.vertices,
        )
        assertEquals(listOf(2_001L, 3_001L, 4_001L, 5_001L).map(::Um), stock.problem.edgeGuard)
        assertEquals(Um(2_001), Mm(2.0001).restrictedMarginUm())
        assertEquals(null, Mm(2.0001).restrictedExactUm())
    }

    @Test
    fun `a slanted stain at the ten millimetre guard of an unmeasured phone is not refused`() {
        val stain = Polygon(
            listOf(55.0 to 70.0, 60.0 to 75.0, 55.0 to 80.0, 50.0 to 75.0).map { (x, y) -> PointMm(Mm(x), Mm(y)) },
        )
        val stained = cloth.copy(flaws = listOf(Flaw(FlawId("stain"), stain, null, FlawSource.TAILOR)))
        val stock = assertIs<RestrictedFlatStock.Ready>(
            prepareRestrictedFlatStock(stained, Um(10_000), Um(5_000), Um(3_000)),
        )
        val grown = PolygonRegionUm(stock.problem.flaws.single())
        assertTrue(grown.coversWithClearance(stock.rawFlaws.single(), Um(10_000)))
    }

    @Test
    fun `unconfirmed ambiguous or unsupported cloth constraints never yield a fit`() = runBlocking<Unit> {
        val band = BorderBand(ClothEdgeId("selvedge"), Polygon(cloth.outline.vertices), Mm(5.0), true)
        val cases = listOf(
            cloth.copy(tableToCloth = null), cloth.copy(partial = true), cloth.copy(grainAxis = Axis.Y),
            cloth.copy(tableToCloth = frame.copy(reflected = true)),
            cloth.copy(tableToCloth = frame.copy(rotationDeg = 89.999)),
            cloth.copy(tableToCloth = frame.copy(translation = VecMm(Mm(131.0), Mm(-20.0)))),
            cloth.copy(borders = listOf(band)), cloth.copy(borders = listOf(band.copy(confirmed = false))),
            cloth.copy(repeat = PrintRepeat.Irregular),
            cloth.copy(
                repeat = PrintRepeat.Regular(
                    VecMm(Mm(5.0), Mm(0.0)), null, VecMm(Mm(0.0), Mm(0.0)), 1.0, RepeatSource.TAILOR,
                ),
            ),
            cloth.copy(outline = cloth.outline.copy(uncertainty = listOf(Mm(0.0)))),
            cloth.copy(outline = cloth.outline.copy(uncertainty = List(4) { Mm(-1.0) })),
        )
        for (input in cases) assertUnresolved(planner.board(input, order, guard).single())
        assertUnresolved(planner.board(cloth, order, Mm(Double.NaN)).single())
        assertUnresolved(planner.board(cloth, order, Mm(0.0)).single())
    }

    @Test
    fun `hole uncertainty and guarded flaws are never erased to create a fit`() = runBlocking<Unit> {
        val noAlternatives = order.copy(options = order.options.copy(acceptableSleeveLengths = emptyList()))
        val hole = ring(26.0, 36.0, 94.0, 124.0)
        assertUnresolved(planner.board(cloth.copy(holes = listOf(hole)), noAlternatives, guard).single())
        val flaw = Flaw(FlawId("stain"), Polygon(hole.vertices), null, FlawSource.TAILOR)
        assertUnresolved(planner.board(cloth.copy(flaws = listOf(flaw)), noAlternatives, guard).single())
    }

    @Test
    fun `a tailor nudge re-drafts the piece and the board re-runs on it`() = runBlocking<Unit> {
        fun nudged(vararg moves: Pair<String, Double>) = order.copy(
            options = order.options.copy(
                nudges = moves.map { (point, dx) -> Nudge(PieceId("sleeve"), point, VecMm(Mm(dx), Mm(0.0))) },
            ),
        )
        // An eighth of an inch wider still fits the 80 mm wide cloth.
        assertIs<Verdict.Fits>(planner.board(cloth, nudged("BR" to 3.175), guard).toList().first().asOrdered)
        // Three inches wider cannot sit inside 80 mm, so the re-run board must not keep the old fit.
        val wide = nudged("TR" to 76.2, "BR" to 76.2)
        val baseline = planner.board(cloth, wide, guard).toList().first().asOrdered
        assertTrue(baseline !is Verdict.Fits, baseline.toString())
    }

    @Test
    fun `unsupported order options and ambiguous cut provenance stay unresolved`() = runBlocking<Unit> {
        val opts = order.options
        val cases = listOf(
            order.copy(options = opts.copy(foldSchemes = setOf(FoldScheme.FLAT, FoldScheme.GATE))),
            order.copy(options = opts.copy(allowedJoins = setOf(JoinId("under_arm")))),
            order.copy(options = opts.copy(borderEdges = setOf(BorderChoice("sleeve_hem")))),
            order.copy(options = opts.copy(boxMode = true)), order.copy(done = setOf(PieceId("sleeve"))),
            order.copy(templateId = "unknown"), order.copy(allowances = EdgeAllowances(emptyMap())),
        )
        for (input in cases) assertUnresolved(planner.board(cloth, input, guard).single())
        for (extra in listOf("\"pair_of\": \"other\",", "\"match_group\": \"print\",")) {
            assertUnresolved(
                RestrictedFlatOptionPlanner(template(extra), Um(5_000), Um(3_000))
                    .board(cloth, order, guard).single(),
            )
        }
        val crossGrain = template().replace("\"warp\"", "\"weft\"")
        assertUnresolved(
            RestrictedFlatOptionPlanner(crossGrain, Um(5_000), Um(3_000))
                .board(cloth, order, guard).single(),
        )
        val noTurnZero = RestrictedFlatOptionPlanner(template().replace("[0, 180]", "[180]"), Um(5_000), Um(3_000))
        assertUnresolved(noTurnZero.board(cloth, order, guard).single())
        val outline = """
            "points": {"a": [0, 0], "b": [1, 0], "c": [1, "SL"], "d": [0, "SL"]},
            "edges": [
              {"id":"top", "from":"a", "to":"b", "class":"SIDE", "shape":{"concave":[1, 0.25]}},
              {"id":"right", "from":"b", "to":"c", "class":"SIDE", "shape":"line"},
              {"id":"bottom", "from":"c", "to":"d", "class":"SIDE", "shape":"line"},
              {"id":"left", "from":"d", "to":"a", "class":"SIDE", "shape":"line"}
            ]
        """.trimIndent()
        val curved = template().replace("\"rect\": {\"w\": \"1\", \"h\": \"SL\", \"class\": \"SIDE\"}", outline)
        assertUnresolved(RestrictedFlatOptionPlanner(curved, Um(5_000), Um(3_000)).board(cloth, order, guard).single())
        val folded = curved
            .replace("\"grain\":", "\"fold\":\"left\", \"grain\":")
            .replace("\"class\":\"SIDE\", \"shape\":{\"concave\":[1, 0.25]}", "\"class\":\"SIDE\", \"shape\":\"line\"")
            .replace("\"to\":\"a\", \"class\":\"SIDE\"", "\"to\":\"a\", \"class\":\"FOLD\"")
        assertUnresolved(RestrictedFlatOptionPlanner(folded, Um(5_000), Um(3_000)).board(cloth, order, guard).single())
    }

    @Test
    fun `unsupported sleeve descriptor does not borrow baseline fit and unfinished solves stay unresolved`() =
        runBlocking<Unit> {
            val inert = RestrictedFlatOptionPlanner(
                template().replace("\"SL\", \"class\"", "\"2\", \"class\""),
                Um(5_000), Um(3_000),
            )
            val board = inert.board(cloth, order, guard).single()
            assertIs<Verdict.Fits>(board.asOrdered)
            assertIs<Verdict.Unresolved>(board.variants.single().verdict)
            val bounded = RestrictedFlatOptionPlanner(
                template(), Um(5_000), Um(3_000), PreparedFlatBoardBudget(1, Budget(1, 1), 1),
            )
            assertUnresolved(bounded.board(cloth, order, guard).toList().last())
            assertFailsWith<IllegalArgumentException> { RestrictedFlatOptionPlanner("{}", Um(5_000), Um(3_000)) }
        }

    private fun assertUnresolved(board: OptionBoard) {
        assertEquals(Proof.INCOMPLETE, assertIs<Verdict.Unresolved>(board.asOrdered).basis.proof)
        assertTrue(board.variants.all { it.verdict is Verdict.Unresolved })
        assertTrue(board.relaxations.isEmpty())
    }

    private fun ring(x: Double, y: Double, right: Double, bottom: Double) = UncertainPolygon(
        listOf(x to y, right to y, right to bottom, x to bottom).map { (a, b) -> PointMm(Mm(a), Mm(b)) },
        listOf(Mm(0.0), Mm(1.0), Mm(2.0), Mm(3.0)),
    )

    private fun template(extra: String = "") = """
        {
          "template": "straight.v1", "version": 1, "units": "inch",
          "measurements": {"SL": {"label": "sleeve", "range": [0.5, 4], "step": 0.5, "required": true}},
          "pieces": {"sleeve": {"name": "sleeve", $extra "grain": "warp", "turns": [0, 180],
                       "rect": {"w": "1", "h": "SL", "class": "SIDE"}}},
          "variants": {"sleeve_length": "from_order", "fold_schemes": ["flat"]}
        }
    """.trimIndent()
}
