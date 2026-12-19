package com.onelastcut.core.planning

import com.onelastcut.core.model.Budget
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
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** Authored rectangular tests. The oracle below uses only signed intervals, not fold or geometry predicates. */
class PhysicalFoldReplayPropertyTest {
    @Test
    fun `rectangular witness unfolds into legal placements for every supported scheme`() = runBlocking {
        val random = Random(205)
        for (scheme in listOf(FoldScheme.LENGTHWISE, FoldScheme.GATE, FoldScheme.STRIP_THEN_FOLD)) {
            var verified = 0
            for (index in 0..11) {
                val ox = random.nextInt(-160, 161) * MM
                val oy = random.nextInt(-160, 161) * MM
                val length = 25 * MM
                val width = 20 * MM
                val cloth = Box(ox, oy, ox + length, oy + width)
                fun location(x: Int, y: Int, w: Int, h: Int) =
                    Box(ox + x * MM, oy + y * MM, ox + (x + w) * MM, oy + (y + h) * MM)
                val holes = if (index >= 6 && index % 3 == 1) listOf(location(3, 3, 2, 2)) else emptyList()
                val flaws = if (index >= 6 && index % 3 == 2) listOf(location(20, 16, 2, 2)) else emptyList()
                val guard = if (index >= 6) (index % 2) * 250L else 0L
                val gap = if (index >= 6) (index % 3) * 250L else 0L
                val slip = if (index >= 6) (index % 2) * 250L else 0L
                val sleevePair = setOf(PieceId("left"), PieceId("right"))
                val approved = if (scheme == FoldScheme.LENGTHWISE) listOf(10) else listOf(5, 15)
                val creases = approved.map { y ->
                    LineUm(point(ox, oy + y * MM), point(ox + length, oy + y * MM))
                }
                fun half(id: String, w: Int, h: Int): SolvePiece = SolvePiece(
                    PieceId(id), Box(0, -h * MM, w * MM, 0).polygon(),
                    setOf(Turn.DEG_0, Turn.DEG_180), emptyList(),
                    FoldMark(LineUm(point(0, 0), point(w * MM, 0)), creases), null,
                )
                val bodies = if (scheme == FoldScheme.LENGTHWISE) {
                    listOf(half("front", 9, 4), half("back", 9, 4))
                } else {
                    listOf(half("front", 11, 3), half("back", 11, 3))
                }
                val sleeves = listOf(
                    SolvePiece(
                        PieceId("left"), Box(0, 0, 6 * MM, 5 * MM).polygon(),
                        setOf(Turn.DEG_0), emptyList(), null, PieceId("right"),
                    ),
                    SolvePiece(
                        PieceId("right"), Box(0, -5 * MM, 6 * MM, 0).polygon(),
                        setOf(Turn.DEG_0), emptyList(), null, PieceId("left"),
                    ),
                )
                val pieces = if (scheme == FoldScheme.STRIP_THEN_FOLD) bodies + sleeves else bodies
                val problem = Problem(
                    cloth.polygon(), holes.map(Box::polygon), List(4 * (1 + holes.size)) { Um(guard) },
                    flaws.map(Box::polygon), emptyList(), PrintRepeat.None, pieces, Um(gap), Um(5 * MM), emptyList(),
                )
                val witness = searchPhysicalFold(problem, scheme, Um(slip), Budget(2_000, 4_000), sleevePair)
                if (index < 6) assertIs<PhysicalFoldSearch.Verified>(witness, "missing $scheme control: $witness")
                if (witness is PhysicalFoldSearch.Verified) {
                    assertEquals(scheme, witness.scheme)
                    verify(witness, pieces, cloth, holes, flaws, guard + slip, slip, gap)
                    verified++
                }
            }
            assertTrue(verified >= 6, "insufficient non-vacuous witnesses for $scheme: $verified")
        }
    }

