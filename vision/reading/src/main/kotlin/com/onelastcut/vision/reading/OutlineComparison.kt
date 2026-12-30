package com.onelastcut.vision.reading

import com.onelastcut.core.model.Mm
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Where the model's cloth and the colour reading's part by more than [tolerance]. [model] is its closed mask with only
 * the largest piece left, and is overwritten.
 *
 * A place counts by how far it lies from the other outline, and also by how deep it cuts in, so that a notch narrower
 * than the tolerance is not lost. Openings the colour reading found and the model covers are not differences: MobileSAM
 * draws one filled shape. An opening only the model has is one.
 */
internal fun compareOutlines(
    pixels: ClassicMatMask,
    model: ByteArray,
    colour: ClassicMatResult.Outline,
    width: Int,
    tolerance: Mm,
): CrossCheckResult.Compared {
    val outer = filled(listOf(colour.outer), pixels.size, width)
    val open = filled(colour.holes, pixels.size, width)
    for (region in colour.skipped) {
        val (from, to) = region.topLeft to region.bottomRight
        for (y in from.y.px() until to.y.px()) for (x in from.x.px() until to.x.px()) open[y * width + x] = 1
    }
    pixels.flood(model, 0, 0, OUTSIDE)
    val comparison = Comparison(pixels, width, tolerance.value / CLASSIC_MM_PER_PIXEL)
    fun modelHas(i: Int) = model[i] == CLOTH
    fun colourHas(i: Int) = outer[i] == CLOTH
    comparison.edge(DifferenceKind.MODEL_BEYOND, ::modelHas, ::colourHas) { model[it] == OUTSIDE }
    // Inside the model's outer edge its own openings are not its edge.
    comparison.edge(DifferenceKind.MODEL_SHORT, ::colourHas, { model[it] != OUTSIDE }) { !colourHas(it) }
    comparison.openings({ model[it].toInt() == 0 && colourHas(it) && open[it].toInt() == 0 }) {
        !colourHas(it) || open[it] == CLOTH
    }
    return comparison.result(tolerance)
}

private class Comparison(private val pixels: ClassicMatMask, private val width: Int, private val limit: Double) {
    private val beyond = DoubleArray(ClothSide.entries.size)
    private val short = DoubleArray(ClothSide.entries.size)
    private val found = LinkedHashMap<Pair<DifferenceKind, ClothSide>, Extent>()

    /** What lies in [here] and not in [there]. [edge] is what lies outside [here]'s own outer edge. */
    fun edge(kind: DifferenceKind, here: (Int) -> Boolean, there: (Int) -> Boolean, edge: (Int) -> Boolean) {
        val offsets = if (kind == DifferenceKind.MODEL_BEYOND) beyond else short
        val away = Nearest(pixels.size, width, there)
        val depth = Nearest(pixels.size, width, edge)
        val label = ByteArray(pixels.size)
        for (i in label.indices) {
            if (!here(i) || there(i)) continue
            val far = away.find(i)
            // The other outline lies back from here, so this side of the cloth is the opposite way.
            val side = side(-away.dx, -away.dy)
            offsets[side.ordinal] = max(offsets[side.ordinal], far)
            if (far > limit) {
                label[i] = FAR
                add(kind, side, far, i)
            } else if (depth.find(i) > limit) {
                label[i] = DEEP
            }
        }
        for (i in label.indices) {
            if (label[i] == FAR) pixels.flood(label, i, FAR, DONE, diagonal = true)
        }
        for (i in label.indices) {
            if (label[i] != DEEP) continue
            val region = 0 until pixels.flood(label, i, DEEP, SEEN, diagonal = true)
            // Beside a far place this is the same difference, already named by its direction.
            if (region.any { pixels.near(label, pixels.queue[it], DONE, TOUCH) }) continue
            val deepest = region.maxBy { depth.find(pixels.queue[it]) }
            val far = depth.find(pixels.queue[deepest])
            val side = side(depth.dx, depth.dy)
            offsets[side.ordinal] = max(offsets[side.ordinal], far)
            for (j in region) add(kind, side, far, pixels.queue[j])
        }
    }

    fun openings(only: (Int) -> Boolean, known: (Int) -> Boolean) {
        val away = Nearest(pixels.size, width, known)
        for (i in 0 until pixels.size) {
            if (!only(i)) continue
            val far = away.find(i)
            if (far > limit) add(DifferenceKind.MODEL_OPENING, side(away.dx, away.dy), far, i)
        }
    }

