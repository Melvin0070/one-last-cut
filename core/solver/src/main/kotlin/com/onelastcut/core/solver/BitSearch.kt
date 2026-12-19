package com.onelastcut.core.solver

import com.onelastcut.core.geometry.isSeparatedFrom
import java.math.BigInteger

internal class AnchorBits(size: Int, full: Boolean = false) {
    private val words = LongArray((size + 63) / 64)

    init {
        if (full) {
            words.fill(-1L)
            if (size % 64 != 0) words[words.lastIndex] = -1L ushr (64 - size % 64)
        }
    }

    fun copyFrom(other: AnchorBits) = other.words.copyInto(words)
    fun clear(index: Int) {
        words[index / 64] = words[index / 64] and (1L shl (index % 64)).inv()
    }

    fun set(index: Int) {
        words[index / 64] = words[index / 64] or (1L shl (index % 64))
    }

    operator fun get(index: Int): Boolean = words[index / 64] and (1L shl (index % 64)) != 0L

    fun count(): Int = words.sumOf { it.countOneBits() }

    fun next(from: Int): Int {
        var word = from / 64
        if (word >= words.size) return -1
        var bits = words[word] and (-1L shl (from % 64))
        while (bits == 0L) {
            if (++word >= words.size) return -1
            bits = words[word]
        }
        return word * 64 + bits.countTrailingZeroBits()
    }

    fun setRange(first: Int, last: Int) {
        for (i in first / 64..last / 64) words[i] = words[i] or rangeMask(i, first, last)
    }

    fun clearRange(first: Int, end: Int) {
        if (first >= end) return
        for (i in first / 64..(end - 1) / 64) words[i] = words[i] and rangeMask(i, first, end - 1).inv()
    }

    fun clearShifted(first: Int, source: AnchorBits, sourceFirst: Int, length: Int, limit: Limit) {
        var dest = first
        val end = first + length
        while (dest < end) {
            limit.poll()
            val word = dest / 64
            val shift = dest % 64
            val count = minOf(64 - shift, end - dest)
            if (words[word] != 0L) {
                val start = sourceFirst + dest - first
                val sourceWord = start / 64
                val offset = start % 64
                var slice = source.words[sourceWord] ushr offset
                if (count > 64 - offset) slice = slice or (source.words[sourceWord + 1] shl (64 - offset))
                // Only bits in the clipped span belong to this row and turn in both arrays.
                val mask = (slice and (-1L ushr (64 - count))) shl shift
                words[word] = words[word] and mask.inv()
            }
            dest += count
        }
    }

    fun covers(first: Int, last: Int): Boolean = (first / 64..last / 64).all { i ->
        val mask = rangeMask(i, first, last)
        words[i] and mask == mask
    }

    private fun rangeMask(word: Int, first: Int, last: Int): Long {
        val low = (first - word * 64).coerceAtLeast(0)
        val high = (last - word * 64).coerceAtMost(63)
        return (-1L shl low) and (-1L ushr (63 - high))
    }
}

internal class Domain(val anchors: List<Anchor>, val area: BigInteger) {
    private data class Span(val first: Int, val end: Int)

    private var spans: List<Span>? = null

    fun clearCollisions(bits: AnchorBits, x: Int, y: Int, limit: Limit, maskFor: (Shape) -> CollisionMask?) {
        var live = bits.next(0)
        if (live < 0) return
        val ranges = spans ?: buildSpans(limit).also { spans = it }
        var shape: Shape? = null
        var mask: CollisionMask? = null
        var i = 0
        while (live >= 0) {
            limit.poll()
            if (live >= ranges[i].end) {
                // Stay proportional to live spans when pruning leaves scattered candidates.
                val pos = ranges.binarySearch(fromIndex = i + 1) { (first, end) ->
                    when {
                        live < first -> 1
                        live >= end -> -1
                        else -> 0
                    }
                }
                i = pos
            }
            val (first, end) = ranges[i++]
            val anchor = anchors[first]
            if (shape !== anchor.shape) {
                shape = anchor.shape
                mask = maskFor(anchor.shape)
            }
            mask?.clearSpan(bits, first, end, anchor.x - x, anchor.y - y, limit)
            live = bits.next(end)
        }
    }

