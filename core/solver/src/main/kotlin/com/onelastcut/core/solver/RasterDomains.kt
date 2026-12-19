package com.onelastcut.core.solver

import com.onelastcut.core.geometry.CellBits
import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.RasterBuild
import com.onelastcut.core.geometry.RasterCheck
import com.onelastcut.core.geometry.RasterFlaw
import com.onelastcut.core.geometry.RasterGrid
import com.onelastcut.core.geometry.TransformResult
import com.onelastcut.core.geometry.TransformUm
import com.onelastcut.core.geometry.coversWithClearance
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VecUm
import java.lang.Math.floorDiv
import java.math.BigInteger

internal data class Run(val y: Int, val first: Int, val last: Int)

internal class Shape(val index: Int, val turn: Turn, val region: PolygonRegionUm, val mask: List<Run>) {
    fun regionAt(x: Int, y: Int, h: Long): PolygonRegionUm =
        (TransformUm(translation = shift(x, y, h)).apply(region) as TransformResult.Success).value
}

internal data class Anchor(val shape: Shape, val x: Int, val y: Int) {
    fun at(h: Long) = PointUm(Um(x * h), Um(y * h))
}

private class Window(x0: Long, x1: Long, y0: Long, y1: Long) {
    val xs = x0.toInt()..x1.toInt()
    val ys = y0.toInt()..y1.toInt()

    init {
        val cols = (x1 - x0 + 1).coerceAtLeast(0)
        val rows = (y1 - y0 + 1).coerceAtLeast(0)
        requireSolver(cols <= CELL_CAP && rows <= CELL_CAP && cols * rows <= CELL_CAP, "Grid window cap")
    }
}

private class Bounds(ring: PolygonUm) {
    val x0 = ring.vertices.minOf { it.x.value }
    val x1 = ring.vertices.maxOf { it.x.value }
    val y0 = ring.vertices.minOf { it.y.value }
    val y1 = ring.vertices.maxOf { it.y.value }

    fun cells(h: Long, inset: Long = 0) = Window(
        ceilDiv(x0 + inset, h), floorDiv(x1 - inset, h) - 1,
        ceilDiv(y0 + inset, h), floorDiv(y1 - inset, h) - 1,
    )

    fun anchors(shape: Bounds, h: Long, pad: Long) = Window(
        ceilDiv(x0 - shape.x0 - pad, h), floorDiv(x1 - shape.x1 + pad, h),
        ceilDiv(y0 - shape.y0 - pad, h), floorDiv(y1 - shape.y1 + pad, h),
    )
}

private fun ceilDiv(n: Long, d: Long) = -floorDiv(-n, d)
private fun shift(x: Int, y: Int, h: Long) = VecUm(Um(x * h), Um(y * h))

private fun cell(x: Int, y: Int, h: Long, pad: Long = 0): PolygonRegionUm {
    val x0 = x * h - pad
    val y0 = y * h - pad
    val x1 = (x + 1) * h + pad
    val y1 = (y + 1) * h + pad
    fun point(a: Long, b: Long) = PointUm(Um(a), Um(b))
    return PolygonRegionUm(PolygonUm(listOf(point(x0, y0), point(x1, y0), point(x1, y1), point(x0, y1))))
}

internal class RasterDomains(private val input: Inputs, private val kind: GridKind) {
    private val h = input.h
    private val snap = (h + 1) / 2
    private val grid = RasterGrid(origin, Um(h))
    private val bounds = Bounds(input.problem.cloth)
    private var nextShape = 0
    private var totalAnchors = 0