    private fun side(dx: Int, dy: Int) = when {
        abs(dx) > abs(dy) -> if (dx > 0) ClothSide.RIGHT else ClothSide.LEFT
        else -> if (dy > 0) ClothSide.BOTTOM else ClothSide.TOP
    }

    private fun add(kind: DifferenceKind, side: ClothSide, far: Double, i: Int) =
        found.getOrPut(kind to side) { Extent() }.add(i % width, i / width, far)

    fun result(tolerance: Mm) = CrossCheckResult.Compared(
        tolerance,
        ClothSide.entries.map { SideOffset(it, beyond[it.ordinal].mm(), short[it.ordinal].mm()) },
        found.map { (key, extent) ->
            OutlineDifference(
                key.first, key.second, extent.far.mm(),
                ClassicMatPoint(extent.left.toDouble().mm(), extent.top.toDouble().mm()),
                ClassicMatPoint((extent.right + 1.0).mm(), (extent.bottom + 1.0).mm()),
            )
        },
    )

    private fun Double.mm() = Mm(this * CLASSIC_MM_PER_PIXEL)
}

private class Extent {
    var left = Int.MAX_VALUE
    var top = Int.MAX_VALUE
    var right = -1
    var bottom = -1
    var far = 0.0

    fun add(x: Int, y: Int, distance: Double) {
        left = minOf(left, x)
        right = maxOf(right, x)
        top = minOf(top, y)
        bottom = maxOf(bottom, y)
        far = max(far, distance)
    }
}

/** The nearest wanted pixel, centre to centre. [dx] and [dy] lead to the one [find] found last. */
private class Nearest(size: Int, private val width: Int, wanted: (Int) -> Boolean) {
    var dx = 0
        private set
    var dy = 0
        private set

    /** Rows down to the nearest wanted pixel of the same column, negative when it is above. */
    private val rows = ShortArray(size)

    init {
        val height = size / width
        for (x in 0 until width) {
            var last = -FAR_ROWS
            for (y in 0 until height) {
                if (wanted(y * width + x)) last = y
                rows[y * width + x] = maxOf(last - y, -FAR_ROWS).toShort()
            }
            var next = 2 * FAR_ROWS
            for (y in height - 1 downTo 0) {
                val i = y * width + x
                if (wanted(i)) next = y
                if (next - y < -rows[i]) rows[i] = (next - y).toShort()
            }
        }
    }

    fun find(i: Int): Double {
        val x = i % width
        var best = Int.MAX_VALUE
        fun look(at: Int) {
            if (x + at !in 0 until width) return
            val down = rows[i + at].toInt()
            val square = at * at + down * down
            if (square < best) {
                best = square
                dx = at
                dy = down
            }
        }
        look(0)
        var step = 1
        while (step < width && step * step < best) {
            look(-step)
            look(step)
            step++
        }
        return sqrt(best.toDouble())
    }
}

/** The pixels inside [rings], which run along pixel edges. */
private fun filled(rings: List<List<ClassicMatPoint>>, size: Int, width: Int): ByteArray {
    val inside = ByteArray(size)
    for (ring in rings) {
        for ((k, a) in ring.withIndex()) {
            val b = ring[(k + 1) % ring.size]
            val x = a.x.px()
            if (x != b.x.px() || x == width) continue
            for (y in minOf(a.y.px(), b.y.px()) until maxOf(a.y.px(), b.y.px())) {
                inside[y * width + x] = (1 - inside[y * width + x]).toByte()
            }
        }
    }
    for (i in inside.indices) {
        if (i % width != 0) inside[i] = (inside[i].toInt() xor inside[i - 1].toInt()).toByte()
    }
    return inside
}

private fun Mm.px() = (value / CLASSIC_MM_PER_PIXEL).roundToInt()

private const val CLOTH: Byte = 1
private const val OUTSIDE: Byte = 2

private const val FAR: Byte = 1
private const val DEEP: Byte = 2
private const val DONE: Byte = 3
private const val SEEN: Byte = 4

/** Reaches the eight neighbours of a pixel. */
private const val TOUCH = 1.5

/** More rows than a crop has, and its square still fits an Int. */
private const val FAR_ROWS = 16_000
