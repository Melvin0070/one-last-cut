package com.onelastcut.core.geometry

import com.onelastcut.core.model.RectUm
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VecUm
import java.math.BigInteger

sealed interface RemnantResult {
    data class Found(val rectangle: RectUm) : RemnantResult
    data object NoFreeCells : RemnantResult
    data object InvalidGrid : RemnantResult
    data object OutOfRange : RemnantResult
}

/**
 * The maximum-area, grid-aligned rectangle consisting entirely of marked cells. Supply the
 * remaining free mask, with any reserved or occupied cells already cleared. This does not
 * infer continuous free space beyond that mask. Ties prefer lower y, then lower x, then wider.
 * An unrepresentable window face or winning rectangle is reported, not wrapped or skipped.
 */
fun CellBits.largestFreeRectangle(): RemnantResult {
    if (!hasValidStorage() || step.value <= 0) return RemnantResult.InvalidGrid
    if (!canShift(VecUm(Um(0), Um(0)))) return RemnantResult.OutOfRange
    if (width == 0 || height == 0 || isEmpty) return RemnantResult.NoFreeCells

    val heights = IntArray(width)
    val stack = IntArray(width)
    var best: GridRectangle? = null
    for (row in 0 until height) {
        for (x in 0 until width) heights[x] = if (this[x, row]) heights[x] + 1 else 0
        var size = 0
        for (x in 0..width) {
            val h = if (x == width) 0 else heights[x]
            // A lower bar closes the widest rectangle for each taller height popped here.
            while (size > 0 && heights[stack[size - 1]] > h) {
                val popped = heights[stack[--size]]
                val left = if (size == 0) 0 else stack[size - 1] + 1
                val candidate = GridRectangle(left, row + 1 - popped, x - left, popped)
                if (best == null || candidate.beats(best)) best = candidate
            }
            if (x < width) stack[size++] = x
        }
    }
    val winner = best ?: return RemnantResult.NoFreeCells
    val scale = BigInteger.valueOf(step.value)
    fun scaled(cells: Int) = scale * BigInteger.valueOf(cells.toLong())
    val w = scaled(winner.width)
    val h = scaled(winner.height)
    if (w.bitLength() > 63 || h.bitLength() > 63) return RemnantResult.OutOfRange
    return RemnantResult.Found(
        RectUm(
            Um((BigInteger.valueOf(origin.x.value) + scaled(winner.x)).toLong()),
            Um((BigInteger.valueOf(origin.y.value) + scaled(winner.y)).toLong()),
            Um(w.toLong()),
            Um(h.toLong()),
        ),
    )
}

private data class GridRectangle(val x: Int, val y: Int, val width: Int, val height: Int) {
    private val area = width.toLong() * height

    fun beats(other: GridRectangle): Boolean = when {
        area != other.area -> area > other.area
        y != other.y -> y < other.y
        x != other.x -> x < other.x
        else -> width > other.width
    }
}
