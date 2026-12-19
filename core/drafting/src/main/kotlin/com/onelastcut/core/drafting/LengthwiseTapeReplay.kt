package com.onelastcut.core.drafting

import com.onelastcut.core.geometry.OffsetResult
import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.coversWithClearance
import com.onelastcut.core.geometry.isSeparatedFrom
import com.onelastcut.core.geometry.offset
import com.onelastcut.core.model.LineUm
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.TapeDistance
import com.onelastcut.core.model.TapeUnit
import com.onelastcut.core.model.Um

/** Approved, complete physical edges in the original, unfolded cloth frame. */
internal data class LengthwiseReferences(val nearSelvedge: LineUm, val farSelvedge: LineUm, val border: LineUm)

/** Already placed, with the exact cut-edge witness, on the stationary half of the original cloth. */
internal data class PlacedFoldHalf(val seam: PolygonUm, val cut: PolygonUm, val foldEdge: LineUm)

/** Measure the same fold depth inward from each selvedge before bringing the far edge over the near edge. */
internal data class LengthwiseTape(val foldDepth: TapeDistance, val panels: List<FoldHalfTape>)

/**
 * Anchor from border then crease. Path offsets from anchor, along the crease and toward the selvedge.
 * Never close a path.
 */
internal data class FoldHalfTape(
    val anchor: List<TapeDistance>,
    val seam: List<List<TapeDistance>>,
    val cut: List<List<TapeDistance>>,
)

/**
 * Geometry-only replay, not a GuidanceBuilder or an authentication of a planning witness. The caller
 * supplies already matched, placed seam and cut rings, the original cloth and grown flaws, and a
 * guard at least as large as every original outer/hole edge guard. The far selvedge moves onto the
 * near selvedge. Both layers must support the reference work area. Mark all paths before cutting.
 */
internal fun replayLengthwiseTape(
    cloth: PolygonRegionUm,
    grownFlaws: List<PolygonUm>,
    references: LengthwiseReferences,
    fold: LineUm,
    panels: List<PlacedFoldHalf>,
    guard: Um,
    gap: Um,
): LengthwiseTape? {
    if (panels.size !in 1..32 || guard.value !in 1..LIMIT || gap.value !in 1..LIMIT ||
        cloth.holes.size + grownFlaws.size > 64 || !cloth.valid()
    ) {
        return null
    }
    val flaws = grownFlaws.map { PolygonRegionUm(it).takeIf(PolygonRegionUm::valid) ?: return null }
    val (length, width) = cloth.outer.rectangularExtent() ?: return null
    val crease = width / 2
    if (width % 2L != 0L || !references.nearSelvedge.joins(point(0, 0), point(length, 0)) ||
        !references.farSelvedge.joins(point(0, width), point(length, width)) ||
        !references.border.joins(point(0, 0), point(0, width)) ||
        !fold.joins(point(0, crease), point(length, crease))
    ) {
        return null
    }
    // A rounded crease changes selvedge alignment. Only exact midpoints can be spoken.
    val foldDepth = exactTape(crease) ?: return null
    val original = mutableListOf<PolygonRegionUm>()
    val marked = mutableListOf<PolygonRegionUm>()
    val tapes = panels.map { panel ->
        val seam = panel.seam.openAtCrease(crease) ?: return null
        val cut = panel.cut.openAtCrease(crease) ?: return null
        if (!panel.foldEdge.joins(cut.first(), cut.last())) return null
        val x = cut.minOf { it.x.value }
        val roundedX = (x + EIGHTH / 2) / EIGHTH * EIGHTH
        val anchor = listOf(exactTape(roundedX) ?: return null, TapeDistance(0, TapeUnit.EIGHTH_INCH))
        fun offsets(path: List<PointUm>): List<List<TapeDistance>>? = path.map {
            listOf(exactTape(it.x.value - x) ?: return null, exactTape(crease - it.y.value) ?: return null)
        }
        val tape = FoldHalfTape(anchor, offsets(seam) ?: return null, offsets(cut) ?: return null)
        fun replay(path: List<List<TapeDistance>>) = path.map { (along, across) ->
            point((anchor[0].count.toLong() + along.count) * EIGHTH, crease - across.count * EIGHTH)
        }
        fun verify(cutPath: List<PointUm>, seamPath: List<PointUm>, others: MutableList<PolygonRegionUm>): Boolean {
            val toX = cutPath.maxOf { it.x.value }
            val lowY = cutPath.minOf { it.y.value }
            val workArea = PolygonRegionUm(rectangle(0, lowY, toX, width - lowY))
            val wholeCut = cutPath.unfold(crease)
            val wholeSeam = seamPath.unfold(crease)
            if (!workArea.valid() || !wholeCut.valid() || !wholeSeam.valid() ||
                !cloth.coversWithClearance(workArea) ||
                // Work-area coverage allows boundary contact. A tape path along a hole is ambiguous.
                cloth.holes.any { !PolygonRegionUm(it).isSeparatedFrom(workArea, Um(1)) } ||
                !wholeCut.coversWithClearance(wholeSeam) || !cloth.coversWithClearance(wholeCut, guard) ||
                flaws.any { !it.isSeparatedFrom(wholeCut, Um(1)) } || others.any { !it.isSeparatedFrom(wholeCut, gap) }
            ) {
                return false
            }
            others += wholeCut
            return true
        }
        if (!verify(cut, seam, original) || !verify(replay(tape.cut), replay(tape.seam), marked)) return null
        tape
    }
    return LengthwiseTape(foldDepth, tapes)
}

