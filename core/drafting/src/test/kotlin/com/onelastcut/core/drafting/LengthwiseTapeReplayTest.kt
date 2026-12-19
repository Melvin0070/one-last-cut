package com.onelastcut.core.drafting

import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.model.LineUm
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.TapeDistance
import com.onelastcut.core.model.TapeUnit
import com.onelastcut.core.model.Um
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class LengthwiseTapeReplayTest {
    @Test
    fun `tape replays an open cut from crease and border and unfolds to the exact translated contour`() {
        val marks = assertNotNull(replay(panels = listOf(panel(1588))))
        assertEquals(20, marks.foldDepth.count)
        assertEquals(TapeUnit.EIGHTH_INCH, marks.foldDepth.unit)
        val tape = marks.panels.single()
        assertEquals(listOf(5, 0), tape.anchor.map { it.count })
        val crease = marks.foldDepth.count * 3175L
        fun read(path: List<List<TapeDistance>>) = path.map { pair ->
            assertEquals(2, pair.size)
            assertEquals(List(2) { TapeUnit.EIGHTH_INCH }, pair.map { it.unit })
            val (along, across) = pair.zip(tape.anchor).map { (offset, anchor) ->
                (offset.count + anchor.count) * 3175L
            }
            p(along, crease - across)
        }
        val cut = read(tape.cut)
        assertEquals(listOf(q(5, 20), q(5, 16), q(7, 12), q(11, 12), q(11, 20)), cut)
        assertEquals(listOf(q(6, 20), q(6, 16), q(8, 13), q(10, 13), q(10, 20)), read(tape.seam))
        val unfolded = cut + cut.drop(1).dropLast(1).asReversed().map { p(it.x.value, 2 * crease - it.y.value) }
        assertEquals(
            listOf(q(5, 20), q(5, 16), q(7, 12), q(11, 12), q(11, 20), q(11, 28), q(7, 28), q(5, 24)),
            unfolded,
        )
    }

    @Test
    fun `reversing references and cycling the cut ring does not change the tape path`() {
        fun LineUm.reversed() = LineUm(to, from)
        val original = panel(1587)
        val cut = original.cut.vertices.reversed()
        val rotated = original.copy(
            seam = PolygonUm(original.seam.vertices.reversed()),
            cut = PolygonUm(cut.drop(1) + cut.take(1)),
            foldEdge = original.foldEdge.reversed(),
        )
        val expected = assertNotNull(replay(panels = listOf(original)))
        assertEquals(4, expected.panels.single().anchor.first().count)
        assertEquals(
            expected,
            replay(
                panels = listOf(rotated),
                refs = LengthwiseReferences(
                    refs.nearSelvedge.reversed(), refs.farSelvedge.reversed(), refs.border.reversed(),
                ),
                fold = LineUm(q(30, 20), q(0, 20)),
            ),
        )
    }

    @Test
    fun `refuses an unregistered reference or crease and a midpoint not representable on tape`() {
        assertNull(replay(refs = refs.copy(border = LineUm(q(0, 0), q(0, 20)))))
        assertNull(replay(refs = refs.copy(farSelvedge = LineUm(q(0, 40), q(29, 40)))))
        assertNull(replay(fold = LineUm(q(1, 20), q(30, 20))))
        val wider = rectangle(q(0, 0), p(30 * 3175L, 40 * 3175L + 2))
        val widerRefs = refs.copy(
            farSelvedge = LineUm(wider.vertices[3], wider.vertices[2]),
            border = LineUm(wider.vertices[0], wider.vertices[3]),
        )
        assertNull(replay(outer = wider, refs = widerRefs, fold = LineUm(p(0, 63_501), p(95_250, 63_501))))
    }

    @Test
    fun `refuses ambiguous fold contact, mismatched edges, and inexact shape offsets`() {
        val panel = panel()
        assertNull(replay(panels = listOf(panel.copy(foldEdge = LineUm(q(5, 20), q(10, 20))))))
        assertNull(replay(panels = listOf(panel.copy(cut = PolygonUm(panel.cut.vertices + q(7, 20))))))
        val offTape = panel.cut.vertices.toMutableList().apply { this[2] = p(6 * 3175L + 1, 12 * 3175L) }
        assertNull(replay(panels = listOf(panel.copy(cut = PolygonUm(offTape)))))
    }

    @Test
    fun `clearance is checked before and after rounding including the reflected layer`() {
        assertNull(replay(panels = listOf(panel(1588)), guard = Um(4 * 3175L + 1589)))
        assertNotNull(replay(panels = listOf(panel(1587)), guard = Um(4 * 3175L)))
        assertNull(replay(panels = listOf(panel(1587)), guard = Um(4 * 3175L + 1)))
        val reflectedContact = rectangle(p(15_875 + 6 * 3175L, 28 * 3175L), q(12, 29))
        assertNotNull(replay(flaws = listOf(reflectedContact)))
        assertNull(replay(panels = listOf(panel(1588)), flaws = listOf(reflectedContact)))
    }

    @Test
    fun `rounding may consume the inter-piece gap and holes block tape on either layer`() {
        assertNotNull(replay(panels = listOf(panel(), panel(0, 12)), gap = Um(3175)))
        assertNotNull(replay(panels = listOf(panel(1588), panel(1587, 12)), gap = Um(3175)))
        assertNull(replay(panels = listOf(panel(1588), panel(1587, 12)), gap = Um(4000)))
        assertNull(replay(panels = listOf(panel(), panel(0, 10)), gap = Um(0)))
        assertNull(replay(holes = listOf(rectangle(q(1, 22), q(2, 24)))))
        assertNull(replay(holes = listOf(rectangle(q(1, 28), q(2, 29)))))
        // Original tape area ends at x = 10 eighths plus 1588 μm. The replay touches this hole.
        val roundedWorkAreaContact = rectangle(q(11, 12), q(12, 13))
        val panel = panel(1588)
        val inset = panel.cut.vertices.toMutableList().apply { this[3] = this[3].copy(x = Um(this[3].x.value - 3175)) }
        val tapered = panel.copy(cut = PolygonUm(inset))
        assertNotNull(replay(panels = listOf(tapered)))
        assertNull(replay(panels = listOf(tapered), holes = listOf(roundedWorkAreaContact), guard = Um(1)))
        assertNotNull(replay(flaws = listOf(rectangle(q(1, 22), q(2, 24)))))
    }

    private fun replay(
        panels: List<PlacedFoldHalf> = listOf(panel()),
        outer: PolygonUm = rectangle(q(0, 0), q(30, 40)),
        refs: LengthwiseReferences = this.refs,
        fold: LineUm = LineUm(q(0, 20), q(30, 20)),
        holes: List<PolygonUm> = emptyList(),
        flaws: List<PolygonUm> = emptyList(),
        gap: Um = Um(3175),
        guard: Um = Um(3175),
    ) = replayLengthwiseTape(PolygonRegionUm(outer, holes), flaws, refs, fold, panels, guard, gap)

    private val refs = LengthwiseReferences(
        LineUm(q(0, 0), q(30, 0)), LineUm(q(0, 40), q(30, 40)), LineUm(q(0, 0), q(0, 40)),
    )

    private fun panel(dx: Long = 0, left: Long = 4): PlacedFoldHalf {
        fun at(x: Long, y: Long) = p((left + x) * 3175 + dx, y * 3175)
        val cut = listOf(at(0, 20), at(0, 16), at(2, 12), at(6, 12), at(6, 20))
        val seam = listOf(at(1, 20), at(1, 16), at(3, 13), at(5, 13), at(5, 20))
        return PlacedFoldHalf(PolygonUm(seam), PolygonUm(cut), LineUm(cut.first(), cut.last()))
    }

    private fun p(x: Long, y: Long) = PointUm(Um(x), Um(y))
    private fun q(x: Long, y: Long) = p(x * 3175, y * 3175)
    private fun rectangle(a: PointUm, b: PointUm) = PolygonUm(listOf(a, PointUm(b.x, a.y), b, PointUm(a.x, b.y)))
}