    private fun buildSpans(limit: Limit): List<Span> = buildList {
        if (anchors.isEmpty()) return@buildList
        var first = 0
        for (i in 1 until anchors.size) {
            limit.poll()
            val prev = anchors[i - 1]
            val curr = anchors[i]
            // A gap changes the mapping from coordinate offsets to packed indices.
            if (curr.shape !== prev.shape || curr.y != prev.y || curr.x != prev.x + 1) {
                add(Span(first, i))
                first = i
            }
        }
        add(Span(first, anchors.size))
    }

    // Sorted by turn, then y, then x. An anchor's index also gives the symmetry order.
    fun has(shape: Shape, x: Int, y: Int): Boolean = anchors.binarySearch {
        when {
            it.shape.turn != shape.turn -> it.shape.turn.ordinal.compareTo(shape.turn.ordinal)
            it.y != y -> it.y.compareTo(y)
            else -> it.x.compareTo(x)
        }
    } >= 0
}

internal class CollisionMask(a: List<Run>, b: List<Run>, limit: Limit) {
    private val x0 = a.minOf { it.first } - b.maxOf { it.last }
    private val y0 = a.first().y - b.last().y
    private val width = a.maxOf { it.last } - b.minOf { it.first } - x0 + 1
    private val height = a.last().y - b.first().y - y0 + 1
    val size = width.toLong() * height
    private val set = AnchorBits(size.also { requireSolver(it <= 4 * CELL_CAP, "Collision window cap") }.toInt())

    init {
        // Two inclusive row runs overlap at every dx in [a.first-b.last, a.last-b.first].
        for (left in a) {
            for (right in b) {
                limit.poll()
                val base = (left.y - right.y - y0) * width - x0
                set.setRange(base + left.first - right.last, base + left.last - right.first)
            }
        }
    }

    operator fun get(dx: Int, dy: Int): Boolean {
        val x = dx - x0
        val y = dy - y0
        return x in 0 until width && y in 0 until height && set[y * width + x]
    }

    fun clearSpan(bits: AnchorBits, first: Int, end: Int, dx: Int, dy: Int, limit: Limit) {
        val row = dy - y0
        if (row !in 0 until height) return
        val x = dx - x0
        val left = maxOf(0, -x)
        val right = minOf(end - first, width - x)
        if (left < right) bits.clearShifted(first + left, set, row * width + x + left, right - left, limit)
    }
}

