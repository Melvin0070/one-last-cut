package com.onelastcut.core.drafting

import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.coversWithClearance
import com.onelastcut.core.model.Axis
import com.onelastcut.core.model.DraftPoint
import com.onelastcut.core.model.EdgeRef
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.Layout
import com.onelastcut.core.model.LineUm
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Piece
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.Placement
import com.onelastcut.core.model.PointMm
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
import com.onelastcut.core.model.TapeDistance
import com.onelastcut.core.model.TapeUnit
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VerifiedFlatMarkingTest {
    @Test
    fun `following the tape reconstructs the verified footprint under every quarter turn`() {
        for (turn in Turn.entries) {
            val f = Fixture(turn)
            val plan = assertIs<FlatMarkingResult.Ready>(f.marking()).plan
            val steps = plan.steps
            assertNull(plan.fold)
            assertEquals(steps.indices.toList(), steps.map { it.index })
            assertEquals(StepKind.REFERENCE, steps.first().kind)
            val anchor = steps.single { it.kind == StepKind.ANCHOR }
            assertEquals(listOf(Reference.Border, Reference.Selvedge), anchor.from)
            assertEquals(listOf(40L, 50L), anchor.distances.map(::readTape))
            assertEquals(SpokenArg.Distance(anchor.distances[0]), anchor.text.args["along"])
            assertEquals(SpokenArg.Distance(anchor.distances[1]), anchor.text.args["across"])
            val seam = steps.filter { it.kind == StepKind.POINT }.map { step ->
                assertEquals(List(2) { Reference.PieceCorner }, step.from)
                point(40 + readTape(step.distances[0]), 50 + readTape(step.distances[1]))
            }
            assertEquals(f.expectedSeam.vertices, seam)
            val allowances = steps.filter { it.kind == StepKind.ALLOWANCE }
            assertEquals(4, allowances.size)
            val (left, top, right, bottom) = allowances.map { readTape(it.distances.single()) * 3175L }
            val replay = rectUm(
                seam.minOf { it.x.value } - left, seam.minOf { it.y.value } - top,
                seam.maxOf { it.x.value } + right, seam.maxOf { it.y.value } + bottom,
            )
            // Synthetic paper replay is exact, stronger than the ticket's 2 mm threshold.
            assertEquals(f.expectedCut, replay)
            assertEquals(StepKind.CUT, steps.last().kind)
        }
    }

    @Test
    fun `off tape anchor never nudges a verified placement`() {
        val f = Fixture()
        val shifted = f.placement.copy(at = f.placement.at.copy(x = Um(f.placement.at.x.value + 500)))
        assertEquals(FlatMarkingRefusal.OFF_TAPE, f.reason(verdict = f.withPlacement(shifted)))
    }

    @Test
    fun `an absent wrong or ambiguous reference is not replaced by a guess`() {
        val f = Fixture()
        assertEquals(FlatMarkingRefusal.REFERENCES, f.reason(references = null))
        assertEquals(
            FlatMarkingRefusal.REFERENCES,
            f.reason(references = f.references.copy(crossBorder = f.references.selvedge)),
        )
        val truncated = LineUm(point(0, 0), point(0, 80))
        assertEquals(FlatMarkingRefusal.REFERENCES, f.reason(references = f.references.copy(crossBorder = truncated)))
    }

    @Test
    fun `fold pair mirror and layer semantics refuse`() {
        val f = Fixture()
        assertEquals(FlatMarkingRefusal.UNSUPPORTED, f.reason(verdict = f.fit.copy(scheme = FoldScheme.GATE)))
        assertEquals(FlatMarkingRefusal.UNSUPPORTED, f.reason(verdict = f.withPlacement(f.placement.copy(layers = 2))))
        assertEquals(
            FlatMarkingRefusal.UNSUPPORTED,
            f.reason(verdict = f.withPlacement(f.placement.copy(mirrored = true))),
        )
        assertEquals(FlatMarkingRefusal.UNSUPPORTED, f.reason(piece = f.piece.copy(mirrorOf = PieceId("twin"))))
        assertEquals(FlatMarkingRefusal.UNSUPPORTED, f.reason(piece = f.piece.copy(foldEdge = EdgeRef(f.id, "left"))))
    }

    @Test
    fun `unverified or mismatched inputs cannot emit instructions`() {
        val f = Fixture()
        assertEquals(FlatMarkingRefusal.NOT_VERIFIED, f.reason(verdict = Verdict.Unresolved(f.fit.basis, "synthetic")))
        assertEquals(
            FlatMarkingRefusal.NOT_VERIFIED,
            f.reason(verdict = f.fit.copy(basis = f.fit.basis.copy(proof = Proof.INCOMPLETE))),
        )
        assertEquals(
            FlatMarkingRefusal.NOT_VERIFIED,
            f.reason(verdict = f.withPlacement(f.placement.copy(at = point(250, 250)))),
        )
        assertEquals(
            FlatMarkingRefusal.NOT_VERIFIED,
            f.reason(problem = f.problem.copy(flaws = listOf(f.expectedCut))),
        )
        assertEquals(
            FlatMarkingRefusal.GEOMETRY,
            f.reason(problem = f.problem.copy(pieces = listOf(f.solve.copy(cutLine = rect(0, -8, 20, 0))))),
        )
        assertEquals(
            FlatMarkingRefusal.GEOMETRY,
            f.reason(piece = f.piece.copy(draftPoints = f.piece.draftPoints.dropLast(1))),
        )
    }

    private class Fixture(turn: Turn = Turn.DEG_0) {
        val id = PieceId("test_strip")
        val cutInDraft = rect(0, 0, 8, 24)
        val seamInDraft = rect(1, 2, 6, 20)
        val edges = listOf("top", "right", "bottom", "left")
        val piece =
            Piece(
                id, "piece.strip", seamInDraft.mm(), cutInDraft.mm(), null, null, Axis.Y, Turn.entries.toSet(),
                emptySet(), null,
                seamInDraft.mm().vertices.mapIndexed { i, at ->
                    DraftPoint("p$i", at, setOf(edges[(i + 3) % 4], edges[i]), "mark.corner")
                },
            )

        // Independent expectation: at solver turn zero, drafted +y goes along cloth +x.
        val solve = SolvePiece(id, rect(0, -8, 24, 0), Turn.entries.toSet(), emptyList(), null, null)
        val cloth = rect(0, 0, 180, 120)
        val guard = Um(10_000)
        val problem = Problem(
            cloth, emptyList(), List(4) { guard }, emptyList(), emptyList(), PrintRepeat.None,
            listOf(solve), Um(5_000), Um(25), emptyList(),
        )
        val references = ApprovedFlatReferences(LineUm(point(0, 0), point(180, 0)), LineUm(point(0, 120), point(0, 0)))
        val placement = Placement(
            id, turn, false,
            when (turn) {
                Turn.DEG_0 -> point(40, 58)
                Turn.DEG_90 -> point(40, 50)
                Turn.DEG_180 -> point(64, 50)
                Turn.DEG_270 -> point(48, 74)
            },
            1,
        )
        val expectedCut = when (turn) {
            Turn.DEG_0, Turn.DEG_180 -> rect(40, 50, 64, 58)
            Turn.DEG_90, Turn.DEG_270 -> rect(40, 50, 48, 74)
        }
        val expectedSeam = when (turn) {
            Turn.DEG_0 -> rect(42, 52, 60, 57)
            Turn.DEG_90 -> rect(41, 52, 46, 70)
            Turn.DEG_180 -> rect(44, 51, 62, 56)
            Turn.DEG_270 -> rect(42, 54, 47, 72)
        }
        val fit = Verdict.Fits(
            Layout(listOf(placement), emptyList(), null), FoldScheme.FLAT, Um(0), null,
            SearchBasis(problem.grid, solve.turns, guard, problem.pieceGap, Proof.SAFE_LAYOUT, 0, 0, 0),
        )

        init {
            assertTrue(PolygonRegionUm(cloth).coversWithClearance(PolygonRegionUm(expectedCut), guard))
        }

        fun withPlacement(placement: Placement) = fit.copy(layout = fit.layout.copy(placements = listOf(placement)))

        fun marking(
            problem: Problem = this.problem,
            verdict: Verdict = fit,
            piece: Piece = this.piece,
            references: ApprovedFlatReferences? = this.references,
        ) =
            buildVerifiedFlatMarking(problem, verdict, listOf(piece), references)

        fun reason(
            problem: Problem = this.problem,
            verdict: Verdict = fit,
            piece: Piece = this.piece,
            references: ApprovedFlatReferences? = this.references,
        ) =
            assertIs<FlatMarkingResult.Refused>(marking(problem, verdict, piece, references)).reason
    }
}

private fun readTape(distance: TapeDistance): Long {
    assertEquals(TapeUnit.EIGHTH_INCH, distance.unit)
    return distance.count.toLong()
}

private fun point(x: Long, y: Long) = PointUm(Um(x * 3175), Um(y * 3175))

private fun rect(x0: Long, y0: Long, x1: Long, y1: Long) = rectUm(x0 * 3175, y0 * 3175, x1 * 3175, y1 * 3175)

private fun rectUm(x0: Long, y0: Long, x1: Long, y1: Long) = PolygonUm(
    listOf(PointUm(Um(x0), Um(y0)), PointUm(Um(x1), Um(y0)), PointUm(Um(x1), Um(y1)), PointUm(Um(x0), Um(y1))),
)

private fun PolygonUm.mm() = Polygon(vertices.map { PointMm(Mm(it.x.value / 1000.0), Mm(it.y.value / 1000.0)) })
