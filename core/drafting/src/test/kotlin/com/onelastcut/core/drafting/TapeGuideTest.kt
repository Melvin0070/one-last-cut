package com.onelastcut.core.drafting

import com.onelastcut.core.geometry.OffsetResult
import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.TransformResult
import com.onelastcut.core.geometry.TransformUm
import com.onelastcut.core.geometry.coversWithClearance
import com.onelastcut.core.geometry.isSeparatedFrom
import com.onelastcut.core.geometry.offset
import com.onelastcut.core.model.AllowanceClass
import com.onelastcut.core.model.CurveMode
import com.onelastcut.core.model.DraftResult
import com.onelastcut.core.model.EdgeAllowances
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.Layout
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.OrderOptions
import com.onelastcut.core.model.Placement
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.SearchBasis
import com.onelastcut.core.model.SolvePiece
import com.onelastcut.core.model.SpokenArg
import com.onelastcut.core.model.StepKind
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VecUm
import com.onelastcut.core.model.Verdict
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TapeGuideTest {
    private val drafter = TemplateDrafter.bundledPlainDartedBlouse()

    @Test
    fun `size M needs at most 75 steps and 20 marks per piece`() {
        val guide = guide(Case(SIZE_M))
        val points = guide.plan.steps.filter { it.distances.isNotEmpty() }
        val perPiece = points.groupBy { it.pieceId!!.value }.mapValues { it.value.size }
        assertEquals(mapOf("front" to 18, "back" to 20, "sleeve" to 7, "sleeve_r" to 7), perPiece)
        assertTrue(guide.plan.steps.size <= 75, "Steps: ${guide.plan.steps.size}")
    }

    @Test
    fun `every tape distance is the nearest eighth and never moves a mark past the limit`() {
        val random = Random(296)
        var checked = 0
        for (size in SIZES) {
            repeat(12) {
                val case = Case(size, nudge = List(4) { VecUm(Um(random.nextLong(3175)), Um(random.nextLong(3175))) })
                val guide = guide(case)
                val steps = guide.plan.steps
                assertEquals(guide.marks.map { it.step }, steps.filter { it.distances.isNotEmpty() }.map { it.index })
                for (mark in guide.marks) {
                    val (along, across) = steps[mark.step].distances.map { it.count * 3175L }
                    assertEquals(PointUm(Um(along), Um(across)), mark.marked)
                    assertTrue(abs(along - mark.slid.x.value) <= 1587, "Along error in $size: $mark")
                    assertTrue(abs(across - mark.slid.y.value) <= 1587, "Across error in $size: $mark")
                    checked++
                    val dx = mark.slid.x.value - mark.approved.x.value
                    val dy = mark.slid.y.value - mark.approved.y.value
                    assertTrue(dx * dx + dy * dy <= 2_000L * 2_000L, "Slide in $size: $mark")
                }
            }
        }
        assertTrue(checked > 1000)
        assertEquals(2_000L, TAPE_SLIDE_LIMIT_UM)
        assertEquals(1587L, TAPE_ROUNDING_LIMIT_UM)
    }

    @Test
    fun `no part of the marked cutting line leaves the approved one by more than the slide and the rounding`() {
        val random = Random(9)
        for (size in SIZES) {
            repeat(6) {
                val case = Case(size, nudge = List(4) { VecUm(Um(random.nextLong(3175)), Um(random.nextLong(3175))) })
                for ((id, marked) in guide(case).markedCuts) {
                    val placed = PolygonRegionUm(case.placed(id.value))
                    val grown = assertIs<OffsetResult.Offset>(placed.offset(Um(CUT_LIMIT_UM))).regions.single()
                    assertTrue(grown.coversWithClearance(PolygonRegionUm(marked)), "$id at $size leaves its region")
                }
            }
        }
    }

    @Test
    fun `a piece keeps its shape while it slides and pieces off the guard do not slide`() {
        val roomy = guide(Case(SIZE_M))
        assertTrue(roomy.marks.all { it.slid == it.approved })
        val flush = guide(Case(SIZE_M, guard = 10_000, flush = true))
        val slides = flush.marks.groupBy { flush.plan.steps[it.step].pieceId }.mapValues { (_, marks) ->
            marks.map { it.slid.x.value - it.approved.x.value to it.slid.y.value - it.approved.y.value }.toSet()
        }
        assertTrue(slides.values.all { it.size == 1 })
        assertTrue(slides.values.any { it.single() != 0L to 0L })
    }

    @Test
    fun `cloth with no room to spare is refused when the rounded marks could breach the guard`() {
        fun outcome(spare: Long): Boolean {
            val case = Case(SIZE_M, flush = true, spare = spare)
            return when (val result = case.run()) {
                is TapeGuideResult.Refused -> false.also { assertEquals(GuidanceRefusal.NOT_VERIFIED, result.reason) }
                is TapeGuideResult.Ready -> true.also { case.assertClear(result) }
            }
        }
        val outcomes = (0L..4_000L step 250).associateWith(::outcome)
        assertEquals(false, outcomes[0L])
        assertEquals(true, outcomes[4_000L])
    }

    @Test
    fun `pieces a bare gap apart stay a gap apart after rounding`() {
        for (shift in 0L until 3175L step 127) {
            val nudge = List(4) { VecUm(Um(if (it == 0) shift else 0), Um(0)) }
            val case = Case(SIZE_M, spacing = 3_000, nudge = nudge)
            case.assertClear(guide(case))
        }
    }

    @Test
    fun `a curve is two named ends, one guide mark at its deepest point and one joining step`() {
        val guide = guide(Case(SIZE_M))
        for ((piece, curve, guides) in listOf(
            Triple("front", "neck", 2), Triple("front", "armhole", 2),
            Triple("back", "neck", 2), Triple("back", "armhole", 2), Triple("sleeve", "cap", 2),
        )) {
            val steps = guide.plan.steps.filter { it.pieceId?.value == piece }
            assertEquals(guides, steps.count { it.text.args["mark"] == SpokenArg.Term("point.${curve}_guide") })
            assertEquals(1, steps.count { it.kind == StepKind.CURVE && it.text.textKey == "tape.join.$curve" })
        }
    }

    @Test
    fun `marks run along the cloth and each piece is finished before the next`() {
        val guide = guide(Case(SIZE_M))
        assertEquals(guide.plan.steps.indices.toList(), guide.plan.steps.map { it.index })
        val order = guide.plan.steps.map { it.pieceId!!.value }
        assertEquals(4, order.zipWithNext().count { (a, b) -> a != b } + 1)
        for ((_, steps) in guide.plan.steps.groupBy { it.pieceId }) {
            val marks = steps.takeWhile { it.distances.isNotEmpty() }
            assertTrue(steps.drop(marks.size).all { it.distances.isEmpty() }, "Lines come after the marks they join")
            assertEquals(marks.map { it.distances[0].count }.sorted(), marks.map { it.distances[0].count })
            assertEquals(marks.indices.map { SpokenArg.Count(it + 1) }, marks.map { it.text.args["point"] })
        }
        val starts = guide.plan.steps.filter {
            it.text.args["point"] == SpokenArg.Count(1)
        }.map { it.distances[0].count }
        assertEquals(starts.sorted(), starts)
    }

    @Test
    fun `turned pieces are marked where the turned layout has them`() {
        val case = Case(SIZE_M, turn = Turn.DEG_180)
        case.assertClear(guide(case))
    }

    @Test
    fun `a changed order, a moved piece or an allowance off the tape gives no steps`() {
        val case = Case(SIZE_M)
        fun reason(result: TapeGuideResult) = assertIs<TapeGuideResult.Refused>(result).reason
        val other = order(SIZE_M + ("B" to 37.0))
        assertEquals(GuidanceRefusal.GEOMETRY, reason(drafter.tapeGuide(other, case.problem, case.fit)))

        val poses = case.fit.layout.placements
        val outside = case.withPoses(listOf(poses[0].copy(at = PointUm(Um(0), Um(0)))) + poses.drop(1))
        assertEquals(GuidanceRefusal.NOT_VERIFIED, reason(drafter.tapeGuide(case.order, case.problem, outside)))
        val split = case.withPoses(poses.map { if (it.pieceId.value == "sleeve") it.copy(turn = Turn.DEG_180) else it })
        assertEquals(GuidanceRefusal.NOT_VERIFIED, reason(drafter.tapeGuide(case.order, case.problem, split)))

        val hem = case.order.allowances.byClass + (AllowanceClass.HEM to Mm(38.0))
        val offTape = case.order.copy(allowances = EdgeAllowances(hem))
        assertEquals(GuidanceRefusal.OFF_TAPE, reason(drafter.tapeGuide(offTape, case.problem, case.fit)))

        val slanted = PolygonUm(
            case.problem.cloth.vertices.toMutableList().also {
                it[2] =
                    PointUm(it[2].x, Um(1_990_000))
            },
        )
        val problem = case.problem.copy(cloth = slanted)
        assertEquals(GuidanceRefusal.REFERENCES, reason(drafter.tapeGuide(case.order, problem, case.fit)))
        val folded = case.fit.copy(scheme = FoldScheme.LENGTHWISE)
        assertEquals(GuidanceRefusal.UNSUPPORTED, reason(drafter.tapeGuide(case.order, case.problem, folded)))
        val shopBoxes = case.order.copy(options = case.order.options.copy(boxMode = true))
        assertEquals(GuidanceRefusal.UNSUPPORTED, reason(drafter.tapeGuide(shopBoxes, case.problem, case.fit)))
    }

    private fun guide(case: Case) = assertIs<TapeGuideResult.Ready>(case.run())

    /** Four whole pieces in a row along the grain, far enough apart unless a test asks otherwise. */
    private inner class Case(
        size: Map<String, Double>,
        guard: Long = 10_000,
        spacing: Long = 40_000,
        flush: Boolean = false,
        spare: Long? = null,
        turn: Turn = Turn.DEG_0,
        nudge: List<VecUm> = List(4) { VecUm(Um(0), Um(0)) },
    ) {
        val order = order(size)
        val problem: Problem
        val fit: Verdict.Fits

        init {
            val draft = assertIs<DraftResult.Drafted>(drafter.draft(order))
            val pieces = draft.pieces.map { piece ->
                val ring = piece.cutLine.vertices.map {
                    PointUm(Um(Math.round(it.y.value * 1000)), Um(-Math.round(it.x.value * 1000)))
                }
                val whole = if (piece.foldEdge == null) ring else ring.opened()
                val pair = when (piece.id.value) {
                    "sleeve" -> draft.pieces.single { it.mirrorOf == piece.id }.id
                    else -> piece.mirrorOf
                }
                SolvePiece(piece.id, PolygonUm(whole), piece.turns, emptyList(), null, pair)
            }
            var left = if (flush) guard else guard + 20_000
            val poses = pieces.mapIndexed { i, piece ->
                val turned = moved(piece.cutLine, turn, PointUm(Um(0), Um(0))).vertices
                val at = PointUm(
                    Um(left - turned.minOf { it.x.value } + nudge[i].dx.value),
                    Um((if (flush) guard else guard + 20_000) - turned.minOf { it.y.value } + nudge[i].dy.value),
                )
                left = at.x.value + turned.maxOf { it.x.value } + spacing
                Placement(piece.id, turn, false, at, 1)
            }
            val bottom = poses.zip(pieces).maxOf { (pose, piece) ->
                moved(piece.cutLine, turn, pose.at).vertices.maxOf { it.y.value }
            }
            val width = if (spare != null) bottom + guard + spare else 2_000_000
            fun corner(x: Long, y: Long) = PointUm(Um(x), Um(y))
            val cloth = PolygonUm(
                listOf(corner(0, 0), corner(4_000_000, 0), corner(4_000_000, width), corner(0, width)),
            )
            problem = Problem(
                cloth, emptyList(), List(4) { Um(guard) }, emptyList(), emptyList(), PrintRepeat.None, pieces,
                Um(3_000), Um(1), emptyList(),
            )
            val basis = SearchBasis(Um(1), setOf(turn), Um(guard), Um(3_000), Proof.SAFE_LAYOUT, 0, 0, 0)
            fit = Verdict.Fits(Layout(poses, emptyList(), null), FoldScheme.FLAT, Um(0), null, basis)
        }

        fun run() = drafter.tapeGuide(order, problem, fit)

        fun withPoses(poses: List<Placement>) = fit.copy(layout = fit.layout.copy(placements = poses))

        fun placed(id: String): PolygonUm {
            val pose = fit.layout.placements.single { it.pieceId.value == id }
            return moved(problem.pieces.single { it.id.value == id }.cutLine, pose.turn, pose.at)
        }

        fun assertClear(result: TapeGuideResult.Ready) {
            val cuts = result.markedCuts.values.map { PolygonRegionUm(it) }
            assertEquals(4, cuts.size)
            for ((i, cut) in cuts.withIndex()) {
                assertTrue(PolygonRegionUm(problem.cloth).coversWithClearance(cut, problem.edgeGuard.first()))
                assertTrue(cuts.drop(i + 1).all { it.isSeparatedFrom(cut, problem.pieceGap) })
            }
        }
    }

    private fun moved(ring: PolygonUm, turn: Turn, at: PointUm): PolygonUm =
        assertIs<TransformResult.Success<PolygonUm>>(TransformUm(turn, VecUm(at.x, at.y)).apply(ring)).value

    private fun List<PointUm>.opened(): List<PointUm> {
        val start = indices.single { this[it].y.value == 0L && this[(it + 1) % size].y.value != 0L }
        val turned = indices.map { this[(start + it) % size] }
        val open = turned.take(turned.drop(1).indexOfFirst { it.y.value == 0L } + 2)
        return open + open.drop(1).dropLast(1).asReversed().map { PointUm(it.x, Um(-it.y.value)) }
    }

    private fun order(size: Map<String, Double>): Order {
        val lengths = size.mapValues { Mm(it.value * MM_PER_INCH) }
        val options = OrderOptions(
            sleeveLength = lengths.getValue("SL"), acceptableSleeveLengths = emptyList(), borderEdges = emptySet(),
            allowedJoins = emptySet(), nudges = emptyList(), optionalPieces = emptySet(), boxMode = false,
            foldSchemes = setOf(FoldScheme.FLAT), curveMode = CurveMode.DRAWN,
        )
        val order = Order("blouse.plain_darted", lengths, options, EdgeAllowances(emptyMap()), emptySet())
        return ShopAllowanceProfile.standard().applyTo(order)
    }

    private companion object {
        // A 2 mm slide, 1.587 mm of rounding on each axis (2.245 mm), and half a millimetre for the flattened curves.
        const val CUT_LIMIT_UM = 4_745L
        val SIZE_M = mapOf(
            "B" to 36.0, "W" to 30.0, "SH" to 14.0, "BL" to 14.0, "SL" to 8.0, "SG" to 11.0, "AH" to 16.0,
            "FND" to 7.0, "BND" to 5.5,
        )
        val SIZES = listOf(
            SIZE_M,
            SIZE_M + mapOf("B" to 32.25, "W" to 26.5, "SH" to 13.0, "BL" to 13.25, "SL" to 5.0, "SG" to 10.0),
            SIZE_M + mapOf("B" to 42.75, "W" to 37.0, "SH" to 15.5, "BL" to 15.0, "SL" to 24.0, "SG" to 9.25),
        )
    }
}