internal class BitSearch(
    private val static: List<Domain>,
    private val equivalent: Array<BooleanArray>,
    private val kind: GridKind,
    private val input: Inputs,
    private val push: Boolean,
) {
    private val limit = input.limit
    private val n = static.size
    private val levels = Array(n + 1) { d -> Array(n) { i -> AnchorBits(static[i].anchors.size, full = d == 0) } }
    private val placed = IntArray(n) { -1 }
    private val collisions = HashMap<Long, CollisionMask>()
    private var collisionCells = 0L

    fun solve(): List<Anchor>? = if (visit(0)) List(n) { static[it].anchors[placed[it]] } else null

    private fun visit(depth: Int): Boolean {
        limit.step()
        if (depth == n) return true
        val live = levels[depth]
        var selected = -1
        var fewest = Int.MAX_VALUE
        for (i in static.indices) {
            if (placed[i] < 0) {
                val count = live[i].count()
                if (count == 0) return false
                if (count < fewest || (count == fewest && static[i].area > static[selected].area)) {
                    selected = i
                    fewest = count
                }
            }
        }
        var current = live[selected].next(0)
        while (current >= 0) {
            limit.poll()
            placed[selected] = current
            val anchor = static[selected].anchors[current]
            val next = levels[depth + 1]
            val viable = forward(selected, anchor, current, live, next) && (!push || canPushNormalize(next))
            if (viable && visit(depth + 1)) {
                return true
            }
            placed[selected] = -1
            current = live[selected].next(current + 1)
        }
        return false
    }

    private fun forward(i: Int, anchor: Anchor, order: Int, live: Array<AnchorBits>, next: Array<AnchorBits>): Boolean {
        for (j in static.indices) {
            if (placed[j] < 0) {
                next[j].copyFrom(live[j])
                val domain = static[j]
                if (kind == GridKind.EXACT) {
                    var k = live[j].next(0)
                    while (k >= 0) {
                        limit.poll()
                        if ((equivalent[i][j] && (if (i < j) order > k else order < k)) ||
                            collides(anchor, anchor.x, anchor.y, domain.anchors[k])
                        ) {
                            next[j].clear(k)
                        }
                        k = live[j].next(k + 1)
                    }
                } else {
                    if (equivalent[i][j]) {
                        if (i < j) next[j].clearRange(0, order) else next[j].clearRange(order + 1, domain.anchors.size)
                    }
                    if (anchor.shape.mask.isNotEmpty()) {
                        domain.clearCollisions(next[j], anchor.x, anchor.y, limit) { collisionMask(anchor.shape, it) }
                    }
                }
                if (input.links.hasLink(i, j)) clearUnlinked(i, anchor, j, next[j])
                limit.poll()
                if (next[j].next(0) < 0) return false
            }
        }
        return true
    }

    private fun clearUnlinked(i: Int, anchor: Anchor, j: Int, bits: AnchorBits) {
        val h = input.h
        // The relaxed grid stands for every placement within half a cell of each anchor, on both pieces.
        val slack = if (kind == GridKind.GENEROUS) 2 * h else 0L
        val anchors = static[j].anchors
        var k = bits.next(0)
        while (k >= 0) {
            limit.poll()
            val other = anchors[k]
            if (!input.links.accepts(
                    i, anchor.shape.turn, anchor.x * h, anchor.y * h,
                    j, other.shape.turn, other.x * h, other.y * h, slack,
                )
            ) {
                bits.clear(k)
            }
            k = bits.next(k + 1)
        }
    }

    private fun canPushNormalize(next: Array<AnchorBits>): Boolean {
        for (i in static.indices) {
            // A phase-linked piece pushed alone could lose its phase, so it is left where it is (R3 5.3 fallback).
            if (placed[i] >= 0 && !input.links.phaseLinked[i]) {
                val anchor = static[i].anchors[placed[i]]
                if (!canStop(i, anchor, anchor.x - 1, anchor.y, next) ||
                    !canStop(i, anchor, anchor.x, anchor.y - 1, next)
                ) {
                    return false
                }
            }
        }
        return true
    }

    private fun canStop(i: Int, anchor: Anchor, x: Int, y: Int, next: Array<AnchorBits>): Boolean {
        // Symmetry is not a physical blocker. A pushed layout can always be relabelled afterwards.
        if (!static[i].has(anchor.shape, x, y)) return true
        for (j in static.indices) {
            if (j != i) {
                val domain = static[j]
                if (placed[j] >= 0) {
                    if (collides(anchor, x, y, domain.anchors[placed[j]])) return true
                } else {
                    var k = next[j].next(0)
                    while (k >= 0) {
                        limit.poll()
                        if (collides(anchor, x, y, domain.anchors[k])) return true
                        k = next[j].next(k + 1)
                    }
                }
            }
        }
        return false
    }

    private fun collides(anchor: Anchor, x: Int, y: Int, other: Anchor): Boolean {
        val a = anchor.shape
        val b = other.shape
        if (kind == GridKind.EXACT) {
            // Moving both shapes by -a's translation preserves separation.
            return !separated(a, b, other.x - x, other.y - y)
        }
        return collisionMask(a, b)?.get(other.x - x, other.y - y) ?: false
    }

    private fun collisionMask(a: Shape, b: Shape): CollisionMask? {
        if (a.mask.isEmpty() || b.mask.isEmpty()) return null
        val key = (a.index.toLong() shl 32) or b.index.toLong()
        return collisions.getOrPut(key) {
            CollisionMask(a.mask, b.mask, limit).also {
                collisionCells += it.size
                requireSolver(collisionCells <= 64 * CELL_CAP, "Total collision mask cap")
            }
        }
    }

    private fun separated(a: Shape, b: Shape, dx: Int, dy: Int): Boolean =
        a.region.isSeparatedFrom(b.regionAt(dx, dy, input.h), input.problem.pieceGap)
}
