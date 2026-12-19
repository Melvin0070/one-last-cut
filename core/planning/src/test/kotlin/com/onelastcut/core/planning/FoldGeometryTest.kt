package com.onelastcut.core.planning

import com.onelastcut.core.drafting.TemplateDrafter
import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.coversWithClearance
import com.onelastcut.core.model.AllowanceClass
import com.onelastcut.core.model.Axis
import com.onelastcut.core.model.BorderEdge
import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.ClothEdgeId
import com.onelastcut.core.model.DraftResult
import com.onelastcut.core.model.EdgeAllowances
import com.onelastcut.core.model.FoldMark
import com.onelastcut.core.model.LineUm
import com.onelastcut.core.model.Link
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.SolvePiece
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.model.fakes.Canned
import com.onelastcut.core.solver.BitLayoutSolver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class FoldGeometryTest {
    @Test
    fun `asymmetric half unfolds exactly without filling its notch`() {
        val notched = half.copy(cutLine = ring(0 to 0, 0 to -4, 2 to -4, 2 to -2, 6 to -2, 6 to 0))
        val flat = ready(unfoldFlatFoldPieces(problem(notched))).pieces.single()
        sameRegion(ring(0 to -4, 2 to -4, 2 to -2, 6 to -2, 6 to 2, 2 to 2, 2 to 4, 0 to 4), flat.cutLine)
        assertEquals(notched.id, flat.id)
        assertEquals(notched.turns, flat.turns)
        assertNull(flat.fold)
    }

    @Test
    fun `bundled drafts produce whole front and back with both original cut halves`() {
        val result = draftReferenceBlouse()
        for (name in listOf("front", "back")) {
            val piece = result.pieces.single { it.id == PieceId(name) }
            val prepared = ready(draftFoldHalf(piece, emptyList(), setOf(Turn.DEG_0), emptyList()))
            val flat = ready(unfoldFlatFoldPieces(problem(prepared))).pieces.single()
            val shape = PolygonRegionUm(flat.cutLine)
            val other = PolygonRegionUm(PolygonUm(prepared.cutLine.vertices.map { it.copy(y = Um(-it.y.value)) }))
            assertTrue(shape.coversWithClearance(PolygonRegionUm(prepared.cutLine)))
            assertTrue(shape.coversWithClearance(other))
            assertEquals(setOf(Turn.DEG_0), flat.turns)
            assertIs<FoldInput.Unsupported>(draftFoldHalf(piece, emptyList(), setOf(Turn.DEG_90), emptyList()))
            val invalidDrafts = listOf(
                piece.copy(grain = Axis.X), piece.copy(matchGroup = "print"), piece.copy(draftPoints = emptyList()),
            )
            for (invalid in invalidDrafts) {
                assertIs<FoldInput.Unsupported>(draftFoldHalf(invalid, emptyList(), piece.turns, emptyList()))
            }
            assertIs<FoldInput.Unsupported>(draftFoldHalf(piece, emptyList(), piece.turns, listOf(border)))
        }
    }

    @Test
    fun `lengthwise search places both real drafted bodice halves on a roomy synthetic cloth`() = runBlocking<Unit> {
        val crease = LineUm(point(0, 550), point(1200, 550))
        val halves = draftReferenceBlouse().pieces.filter { it.id.value in setOf("front", "back") }.map { piece ->
            ready(draftFoldHalf(piece, listOf(crease), setOf(Turn.DEG_0), emptyList()))
        }
        // Integration exercise, deliberately not the full order or the issue's paper answer.
        val p = problem(halves.first(), rect(0, 0, 1200, 1100), guard = 2).copy(pieces = halves, pieceGap = um(1))
        val result = assertIs<LengthwiseFoldLayout.Verified>(
            searchLengthwiseFold(p, crease, um(3), Budget(10_000, 100)),
        )
        assertEquals(setOf(PieceId("front"), PieceId("back")), result.placements.map { it.pieceId }.toSet())
        for (placement in result.placements) {
            val piece = p.pieces.single { it.id == placement.pieceId }
            val checked =
                verifyLengthwiseFold(p.copy(pieces = listOf(piece)), crease, placement.turn, placement.at, um(3))
            assertEquals(placement.cut, checked)
        }
    }

    @Test
    fun `bundled sleeves and bodice use the same lengthwise fold on roomy synthetic cloth`() = runBlocking<Unit> {
        val pieces = draftReferenceBlouse().pieces.associateBy { it.id.value }
        val sleeve = pieces.getValue("sleeve")
        val twin = pieces.getValue("sleeve_r")
        val turn = setOf(Turn.DEG_0)
        val crease = LineUm(point(0, 550), point(1200, 550))
        val sleeves = ready(draftFoldPair(twin, sleeve, turn, turn, emptyList(), emptyList()))
        val half = ready(draftFoldHalf(pieces.getValue("front"), listOf(crease), turn, emptyList()))
        val input = problem(half, rect(0, 0, 1200, 1100), guard = 2).copy(pieces = sleeves + half)
        val witness = assertIs<LengthwiseFoldLayout.Verified>(
            searchLengthwiseFold(input, crease, um(3), Budget(10_000, 100)),
        )
        assertEquals(half.id, witness.placements.single().pieceId)
        val pair = witness.pairs.single()
        assertEquals(setOf(sleeve.id, twin.id), setOf(pair.front.pieceId, pair.back.pieceId))
        assertIs<FoldInput.Unsupported>(
            draftFoldPair(twin.copy(mirrorOf = null), sleeve, turn, turn, emptyList(), emptyList()),
        )
        assertIs<FoldInput.Unsupported>(draftFoldPair(twin, sleeve, turn, turn, listOf(border), emptyList()))
    }

    private fun draftReferenceBlouse(): DraftResult.Drafted {
        fun inches(value: Double) = Mm(value * 25.4)
        // The established M inputs from architecture 05 §5.1, not a claimed paper layout answer.
        val order = Canned.order.copy(
            measurements = mapOf(
                "B" to 36.0, "W" to 30.0, "SH" to 14.0, "BL" to 14.0,
                "SL" to 8.0, "SG" to 11.0, "FND" to 7.0, "BND" to 5.5,
            ).mapValues { inches(it.value) },
            options = Canned.order.options.copy(
                sleeveLength = inches(8.0), borderEdges = emptySet(), allowedJoins = emptySet(),
            ),
            allowances = EdgeAllowances(
                mapOf(
                    AllowanceClass.SIDE to 1.5, AllowanceClass.HEM to 1.5, AllowanceClass.SHOULDER to 0.5,
                    AllowanceClass.ARMHOLE to 0.5, AllowanceClass.NECK to 0.25,
                ).mapValues { inches(it.value) },
            ),
        )
        val drafted = TemplateDrafter.bundledPlainDartedBlouse().draft(order)
        return assertIs<DraftResult.Drafted>(drafted, drafted.toString())
    }

    @Test
    fun `rotated start winding and crease subdivisions do not leave an internal cut`() {
        val subdivided = half.copy(
            cutLine = ring(3 to 0, 6 to 0, 6 to -4, 0 to -4, 0 to 0),
            fold = half.fold?.copy(edge = LineUm(point(6, 0), point(0, 0))),
        )
        val flat = ready(unfoldFlatFoldPieces(problem(subdivided))).pieces.single()
        sameRegion(rect(0, -4, 6, 4), flat.cutLine)
    }

    @Test
    fun `real solver distinguishes a half that fits from the whole piece that does not`() = runBlocking<Unit> {
        val solver = BitLayoutSolver()
        val budget = Budget(5_000, 100_000)
        val narrow = problem(half, rect(0, 0, 12, 6)).copy(grid = Um(500))
        assertIs<Verdict.Fits>(solver.decide(narrow.copy(pieces = listOf(half.copy(fold = null))), budget))
        assertIs<Verdict.NoFit>(solver.decide(ready(unfoldFlatFoldPieces(narrow)), budget))
        assertIs<Verdict.Fits>(solver.decide(ready(unfoldFlatFoldPieces(problem(half))), budget))
    }

    @Test
    fun `unfold rejects ambiguous fold contact and unsupported relations`() {
        val p = problem(half)
        val touchingElsewhere = half.copy(cutLine = ring(0 to 0, 0 to -4, 8 to -4, 8 to 0, 7 to -2, 6 to 0))
        val crossing = half.copy(cutLine = ring(0 to 0, 0 to -4, 5 to -4, 7 to 2, 6 to 0))
        val shortMark = half.copy(fold = half.fold?.copy(edge = LineUm(point(0, 0), point(5, 0))))
        for (bad in listOf(
            touchingElsewhere, crossing, shortMark, half.copy(borderEdges = listOf(border)),
            half.copy(pairOf = PieceId("other")),
        )) {
            assertIs<FoldInput.Unsupported>(unfoldFlatFoldPieces(p.copy(pieces = listOf(bad))))
        }
        val link = Link.SameTurn(half.id, PieceId("other"))
        assertIs<FoldInput.Unsupported>(unfoldFlatFoldPieces(p.copy(links = listOf(link))))
    }

    @Test
    fun `verified lengthwise witness is the same exact union as a flat whole piece`() {
        val p = problem(
            half, rect(0, 0, 20, 19), holes = listOf(rect(12, 3, 16, 6)),
            flaws = listOf(rect(14, 11, 17, 15)), guard = 1,
        )
        val found = assertIs<LengthwiseFoldCheck.Verified>(checkFold(p, guard = 1))
        sameRegion(rect(2, 4, 8, 8), found.placedHalf)
        sameRegion(rect(2, 8, 8, 12), found.reflectedHalf)
        sameRegion(rect(2, 4, 8, 12), found.unfoldedCutLine)
        val flat = ready(unfoldFlatFoldPieces(p)).pieces.single().cutLine
        val placedFlat = PolygonUm(flat.vertices.map { PointUm(Um(it.x.value + 2_000), Um(it.y.value + 8_000)) })
        sameRegion(placedFlat, found.unfoldedCutLine)
    }

    @Test
    fun `otherwise identical witness is blocked by a flaw on either layer or a reflected hole`() {
        assertIs<LengthwiseFoldCheck.Verified>(checkFold(problem(half)))
        val lower = rect(4, 5, 5, 6)
        val upper = rect(4, 10, 5, 11)
        for (p in listOf(
            problem(half, flaws = listOf(lower)), problem(half, flaws = listOf(upper)),
            problem(half, holes = listOf(upper)),
        )) {
            val warning = assertIs<LengthwiseFoldCheck.Warning>(checkFold(p))
            assertEquals(LengthwiseFoldCheck.Reason.BLOCKED_LAYER, warning.reason)
        }
    }

    @Test
    fun `reflected half respects a concave cloth restriction and extra guard`() {
        val notch = ring(0 to 0, 20 to 0, 20 to 10, 6 to 10, 6 to 16, 0 to 16)
        assertIs<LengthwiseFoldCheck.Warning>(checkFold(problem(half, notch)))
        val wall = problem(half, rect(0, 0, 20, 13), guard = 1)
        assertIs<LengthwiseFoldCheck.Verified>(checkFold(wall))
        assertIs<LengthwiseFoldCheck.Warning>(checkFold(wall, guard = 1))
    }

    @Test
    fun `unverified fold facts never become a fit`() {
        val p = problem(half)
        assertIs<LengthwiseFoldCheck.Warning>(checkFold(p, at = point(16, 8)))
        assertIs<LengthwiseFoldCheck.Warning>(checkFold(p, at = point(2, 7)))
        assertIs<LengthwiseFoldCheck.Warning>(checkFold(p, turn = Turn.DEG_180, at = point(8, 8)))
        val otherCrease = LineUm(point(0, 8), point(19, 8))
        assertIs<LengthwiseFoldCheck.Warning>(verifyLengthwiseFold(p, otherCrease, Turn.DEG_0, point(2, 8), Um(0)))
        assertIs<LengthwiseFoldCheck.Warning>(checkFold(p.copy(pieces = listOf(half, half.copy(id = PieceId("twin"))))))
        assertIs<LengthwiseFoldCheck.Warning>(checkFold(p.copy(links = listOf(Link.RigidGroup(setOf(half.id))))))
        assertIs<LengthwiseFoldCheck.Warning>(checkFold(p.copy(edgeGuard = emptyList())))
        assertIs<LengthwiseFoldCheck.Warning>(checkFold(problem(half.copy(pairOf = PieceId("twin")))))
        assertIs<LengthwiseFoldCheck.Warning>(checkFold(problem(half.copy(borderEdges = listOf(border)))))
    }

    private val crease = LineUm(point(0, 8), point(20, 8))
    private val border = BorderEdge(LineUm(point(0, -4), point(6, -4)), ClothEdgeId("selvedge"), Um(0))
    private val half = SolvePiece(
        PieceId("panel"), rect(0, -4, 6, 0), setOf(Turn.DEG_0), emptyList(),
        FoldMark(LineUm(point(0, 0), point(6, 0)), listOf(crease)), null,
    )

    private fun checkFold(p: Problem, guard: Int = 0, at: PointUm = point(2, 8), turn: Turn = Turn.DEG_0) =
        verifyLengthwiseFold(p, crease, turn, at, um(guard))

    private fun problem(
        piece: SolvePiece,
        cloth: PolygonUm = rect(0, 0, 20, 16),
        holes: List<PolygonUm> = emptyList(),
        flaws: List<PolygonUm> = emptyList(),
        guard: Int = 0,
    ) = Problem(
        cloth, holes, List(cloth.vertices.size + holes.sumOf { it.vertices.size }) { um(guard) }, flaws,
        emptyList(), PrintRepeat.None, listOf(piece), Um(0), um(1), emptyList(),
    )

    private fun <T> ready(result: FoldInput<T>) = assertIs<FoldInput.Ready<T>>(result).value
    private fun sameRegion(a: PolygonUm, b: PolygonUm) {
        assertTrue(PolygonRegionUm(a).coversWithClearance(PolygonRegionUm(b)))
        assertTrue(PolygonRegionUm(b).coversWithClearance(PolygonRegionUm(a)))
    }
    private fun rect(x0: Int, y0: Int, x1: Int, y1: Int) = ring(x0 to y0, x1 to y0, x1 to y1, x0 to y1)
    private fun ring(vararg coordinates: Pair<Int, Int>) = PolygonUm(coordinates.map { (x, y) -> point(x, y) })
    private fun point(x: Int, y: Int) = PointUm(um(x), um(y))
    private fun um(millimetres: Int) = Um(millimetres * 1_000L)
}