    private fun verify(
        result: PhysicalFoldSearch.Verified,
        pieces: List<SolvePiece>,
        cloth: Box,
        holes: List<Box>,
        flaws: List<Box>,
        edgeGuard: Long,
        slip: Long,
        gap: Long,
    ) {
        val uncut = pieces.associateBy { it.id }.toMutableMap()
        val accepted = mutableListOf<Box>()
        fun admit(id: PieceId, turn: Turn, at: PointUm, returned: PolygonUm, fold: Boolean): Box {
            val piece = uncut.remove(id) ?: error("unknown or repeated piece $id")
            assertTrue(turn in piece.turns)
            val shape = Box.of(piece.cutLine)
            val extent = if (fold) shape.copy(top = -shape.bottom) else shape
            val expected = extent.placed(turn, at)
            assertEquals(expected, Box.of(returned))
            assertEquals(expected.areaTwice(), returned.areaTwice())
            assertTrue(cloth.inset(edgeGuard).contains(expected))
            assertTrue(holes.all { expected.separatedFrom(it, edgeGuard) })
            assertTrue(flaws.all { expected.separatedFrom(it, slip) })
            assertTrue(accepted.all { expected.separatedFrom(it, gap) })
            accepted += expected
            return expected
        }
        for (zone in result.zones) {
            val crease = zone.crease.from.y.value
            val x0 = min(zone.crease.from.x.value, zone.crease.to.x.value)
            val x1 = max(zone.crease.from.x.value, zone.crease.to.x.value)
            val split = result.stripBoundaryX?.value
            assertEquals(crease, zone.crease.to.y.value)
            for ((id, turn, at, cut) in zone.placements) {
                val original = uncut.getValue(id)
                val authoredHalf = Box.of(original.cutLine).placed(turn, at)
                val reflectedHalf = authoredHalf.reflectedAt(crease)
                val approval = original.fold!!.onto.single { it.from.y.value == crease }
                assertEquals(crease, approval.to.y.value)
                assertEquals(cloth.left, approval.from.x.value)
                assertEquals(cloth.right, approval.to.x.value)
                assertEquals(crease, at.y.value)
                val whole = admit(id, turn, at, cut.unfoldedCutLine, fold = true)
                assertEquals(4, cut.placedHalf.vertices.size)
                assertEquals(4, cut.reflectedHalf.vertices.size)
                assertEquals(authoredHalf.polygon().vertices.toSet(), cut.placedHalf.vertices.toSet())
                assertEquals(reflectedHalf.polygon().vertices.toSet(), cut.reflectedHalf.vertices.toSet())
                assertEquals(authoredHalf.areaTwice(), cut.placedHalf.areaTwice())
                assertEquals(reflectedHalf.areaTwice(), cut.reflectedHalf.areaTwice())
                assertEquals(
                    authoredHalf.copy(
                        bottom = min(authoredHalf.bottom, reflectedHalf.bottom),
                        top = max(authoredHalf.top, reflectedHalf.top),
                    ),
                    whole,
                )
                assertTrue(whole.left >= x0 && whole.right <= x1)
                if (split != null) assertTrue(whole.right <= split - slip || whole.left >= split + slip)
            }
            for (pair in zone.pairs) {
                val (front, back) = pair
                assertEquals(uncut.getValue(front.pieceId).pairOf, back.pieceId)
                assertEquals(front.turn, back.turn)
                val a = admit(front.pieceId, front.turn, front.at, front.cut, fold = false)
                val b = admit(back.pieceId, back.turn, back.at, back.cut, fold = false)
                assertEquals(a.reflectedAt(crease), b)
                assertTrue(a.left >= x0 && a.right <= x1)
                if (split != null) assertTrue(a.right <= split - slip || a.left >= split + slip)
            }
        }
        assertTrue(uncut.isEmpty(), "placed piece counts must match the original order")
    }

    private data class Box(val left: Long, val bottom: Long, val right: Long, val top: Long) {
        fun polygon() = PolygonUm(
            listOf(point(left, bottom), point(right, bottom), point(right, top), point(left, top)),
        )
        fun inset(margin: Long) = Box(left + margin, bottom + margin, right - margin, top - margin)
        fun contains(other: Box) =
            left <= other.left && bottom <= other.bottom && right >= other.right && top >= other.top

        fun separatedFrom(other: Box, clearance: Long): Boolean {
            val dx = max(left, other.left) - min(right, other.right)
            val dy = max(bottom, other.bottom) - min(top, other.top)
            if (dx < 0 && dy < 0) return false
            val x = max(0, dx)
            val y = max(0, dy)
            return x * x + y * y >= clearance * clearance
        }

        fun placed(turn: Turn, at: PointUm): Box {
            val x = at.x.value
            val y = at.y.value
            return when (turn) {
                Turn.DEG_0 -> Box(x + left, y + bottom, x + right, y + top)
                Turn.DEG_180 -> Box(x - right, y - top, x - left, y - bottom)
                else -> error("unsupported turn $turn")
            }
        }

        fun areaTwice() = 2 * (right - left) * (top - bottom)
        fun reflectedAt(y: Long) = copy(bottom = 2 * y - top, top = 2 * y - bottom)

        companion object {
            fun of(p: PolygonUm) = Box(
                p.vertices.minOf { it.x.value }, p.vertices.minOf { it.y.value },
                p.vertices.maxOf { it.x.value }, p.vertices.maxOf { it.y.value },
            )
        }
    }

    private fun PolygonUm.areaTwice() = kotlin.math.abs(
        vertices.indices.sumOf { i ->
            val a = vertices[i]
            val b = vertices[(i + 1) % vertices.size]
            a.x.value * b.y.value - a.y.value * b.x.value
        },
    )

    private companion object {
        const val MM = 1_000L
        fun point(x: Long, y: Long) = PointUm(Um(x), Um(y))
    }
}
