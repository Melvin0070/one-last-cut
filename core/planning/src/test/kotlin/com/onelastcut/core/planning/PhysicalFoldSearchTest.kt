package com.onelastcut.core.planning

import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.coversWithClearance
import com.onelastcut.core.geometry.isSeparatedFrom
import com.onelastcut.core.model.BorderEdge
import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.ClothEdgeId
import com.onelastcut.core.model.FoldMark
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.LineUm
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.SolvePiece
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class PhysicalFoldSearchTest {
    @Test
    fun `lengthwise considers only approved five millimetre crease alternatives`() = runBlocking<Unit> {
        val source = half("body", 20, 10, 50)
        fun withCreases(vararg y: Int): Problem {
            val fold = source.fold!!.copy(onto = y.map { line(0, it, 50) })
            return problem(50, 40, listOf(source.copy(fold = fold))).copy(grid = mm(5))
        }

        val offCentre = withCreases(25)
        val result = assertIs<PhysicalFoldSearch.Verified>(
            searchPhysicalFold(offCentre, FoldScheme.LENGTHWISE, Um(0), budget),
        )
        assertEquals(mm(25), result.zones.single().crease.from.y)
        replay(offCentre, result)

        val choices = assertIs<PhysicalFoldSearch.Verified>(
            searchPhysicalFold(withCreases(30, 20, 15), FoldScheme.LENGTHWISE, Um(0), budget),
        )
        assertEquals(mm(20), choices.zones.single().crease.from.y)
        assertIs<PhysicalFoldSearch.Warning>(
            searchPhysicalFold(withCreases(18), FoldScheme.LENGTHWISE, Um(0), budget),
        )
        assertEquals(
            PhysicalFoldSearch.Warning(LengthwiseFoldLayout.Reason.BUDGET_EXHAUSTED),
            searchPhysicalFold(offCentre, FoldScheme.LENGTHWISE, Um(0), Budget(10_000, 1)),
        )
    }

    @Test
    fun `invalid fold environment is refused before any crease can become a miss`() = runBlocking<Unit> {
        val pair = sleeves()
        val base = problem(16, 16, listOf(half("body", 10, 3, 16)) + pair)
        val sleeveIds = pair.map { it.id }.toSet()
        val invalid = listOf(
            base to Um(-1),
            base.copy(edgeGuard = emptyList()) to Um(0),
            base.copy(edgeGuard = listOf(Um(-1), Um(0), Um(0), Um(0))) to Um(0),
        )
        for (scheme in listOf(FoldScheme.LENGTHWISE, FoldScheme.GATE, FoldScheme.STRIP_THEN_FOLD)) {
            for ((bad, slip) in invalid) {
                assertEquals(
                    PhysicalFoldSearch.Warning(LengthwiseFoldLayout.Reason.UNSUPPORTED_INPUT),
                    searchPhysicalFold(bad, scheme, slip, budget, sleevePair = sleeveIds),
                )
            }
        }
    }

    @Test
    fun `gate uses both distinct folds whereas one full fold has no witness`() = runBlocking<Unit> {
        val p = problem(12, 16, listOf(half("a", 8, 3, 12), half("b", 8, 3, 12)))
        assertIs<PhysicalFoldSearch.Warning>(searchPhysicalFold(p, FoldScheme.LENGTHWISE, Um(0), budget))
        val gate = assertIs<PhysicalFoldSearch.Verified>(searchPhysicalFold(p, FoldScheme.GATE, Um(0), budget))
        assertEquals(
            setOf(mm(4), mm(12)),
            gate.zones.filter {
                it.placements.isNotEmpty()
            }.map { it.crease.from.y }.toSet(),
        )
        // The two selvedges fold inward, so the marked faces are on opposite sides of their creases.
        val left = gate.zones.single { it.crease.from.y == mm(4) }.placements.single()
        val right = gate.zones.single { it.crease.from.y == mm(12) }.placements.single()
        assertEquals(Turn.DEG_180, left.turn)
        assertEquals(Turn.DEG_0, right.turn)
        replay(p, gate)
    }

    @Test
    fun `a strip reserves actual cloth for its two sleeves and leaves a gate for the body`() = runBlocking<Unit> {
        val pair = sleeves()
        val p = problem(16, 16, listOf(half("a", 10, 3, 16), half("b", 10, 3, 16)) + pair)
        assertIs<PhysicalFoldSearch.Warning>(searchPhysicalFold(p, FoldScheme.GATE, Um(0), budget))
        val strip = assertIs<PhysicalFoldSearch.Verified>(
            searchPhysicalFold(p, FoldScheme.STRIP_THEN_FOLD, Um(0), budget, sleevePair = pair.map { it.id }.toSet()),
        )
        assertEquals(FoldScheme.GATE, strip.remainderScheme)
        assertEquals(mm(6), strip.stripBoundaryX)
        assertEquals(
            pair.map {
                it.id
            }.toSet(),
            strip.zones.first().pairs.single().let { setOf(it.front.pieceId, it.back.pieceId) },
        )
        replay(p, strip)
        assertIs<PhysicalFoldSearch.Warning>(searchPhysicalFold(p, FoldScheme.STRIP_THEN_FOLD, Um(0), budget))
        assertIs<PhysicalFoldSearch.Warning>(
            searchPhysicalFold(
                p, FoldScheme.STRIP_THEN_FOLD, Um(0), Budget(10_000, 1),
                sleevePair = pair.map {
                    it.id
                }.toSet(),
            ),
        )
    }

    @Test
    fun `a flaw in an outer flap blocks the inner marked face and no crease is invented`() = runBlocking<Unit> {
        val a = half("a", 12, 4, 12)
        val b = half("b", 12, 4, 12)
        val p = problem(12, 16, listOf(a, b)).copy(flaws = listOf(rect(2, 1, 3, 2)))
        assertIs<PhysicalFoldSearch.Warning>(searchPhysicalFold(p, FoldScheme.GATE, Um(0), budget))
        val noGate = problem(12, 16, listOf(a.copy(fold = a.fold!!.copy(onto = listOf(line(0, 8, 12)))), b))
        // Both can only fit on different sides, and the first has approved neither gate crease.
        assertIs<PhysicalFoldSearch.Warning>(searchPhysicalFold(noGate, FoldScheme.GATE, Um(0), budget))
    }

    @Test
    fun `gate cannot ignore holes original edge guards or active border rules`() = runBlocking<Unit> {
        val a = half("a", 12, 4, 12)
        val b = half("b", 12, 4, 12)
        val p = problem(12, 16, listOf(a, b))
        assertIs<PhysicalFoldSearch.Verified>(searchPhysicalFold(p, FoldScheme.GATE, Um(0), budget))
        val blocked = p.copy(holes = listOf(rect(2, 1, 3, 2)), edgeGuard = List(8) { Um(0) })
        val guarded = p.copy(edgeGuard = listOf(Um(1), Um(0), Um(0), Um(0)))
        for (changed in listOf(blocked, guarded)) {
            assertEquals(
                PhysicalFoldSearch.Warning(LengthwiseFoldLayout.Reason.NO_WITNESS),
                searchPhysicalFold(changed, FoldScheme.GATE, Um(0), budget),
            )
        }
        val border = BorderEdge(line(0, -4, 12), ClothEdgeId("selvedge"), Um(0))
        val bordered = p.copy(pieces = listOf(a.copy(borderEdges = listOf(border)), b))
        assertEquals(
            PhysicalFoldSearch.Warning(LengthwiseFoldLayout.Reason.UNSUPPORTED_INPUT),
            searchPhysicalFold(bordered, FoldScheme.GATE, Um(0), budget),
        )
    }

    private fun replay(p: Problem, layout: PhysicalFoldSearch.Verified) {
        val cuts = layout.zones.flatMap { zone ->
            zone.placements.map { it.pieceId to it.cut.unfoldedCutLine } + zone.pairs.flatMap {
                listOf(it.front.pieceId to it.front.cut, it.back.pieceId to it.back.cut)
            }
        }
        assertEquals(p.pieces.map { it.id }.sortedBy { it.value }, cuts.map { it.first }.sortedBy { it.value })
        val regions = cuts.map { PolygonRegionUm(it.second) }
        for ((i, region) in regions.withIndex()) {
            assertTrue(PolygonRegionUm(p.cloth, p.holes).coversWithClearance(region))
            assertTrue(p.flaws.all { PolygonRegionUm(it).isSeparatedFrom(region) })
            assertTrue(regions.take(i).all { it.isSeparatedFrom(region, p.pieceGap) })
        }
    }

    private fun half(id: String, length: Int, depth: Int, clothLength: Int) = SolvePiece(
        PieceId(id), rect(0, -depth, length, 0), setOf(Turn.DEG_0, Turn.DEG_180), emptyList(),
        FoldMark(line(0, 0, length), listOf(4, 8, 12).map { line(0, it, clothLength) }), null,
    )

    private fun sleeves() = listOf(
        SolvePiece(PieceId("s1"), rect(0, 0, 6, 5), setOf(Turn.DEG_0), emptyList(), null, PieceId("s2")),
        SolvePiece(PieceId("s2"), rect(0, -5, 6, 0), setOf(Turn.DEG_0), emptyList(), null, PieceId("s1")),
    )

    private fun problem(length: Int, width: Int, pieces: List<SolvePiece>) = Problem(
        rect(0, 0, length, width), emptyList(), List(4) { Um(0) }, emptyList(), emptyList(), PrintRepeat.None,
        pieces, Um(0), mm(2), emptyList(),
    )

    private fun rect(x0: Int, y0: Int, x1: Int, y1: Int) =
        PolygonUm(listOf(point(x0, y0), point(x1, y0), point(x1, y1), point(x0, y1)))

    private fun line(x0: Int, y: Int, x1: Int) = LineUm(point(x0, y), point(x1, y))
    private fun point(x: Int, y: Int) = PointUm(mm(x), mm(y))
    private fun mm(value: Int) = Um(value * 1_000L)
    private val budget = Budget(10_000, 30_000)
}
