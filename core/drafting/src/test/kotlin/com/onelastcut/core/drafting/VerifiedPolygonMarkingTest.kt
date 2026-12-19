package com.onelastcut.core.drafting

import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.coversWithClearance
import com.onelastcut.core.geometry.isSeparatedFrom
import com.onelastcut.core.model.AllowanceClass
import com.onelastcut.core.model.BorderChoice
import com.onelastcut.core.model.CurveMode
import com.onelastcut.core.model.DraftResult
import com.onelastcut.core.model.EdgeAllowances
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.Layout
import com.onelastcut.core.model.LineUm
import com.onelastcut.core.model.MarkingStep
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.OrderOptions
import com.onelastcut.core.model.Placement
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Polygon
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.Reference
import com.onelastcut.core.model.SearchBasis
import com.onelastcut.core.model.SolvePiece
import com.onelastcut.core.model.SpokenArg
import com.onelastcut.core.model.StepKind
import com.onelastcut.core.model.TapeUnit
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import kotlin.math.roundToLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VerifiedPolygonMarkingTest {
    @Test
    fun `draft and tape replay preserve the shaped seam and cut under every turn`() {
        for (turn in Turn.entries) {
            val f = Panel(turn)
            val plan = assertIs<FlatMarkingResult.Ready>(f.marking()).plan
            assertNull(plan.fold)
            val steps = plan.steps
            assertEquals(steps.indices.toList(), steps.map { it.index })
            val anchor = steps.single { it.kind == StepKind.ANCHOR }
            assertEquals(listOf(Reference.Border, Reference.Selvedge), anchor.from)
            val origin = anchor.readFrom(point(0, 0))
            val marks = steps.filter { it.kind == StepKind.POINT }.associate { step ->
                assertEquals(List(2) { Reference.PieceCorner }, step.from)
                val id = assertIs<SpokenArg.Count>(step.text.args["point"]).value.toString()
                Reference.Point(id) to step.readFrom(origin)
            }
            assertEquals(steps.count { it.kind == StepKind.POINT }, marks.size)
            val seam = steps.single { it.text.textKey == "mark.flat_polygon.close_seam" }
            assertTrue(sameRing(f.expectedSeam, seam.from.map { marks.getValue(assertIs<Reference.Point>(it)) }))
            val cut = steps.last()
            assertEquals("cut.flat_polygon", cut.text.textKey)
            assertEquals(StepKind.CUT, cut.kind)
            assertEquals(cut.from, steps.single { it.text.textKey == "mark.flat_polygon.close_cut" }.from)
            assertTrue(sameRing(f.expectedCut, cut.from.map { marks.getValue(assertIs<Reference.Point>(it)) }))
            assertTrue(seam.from.toSet().intersect(cut.from.toSet()).isEmpty())
        }
    }

    @Test
    fun `ring origin and winding may differ but different segments refuse`() {
        val f = Panel()
        val ring = f.solve.cutLine.vertices
        assertEquals(f.marking(), f.marking(f.withCut((ring.drop(2) + ring.take(2)).reversed())))
        val different = listOf(ring[0], ring[2], ring[1], ring[3], ring[4])
        assertEquals(FlatMarkingRefusal.GEOMETRY, f.reason(f.withCut(different)))
    }

    @Test
    fun `exact shape checks an allowance flaw but not a flaw in a clipped corner`() {
        val f = Panel()
        val outside = rect(67, 61, 68, 62)
        assertIs<FlatMarkingResult.Ready>(f.marking(f.problem.copy(flaws = listOf(outside))))
        val allowanceOnly = rect(58, 52, 59, 53)
        assertEquals(FlatMarkingRefusal.NOT_VERIFIED, f.reason(f.problem.copy(flaws = listOf(allowanceOnly))))
        val touches = rect(57, 52, 58, 53)
        assertEquals(FlatMarkingRefusal.NOT_VERIFIED, f.reason(f.problem.copy(flaws = listOf(touches))))
        assertEquals(
            FlatMarkingRefusal.NOT_VERIFIED,
            f.reason(f.problem.copy(holes = listOf(allowanceOnly), edgeGuard = List(8) { f.guard })),
        )
    }

    @Test
    fun `fit beyond a short approved reference cannot be measured from that reference`() {
        val f = Panel()
        val lShape = PolygonUm(
            listOf(point(0, 0), point(30, 0), point(30, 20), point(160, 20), point(160, 120), point(0, 120)),
        )
        val problem = f.problem.copy(cloth = lShape, edgeGuard = List(6) { f.guard })
        val references = f.references.copy(selvedge = LineUm(point(0, 0), point(30, 0)))
        assertTrue(PolygonRegionUm(lShape).coversWithClearance(PolygonRegionUm(PolygonUm(f.expectedCut)), f.guard))
        assertEquals(FlatMarkingRefusal.REFERENCES, f.reason(problem = problem, references = references))
    }

    @Test
    fun `a hole short of the cut can interrupt the marking setup`() {
        val f = Panel()
        val hole = rect(10, 10, 12, 12)
        val problem = f.problem.copy(holes = listOf(hole), edgeGuard = List(8) { f.guard })
        assertTrue(
            PolygonRegionUm(problem.cloth, problem.holes)
                .coversWithClearance(PolygonRegionUm(PolygonUm(f.expectedCut)), f.guard),
        )
        assertEquals(FlatMarkingRefusal.REFERENCES, f.reason(problem = problem))
    }

    @Test
    fun `off tape anchor snaps rigidly on either side of the half eighth under every turn`() {
        for (turn in Turn.entries) {
            val f = Panel(turn)
            for ((offset, snapped) in listOf(1587L to 0L, 1588L to 3175L)) {
                val pose = f.pose.copy(at = f.pose.at.translated(offset, -offset))
                val fit = f.fit.copy(layout = f.fit.layout.copy(placements = listOf(pose)))
                val steps = assertIs<FlatMarkingResult.Ready>(f.marking(verdict = fit)).plan.steps
                val anchor = steps.single { it.kind == StepKind.ANCHOR }.readFrom(point(0, 0))
                val marks = steps.filter { it.kind == StepKind.POINT }.associate { step ->
                    val number = assertIs<SpokenArg.Count>(step.text.args["point"]).value
                    Reference.Point(number.toString()) to step.readFrom(anchor)
                }
                val rings = listOf(
                    "mark.flat_polygon.close_seam" to f.expectedSeam,
                    "cut.flat_polygon" to f.expectedCut,
                )
                for ((key, ring) in rings) {
                    val expected = ring.map { it.translated(snapped, -snapped) }
                    val actual = steps.single { it.text.textKey == key }.from.map {
                        marks.getValue(assertIs<Reference.Point>(it))
                    }
                    assertTrue(sameRing(expected, actual))
                }
            }
        }
    }

    @Test
    fun `off tape relative offsets are never rounded`() {
        assertEquals(FlatMarkingRefusal.OFF_TAPE, Panel(width = "1.5625").reason())
    }

    @Test
    fun `safe originals refuse when the snapped pieces lose their required gap`() {
        val f = Panel(copies = 2)
        val twin = f.solve.copy(id = f.pieces.last().id)
        val gap = Um(3176)
        val problem = f.problem.copy(pieces = listOf(f.solve, twin), pieceGap = gap)
        val first = f.pose.copy(at = f.pose.at.translated(-1, 0))
        val second = f.pose.copy(pieceId = twin.id, at = point(71, 62).translated(1, 0))
        val verdict = f.fit.copy(
            layout = f.fit.layout.copy(placements = listOf(first, second)),
            basis = f.fit.basis.copy(pieceGap = gap),
        )
        fun region(dx: Long) = PolygonRegionUm(PolygonUm(f.expectedCut.map { it.translated(dx, 0) }))
        assertTrue(region(-1).isSeparatedFrom(region(11 * 3175L + 1), gap))
        assertTrue(!region(0).isSeparatedFrom(region(11 * 3175L), gap))
        assertEquals(FlatMarkingRefusal.NOT_VERIFIED, f.reason(problem, verdict))

        val safeGap = Um(3175)
        val safe = assertIs<FlatMarkingResult.Ready>(
            f.marking(problem.copy(pieceGap = safeGap), verdict.copy(basis = verdict.basis.copy(pieceGap = safeGap))),
        ).plan.steps
        val anchors = safe.filter { it.kind == StepKind.ANCHOR }.map { it.readFrom(point(0, 0)) }
        assertEquals(listOf(point(58, 50), point(69, 50)), anchors)
        assertTrue(safe.takeLast(2).all { it.kind == StepKind.CUT })
    }

    @Test
    fun `safe original refuses when snapped cut touches a grown flaw or violates the cloth guard`() {
        val f = Panel()
        val pose = f.pose.copy(at = f.pose.at.translated(1, 1))
        val verdict = f.fit.copy(layout = f.fit.layout.copy(placements = listOf(pose)))
        val original = PolygonRegionUm(PolygonUm(f.expectedCut.map { it.translated(1, 1) }))
        val snapped = PolygonRegionUm(PolygonUm(f.expectedCut))
        assertIs<FlatMarkingResult.Ready>(f.marking(verdict = verdict))

        val flaw = rect(57, 52, 58, 53)
        assertTrue(PolygonRegionUm(flaw).isSeparatedFrom(original, Um(1)))
        assertTrue(PolygonRegionUm(flaw).isSeparatedFrom(snapped))
        assertTrue(!PolygonRegionUm(flaw).isSeparatedFrom(snapped, Um(1)))
        assertEquals(FlatMarkingRefusal.NOT_VERIFIED, f.reason(f.problem.copy(flaws = listOf(flaw)), verdict))

        val guard = Um(50 * 3175L + 1)
        val guarded = f.problem.copy(edgeGuard = List(4) { guard })
        assertTrue(PolygonRegionUm(guarded.cloth).coversWithClearance(original, guard))
        assertTrue(!PolygonRegionUm(guarded.cloth).coversWithClearance(snapped, guard))
        val guardedVerdict = verdict.copy(basis = verdict.basis.copy(guard = guard))
        assertEquals(FlatMarkingRefusal.NOT_VERIFIED, f.reason(guarded, guardedVerdict))
    }

    @Test
    fun `snapped tape area cannot extend past a finite reference or over a hole`() {
        val f = Panel()
        val pose = f.pose.copy(at = f.pose.at.translated(-1, 0))
        val verdict = f.fit.copy(layout = f.fit.layout.copy(placements = listOf(pose)))
        val end = point(68, 0).translated(-1, 0)
        val step = point(68, 20).translated(-1, 0)
        val outline = listOf(point(0, 0), end, step, point(160, 20), point(160, 120), point(0, 120))
        val references = f.references.copy(selvedge = LineUm(point(0, 0), end))
        val shortReference = f.problem.copy(cloth = PolygonUm(outline), edgeGuard = List(6) { f.guard })
        assertEquals(
            FlatMarkingRefusal.REFERENCES,
            f.reason(shortReference, verdict, references = references),
        )

        val hole = PolygonUm(rect(68, 10, 69, 12).vertices.map { it.translated(-1, 0) })
        val problem = f.problem.copy(holes = listOf(hole), edgeGuard = List(8) { f.guard })
        val snapped = PolygonRegionUm(PolygonUm(f.expectedCut))
        assertTrue(PolygonRegionUm(problem.cloth, problem.holes).coversWithClearance(snapped, f.guard))
        assertEquals(FlatMarkingRefusal.REFERENCES, f.reason(problem, verdict))
    }

    @Test
    fun `shaped guidance needs provenance and rejects curves hidden by an envelope`() {
        val f = Panel()
        assertIs<FlatMarkingResult.Refused>(buildVerifiedFlatMarking(f.problem, f.fit, listOf(f.piece), f.references))
        val curve = Panel(chamfer = """{"concave": [0.5, 0.5]}""")
        assertEquals(f.piece, curve.piece)
        assertEquals(FlatMarkingRefusal.UNSUPPORTED, curve.reason())
    }

    @Test
    fun `all shaped pieces are marked before any fabric is cut`() {
        val f = Panel(copies = 2)
        val twin = f.solve.copy(id = f.pieces.last().id)
        val problem = f.problem.copy(pieces = listOf(f.solve, twin))
        val twinPose = f.pose.copy(pieceId = twin.id, at = point(82, 62))
        val verdict = f.fit.copy(layout = f.fit.layout.copy(placements = listOf(f.pose, twinPose)))
        val plan = assertIs<FlatMarkingResult.Ready>(f.marking(problem, verdict)).plan
        assertEquals(listOf(f.piece.id, twin.id), plan.steps.takeLast(2).map { it.pieceId })
        assertTrue(plan.steps.takeLast(2).all { it.kind == StepKind.CUT })
        assertTrue(plan.steps.dropLast(2).none { it.kind == StepKind.CUT })
        val labels = plan.steps.filter { it.kind == StepKind.POINT }.map { it.text.args.getValue("point") }
        assertEquals(labels.size, labels.toSet().size)
        assertEquals(plan.steps.indices.toList(), plan.steps.map { it.index })
    }

    @Test
    fun `template replay refuses guards and gaps that could admit shared cut lines`() {
        val f = Panel()
        val noGuard = f.problem.copy(edgeGuard = List(4) { Um(0) })
        val noGap = f.problem.copy(pieceGap = Um(0))
        val noGuardFit = f.fit.copy(basis = f.fit.basis.copy(guard = Um(0)))
        val noGapFit = f.fit.copy(basis = f.fit.basis.copy(pieceGap = Um(0)))
        assertEquals(FlatMarkingRefusal.UNSUPPORTED, f.reason(noGuard, noGuardFit))
        assertEquals(FlatMarkingRefusal.UNSUPPORTED, f.reason(noGap, noGapFit))
    }

    @Test
    fun `already cut pieces and an active border order cannot be dropped from the marking facts`() {
        val f = Panel()
        assertEquals(FlatMarkingRefusal.UNSUPPORTED, f.reason(order = f.order.copy(done = setOf(f.piece.id))))
        val border = f.order.options.copy(borderEdges = setOf(BorderChoice("panel.hem")))
        assertEquals(FlatMarkingRefusal.UNSUPPORTED, f.reason(order = f.order.copy(options = border)))
    }

    private class Panel(
        turn: Turn = Turn.DEG_0,
        width: String = "1.5",
        chamfer: String = "\"line\"",
        copies: Int = 1,
    ) {
        private val template = """
            {
              "template": "test.chamfer_panel", "version": 1, "units": "inch", "measurements": {},
              "variants": {"fold_schemes": ["flat"], "border": ["none", "panel.hem"]},
              "pieces": {"panel": {
                "name": "panel", "copies": $copies, "grain": "warp", "turns": [0, 90, 180, 270],
                "points": {"A": [0, 0], "B": [$width, 0], "C": [$width, 1], "D": [0.5, 1], "E": [0, 0.5]},
                "edges": [
                  {"id": "top", "from": "A", "to": "B", "shape": "line", "class": "HEM"},
                  {"id": "right", "from": "B", "to": "C", "shape": "line", "class": "NONE"},
                  {"id": "bottom", "from": "C", "to": "D", "shape": "line", "class": "NONE"},
                  {"id": "chamfer", "from": "D", "to": "E", "shape": $chamfer, "class": "NONE"},
                  {"id": "left", "from": "E", "to": "A", "shape": "line", "class": "NONE"}
                ]
              }}
            }
        """.trimIndent()
        private val loaded = assertIs<TemplateLoadResult.Loaded>(TemplateLoader.load(template))
        private val drafter = TemplateDrafter(loaded.template)
        val order = Order(
            "test.chamfer_panel", emptyMap(),
            OrderOptions(
                Mm(0.0), emptyList(), emptySet(), emptySet(), setOf(FoldScheme.FLAT), false,
                CurveMode.ENVELOPE, emptySet(), emptyList(),
            ),
            EdgeAllowances(mapOf(AllowanceClass.HEM to Mm(6.35))), emptySet(),
        )
        val pieces = assertIs<DraftResult.Drafted>(drafter.draft(order)).pieces
        val piece = pieces.first()
        val guard = Um(3175)
        val pose = Placement(piece.id, turn, false, point(60, 62), 1)
        private val cloth = rect(0, 0, 160, 120)
        val references = ApprovedFlatReferences(LineUm(point(0, 0), point(160, 0)), LineUm(point(0, 0), point(0, 120)))

        // Independently derive the cut: only the top edge grows by 1/4 in.
        private val right = Um((width.toDouble() * 25_400).roundToLong())
        private val seam = listOf(
            point(0, 0), PointUm(right, Um(0)), PointUm(right, Um(25_400)), point(4, 8), point(0, 4),
        )
        private val cut = listOf(point(0, -2), PointUm(right, Um(-6350)), seam[2], seam[3], seam[4])
        private val solverCut = PolygonUm(cut.map { PointUm(it.y, Um(-it.x.value)) })
        val solve = SolvePiece(piece.id, solverCut, piece.turns, emptyList(), null, null)
        val problem = Problem(
            cloth, emptyList(), List(4) { guard }, emptyList(), emptyList(), PrintRepeat.None,
            listOf(solve), guard, Um(1), emptyList(),
        )
        val fit = Verdict.Fits(
            Layout(listOf(pose), emptyList(), null), FoldScheme.FLAT, Um(0), null,
            SearchBasis(problem.grid, solve.turns, guard, problem.pieceGap, Proof.SAFE_LAYOUT, 0, 0, 0),
        )
        val expectedSeam = seam.map(::placed)
        val expectedCut = cut.map(::placed)

        init {
            fun Polygon.um() = vertices.map {
                PointUm(Um((it.x.value * 1000).roundToLong()), Um((it.y.value * 1000).roundToLong()))
            }
            assertTrue(sameRing(seam, piece.seamLine.um()))
            assertTrue(sameRing(cut, piece.cutLine.um()))
            assertTrue(PolygonRegionUm(cloth).coversWithClearance(PolygonRegionUm(PolygonUm(expectedCut)), guard))
        }

        private fun placed(p: PointUm): PointUm {
            val (x, y) = when (pose.turn) {
                Turn.DEG_0 -> p.y.value to -p.x.value
                Turn.DEG_90 -> p.x.value to p.y.value
                Turn.DEG_180 -> -p.y.value to p.x.value
                Turn.DEG_270 -> -p.x.value to -p.y.value
            }
            return PointUm(Um(pose.at.x.value + x), Um(pose.at.y.value + y))
        }

        fun withCut(ring: List<PointUm>) = problem.copy(pieces = listOf(solve.copy(cutLine = PolygonUm(ring))))

        fun marking(
            problem: Problem = this.problem,
            verdict: Verdict = fit,
            order: Order = this.order,
            references: ApprovedFlatReferences = this.references,
        ) =
            drafter.buildVerifiedFlatMarking(order, problem, verdict, references)

        fun reason(
            problem: Problem = this.problem,
            verdict: Verdict = fit,
            order: Order = this.order,
            references: ApprovedFlatReferences = this.references,
        ) =
            assertIs<FlatMarkingResult.Refused>(marking(problem, verdict, order, references)).reason
    }

    private fun MarkingStep.readFrom(origin: PointUm): PointUm {
        assertEquals(2, distances.size)
        val (x, y) = distances.map {
            assertEquals(TapeUnit.EIGHTH_INCH, it.unit)
            it.count.toLong()
        }
        return PointUm(Um(origin.x.value + x * 3175), Um(origin.y.value + y * 3175))
    }

    private companion object {
        fun sameRing(expected: List<PointUm>, actual: List<PointUm>): Boolean =
            expected.size == actual.size && actual.indices.any { start ->
                val cycle = actual.drop(start) + actual.take(start)
                expected == cycle || expected == cycle.reversed()
            }
    }
}

private fun point(x: Long, y: Long) = PointUm(Um(x * 3175), Um(y * 3175))

private fun rect(x0: Long, y0: Long, x1: Long, y1: Long) =
    PolygonUm(listOf(point(x0, y0), point(x1, y0), point(x1, y1), point(x0, y1)))

private fun PointUm.translated(dx: Long, dy: Long) = PointUm(Um(x.value + dx), Um(y.value + dy))