private fun PolygonUm.openAtCrease(crease: Long): List<PointUm>? {
    if (!PolygonRegionUm(this).valid() || vertices.any { it.x.value < 0 || it.y.value !in 0..crease }) return null
    val contacts = vertices.indices.filter { vertices[it].y.value == crease }
    if (contacts.size != 2) return null
    val (a, b) = contacts
    val start = when {
        b == a + 1 -> b
        a == 0 && b == vertices.lastIndex -> a
        else -> return null
    }
    val path = vertices.drop(start) + vertices.take(start)
    return if (path.first().x.value < path.last().x.value) path else path.asReversed()
}

private fun List<PointUm>.unfold(crease: Long): PolygonRegionUm = PolygonRegionUm(
    PolygonUm(this + subList(1, lastIndex).asReversed().map { point(it.x.value, 2 * crease - it.y.value) }),
)

private fun PolygonUm.rectangularExtent(): Pair<Long, Long>? {
    val length = vertices.maxOf { it.x.value }
    val width = vertices.maxOf { it.y.value }
    if (vertices.size != 4 || length <= 0 || width <= 0) return null
    val ring = rectangle(0, 0, length, width).vertices
    if (vertices.toSet() != ring.toSet()) return null
    if (vertices.indices.any { i ->
            val a = vertices[i]
            val b = vertices[(i + 1) % vertices.size]
            a.x != b.x && a.y != b.y
        }
    ) {
        return null
    }
    return length to width
}

private fun LineUm.joins(a: PointUm, b: PointUm) = (from == a && to == b) || (from == b && to == a)

private fun rectangle(x0: Long, y0: Long, x1: Long, y1: Long) =
    PolygonUm(listOf(point(x0, y0), point(x1, y0), point(x1, y1), point(x0, y1)))

private fun point(x: Long, y: Long) = PointUm(Um(x), Um(y))

private fun PolygonRegionUm.valid() = (listOf(outer) + holes).all { ring ->
    ring.vertices.size in 3..256 && ring.vertices.toSet().size == ring.vertices.size &&
        ring.vertices.all { it.x.value in -LIMIT..LIMIT && it.y.value in -LIMIT..LIMIT }
} && offset(Um(0)) is OffsetResult.Offset

private fun exactTape(value: Long): TapeDistance? =
    if (value in 0..LIMIT &&
        value % EIGHTH == 0L
    ) {
        TapeDistance((value / EIGHTH).toInt(), TapeUnit.EIGHTH_INCH)
    } else {
        null
    }

private const val EIGHTH = 3175L
private const val LIMIT = 100_000_000L
