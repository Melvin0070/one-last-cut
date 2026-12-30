package com.onelastcut.vision.reading

import com.onelastcut.core.model.Mm
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Where the model's cloth and the colour reading's part by more than [tolerance]. [model] is its closed mask with only
 * the largest piece left, and is overwritten. [pieces] is the rest of that mask.
 *
 * A place counts by how far it lies from the other outline, and also by how deep it cuts in, so that a notch narrower
 * than the tolerance is not lost. Openings the colour reading found and the model covers are not differences: MobileSAM
 * draws one filled shape. An opening only the model has is one.
 */
internal fun compareOutlines(
    pixels: ClassicMatMask,
    model: ByteArray,
    pieces: ByteArray,
    colour: ClassicMatResult.Outline,
    width: Int,
    tolerance: Mm,
): CrossCheckResult.Compared {
    val outer = filled(listOf(colour.outer), pixels.size, width)
    val known = filled(colour.holes, pixels.size, width)
    for (i in colour.skippedPixels) known[i] = CLOTH
    pixels.flood(model, 0, 0, OUTSIDE)
    fun modelHas(i: Int) = model[i] == CLOTH
    fun colourHas(i: Int) = outer[i] == CLOTH
    val places = Places(pixels, width, tolerance.value / CLASSIC_MM_PER_PIXEL, colour)
    val beyond = places.edge(DifferenceKind.MODEL_BEYOND, ::modelHas, ::colourHas) { model[it] == OUTSIDE }
    // Inside the model's outer edge its own openings are not its edge.
    val short = places.edge(DifferenceKind.MODEL_SHORT, ::colourHas, { model[it] != OUTSIDE }) { !colourHas(it) }
    places.openings({ model[it].toInt() == 0 && colourHas(it) && known[it].toInt() == 0 }) {
        !colourHas(it) || known[it] == CLOTH
    }
    places.pieces(pieces, ::colourHas)
    return CrossCheckResult.Compared(tolerance, beyond.mm(), short.mm(), places.found)
}

private class Places(
    private val pixels: ClassicMatMask,
    private val width: Int,
    private val limit: Double,
    colour: ClassicMatResult.Outline,
) {
    val found = ArrayList<OutlineDifference>()
    private val left = colour.outer.minOf { it.x.value }
    private val top = colour.outer.minOf { it.y.value }

    /**
     * What lies in [here] and not in [there]. [out] is what lies outside [here]'s own outer edge. Gives the farthest the
     * two edges are apart.
     */
    fun edge(
        kind: DifferenceKind,
        here: (Int) -> Boolean,
        there: (Int) -> Boolean,
        out: (Int) -> Boolean,
    ): Double {
        val away = Nearest(pixels.size, width, there)
        val deep = Nearest(pixels.size, width, out)
        val label = ByteArray(pixels.size)
        var apart = 0.0
        for (i in label.indices) {
            if (!here(i) || there(i)) continue
            val far = away.find(i)
            apart = max(apart, far)
            label[i] = if (far > limit || deep.find(i) > limit) PAST else DIFFERENT
        }
        places(label, kind) { max(away.find(it), deep.find(it)) }
        return apart
    }

    fun openings(only: (Int) -> Boolean, known: (Int) -> Boolean) {
        val away = Nearest(pixels.size, width, known)
        val label = ByteArray(pixels.size) {
            when {
                !only(it) -> 0
                away.find(it) > limit -> PAST
                else -> DIFFERENT
            }
        }
        places(label, DifferenceKind.MODEL_OPENING, away::find)
    }

    /** A piece counts when it is larger than the tolerance or lies further than that from the cloth. */
    fun pieces(mask: ByteArray, cloth: (Int) -> Boolean) {
        val away = Nearest(pixels.size, width, cloth)
        for (i in mask.indices) {
            if (mask[i] != CLOTH) continue
            val extent = Extent()
            for (j in 0 until pixels.flood(mask, i, CLOTH, 0)) {
                val at = pixels.queue[j]
                extent.add(at % width, at / width, away.find(at))
            }
            if (extent.far > limit || extent.size > limit) found += extent.place(DifferenceKind.MODEL_PIECE)
        }
    }

    /**
     * One place for each connected group of [PAST] pixels, with what is [DIFFERENT] around it. That reaches no further
     * than the tolerance, because a thin strip along a whole side can join places that have nothing to do with each
     * other, and a notch's mouth is within the tolerance of its edge.
     */
    private fun places(label: ByteArray, kind: DifferenceKind, depth: (Int) -> Double) {
        for (i in label.indices) {
            if (label[i] != PAST) continue
            val extent = Extent()
            var edge = ArrayList<Int>()
            for (j in 0 until pixels.flood(label, i, PAST, SEEN, diagonal = true)) {
                val at = pixels.queue[j]
                extent.add(at % width, at / width, depth(at))
                // Only the rim goes on from here. A whole side of the cloth can be past the tolerance.
                if (label[at - 1] == DIFFERENT || label[at + 1] == DIFFERENT ||
                    label[at - width] == DIFFERENT || label[at + width] == DIFFERENT
                ) {
                    edge += at
                }
            }
            val reached = ArrayList<Int>()
            repeat(limit.toInt() + 1) {
                val next = ArrayList<Int>()
                for (at in edge) {
                    // The crop has bare mat all round, so every neighbour exists.
                    for (to in intArrayOf(at - 1, at + 1, at - width, at + width)) {
                        if (label[to] != DIFFERENT) continue
                        label[to] = DONE
                        next += to
                        extent.add(to % width, to / width, depth(to))
                    }
                }
                reached += next
                edge = next
            }
            for (at in reached) label[at] = DIFFERENT
            found += extent.place(kind)
        }
    }

    private fun Extent.place(kind: DifferenceKind): OutlineDifference {
        val from = ClassicMatPoint(x0.toDouble().mm(), y0.toDouble().mm())
        return OutlineDifference(
            kind, Mm(from.x.value - this@Places.left), Mm(from.y.value - this@Places.top), far.mm(), from,
            ClassicMatPoint((x1 + 1.0).mm(), (y1 + 1.0).mm()),
        )
    }
}

private class Extent {
    var x0 = Int.MAX_VALUE
    var y0 = Int.MAX_VALUE
    var x1 = -1
    var y1 = -1
    var far = 0.0
    val size get() = max(x1 - x0, y1 - y0) + 1

    fun add(x: Int, y: Int, distance: Double) {
        x0 = minOf(x0, x)
        x1 = maxOf(x1, x)
        y0 = minOf(y0, y)
        y1 = maxOf(y1, y)
        far = max(far, distance)
    }
}

private fun Double.mm() = Mm(this * CLASSIC_MM_PER_PIXEL)

/** Distance to the nearest wanted pixel, centre to centre. */
private class Nearest(size: Int, private val width: Int, wanted: (Int) -> Boolean) {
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
            best = minOf(best, square)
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

private const val DIFFERENT: Byte = 1
private const val PAST: Byte = 2
private const val SEEN: Byte = 3
private const val DONE: Byte = 4

/** More rows than a crop has, and its square still fits an Int. */
private const val FAR_ROWS = 16_000