    fun build(): List<Domain> {
        val freeWindow = bounds.cells(h)
        val cautious = if (kind == GridKind.CAUTIOUS) {
            grid.cloth(
                input.cloth, input.outerGuards, input.holeGuards,
                input.flaws.map { RasterFlaw(it, Um(0)) },
            ).valueOrEmpty()
        } else {
            null
        }
        input.limit.poll()
        val generous = if (kind == GridKind.GENEROUS) {
            val words = Coordinates(freeWindow)
            for (y in freeWindow.ys) {
                for (x in freeWindow.xs) {
                    input.limit.poll()
                    if (input.acceptsRelaxed(cell(x, y, h))) words.add(x, y)
                }
            }
            words
        } else {
            null
        }
        return input.problem.pieces.mapIndexed { index, piece ->
            val anchors = buildList {
                for (turn in piece.turns.sortedBy { it.ordinal }) {
                    input.limit.poll()
                    if (kind == GridKind.CAUTIOUS && cautious == null) continue
                    val ring = (TransformUm(turn).apply(piece.cutLine) as TransformResult.Success).value
                    val region = PolygonRegionUm(ring)
                    val box = Bounds(ring)
                    val window = bounds.anchors(box, h, if (kind == GridKind.GENEROUS) snap else 0)
                    if (window.xs.isEmpty() || window.ys.isEmpty()) continue
                    val raster = if (kind == GridKind.CAUTIOUS) {
                        // T-104 allocates both windows before returning. Refuse overly large work up front.
                        val reach = (input.problem.pieceGap.value + 1) / 2
                        Window(
                            ceilDiv(box.x0 - reach, h) - 1, floorDiv(box.x1 + reach, h),
                            ceilDiv(box.y0 - reach, h) - 1, floorDiv(box.y1 + reach, h),
                        )
                        grid.piece(region, input.problem.pieceGap).valueOrEmpty()
                            ?: throw Refusal("Cautious piece raster was empty")
                    } else {
                        null
                    }
                    val mask = when (kind) {
                        GridKind.CAUTIOUS -> checkNotNull(raster).pairMask.runs(h)
                        GridKind.GENEROUS -> box.cells(h, snap).let { core ->
                            runs(core.xs, core.ys) { x, y -> region.coversWithClearance(cell(x, y, h, snap)) }
                        }
                        GridKind.EXACT -> emptyList()
                    }
                    val shape = Shape(nextShape++, turn, region, mask)
                    for (y in window.ys) {
                        for (x in window.xs) {
                            input.limit.poll()
                            val fits = when (kind) {
                                GridKind.CAUTIOUS -> {
                                    val result = checkNotNull(cautious).accepts(checkNotNull(raster), shift(x, y, h))
                                    when (result) {
                                        RasterCheck.Accepted -> true
                                        RasterCheck.Rejected -> false
                                        RasterCheck.Indeterminate -> throw Refusal("Cautious anchor indeterminate")
                                    }
                                }
                                GridKind.GENEROUS -> mask.all { run -> checkNotNull(generous).covers(run, x, y) }
                                GridKind.EXACT -> input.accepts(shape.regionAt(x, y, h))
                            }
                            if (!fits) continue
                            val anchor = Anchor(shape, x, y)
                            if (kind == GridKind.GENEROUS || input.acceptsBorder(index, anchor)) {
                                requireSolver(++totalAnchors <= 262_144, "Static anchor cap")
                                add(anchor)
                            }
                        }
                    }
                }
            }
            Domain(anchors, area(piece.cutLine))
        }
    }

    private fun CellBits.runs(h: Long): List<Run> {
        val x0 = (origin.x.value / h).toInt()
        val y0 = (origin.y.value / h).toInt()
        return runs(x0 until x0 + width, y0 until y0 + height) { x, y -> this[x - x0, y - y0] }
    }

    private fun runs(xs: IntRange, ys: IntRange, set: (Int, Int) -> Boolean) = buildList {
        for (y in ys) {
            var first = Int.MIN_VALUE
            for (x in xs) {
                input.limit.poll()
                if (set(x, y)) {
                    if (first == Int.MIN_VALUE) first = x
                } else if (first != Int.MIN_VALUE) {
                    add(Run(y, first, x - 1))
                    first = Int.MIN_VALUE
                }
            }
            if (first != Int.MIN_VALUE) add(Run(y, first, xs.last))
        }
    }
}

private class Coordinates(private val window: Window) {
    private val width = window.xs.count()
    private val words = AnchorBits(width * window.ys.count())
    private fun index(x: Int, y: Int) = (y - window.ys.first) * width + x - window.xs.first

    fun add(x: Int, y: Int) = words.set(index(x, y))

    fun covers(run: Run, dx: Int, dy: Int): Boolean {
        val y = run.y + dy
        val first = run.first + dx
        val last = run.last + dx
        return y in window.ys && first in window.xs && last in window.xs &&
            words.covers(index(first, y), index(last, y))
    }
}

private fun <T> RasterBuild<T>.valueOrEmpty(): T? = when (this) {
    is RasterBuild.Ready -> value
    RasterBuild.Empty -> null
    is RasterBuild.Indeterminate -> throw Refusal("Raster refused: $reason")
}

private fun area(ring: PolygonUm): BigInteger = ring.vertices.indices.fold(BigInteger.ZERO) { sum, i ->
    val a = ring.vertices[i]
    val b = ring.vertices[(i + 1) % ring.vertices.size]
    sum.add(BigInteger.valueOf(a.x.value * b.y.value - b.x.value * a.y.value))
}.abs()
