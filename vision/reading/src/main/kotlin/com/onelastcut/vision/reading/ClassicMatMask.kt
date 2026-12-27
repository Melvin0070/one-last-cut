package com.onelastcut.vision.reading

import com.onelastcut.core.model.Mm
import kotlin.math.ceil

internal class ClassicMatMask(private val width: Int, private val height: Int) {
    val size = width * height
    val queue = IntArray(size)

    fun onBoundary(i: Int): Boolean = i < width || i >= size - width || i % width == 0 || i % width == width - 1

    fun close(input: ByteArray, radius: Int) {
        val buffer = ByteArray(size)
        lineFilter(input, buffer, height, width, width, 1, radius, true)
        lineFilter(buffer, input, width, height, 1, width, radius, true)
        lineFilter(input, buffer, height, width, width, 1, radius, false)
        lineFilter(buffer, input, width, height, 1, width, radius, false)
    }

    private fun lineFilter(
        from: ByteArray,
        to: ByteArray,
        lines: Int,
        length: Int,
        lineStep: Int,
        pixelStep: Int,
        radius: Int,
        dilate: Boolean,
    ) {
        for (line in 0 until lines) {
            val start = line * lineStep
            var left = 0
            var right = 0
            var sum = 0
            for (p in 0 until length) {
                while (right < length && right <= p + radius) sum += from[start + right++ * pixelStep]
                while (left < p - radius) sum -= from[start + left++ * pixelStep]
                to[start + p * pixelStep] = if (if (dilate) sum > 0 else sum == right - left) 1 else 0
            }
        }
    }

    // Mark on enqueue so even an adversarial mask cannot overflow the image-sized queue.
    fun flood(mask: ByteArray, start: Int, from: Byte, to: Byte, diagonal: Boolean = false): Int {
        var tail = 0
        fun offer(i: Int) {
            if (mask[i] == from) {
                mask[i] = to
                queue[tail++] = i
            }
        }
        offer(start)
        var head = 0
        while (head < tail) {
            val i = queue[head++]
            if (i >= width) offer(i - width)
            if (i < size - width) offer(i + width)
            if (i % width != 0) offer(i - 1)
            if (i % width != width - 1) offer(i + 1)
            if (diagonal) {
                if (i >= width && i % width != 0) offer(i - width - 1)
                if (i >= width && i % width != width - 1) offer(i - width + 1)
                if (i < size - width && i % width != 0) offer(i + width - 1)
                if (i < size - width && i % width != width - 1) offer(i + width + 1)
            }
        }
        return tail
    }

    /** The region left in [queue] by the last [flood] of [count] pixels. */
    fun skipped(count: Int, kind: SkippedKind): SkippedRegion {
        var left = width
        var top = height
        var right = 0
        var bottom = 0
        for (j in 0 until count) {
            val x = queue[j] % width
            val y = queue[j] / width
            left = minOf(left, x)
            right = maxOf(right, x + 1)
            top = minOf(top, y)
            bottom = maxOf(bottom, y + 1)
        }
        fun point(x: Int, y: Int) = ClassicMatPoint(Mm(x * CLASSIC_MM_PER_PIXEL), Mm(y * CLASSIC_MM_PER_PIXEL))
        val area = count * CLASSIC_MM_PER_PIXEL * CLASSIC_MM_PER_PIXEL
        return SkippedRegion(point(left, top), point(right, bottom), area, kind)
    }

    /** Whether a pixel labelled [value] lies within [radiusPx] of pixel [i], centre to centre. */
    fun near(mask: ByteArray, i: Int, value: Byte, radiusPx: Double): Boolean {
        val x = i % width
        val y = i / width
        val reach = ceil(radiusPx).toInt()
        for (ny in maxOf(0, y - reach)..minOf(height - 1, y + reach)) {
            for (nx in maxOf(0, x - reach)..minOf(width - 1, x + reach)) {
                val dx = nx - x
                val dy = ny - y
                if (mask[ny * width + nx] == value && dx * dx + dy * dy <= radiusPx * radiusPx) return true
            }
        }
        return false
    }

    fun keepLargest(mask: ByteArray): Boolean {
        var seed = -1
        var area = 0
        var tied = false
        for (i in mask.indices) {
            if (mask[i].toInt() != 1) continue
            val count = flood(mask, i, 1, 2)
            if (count > area) {
                area = count
                seed = i
                tied = false
            } else if (count == area) {
                tied = true
            }
        }
        if (seed < 0 || tied) return false
        val count = flood(mask, seed, 2, 3)
        for (j in 0 until count) {
            if (onBoundary(queue[j])) return false
        }
        for (i in mask.indices) mask[i] = if (mask[i].toInt() == 3) 1 else 0
        return true
    }

    private fun pixel(mask: ByteArray, x: Int, y: Int): Int =
        if (x in 0 until width && y in 0 until height) mask[y * width + x].toInt() and 1 else 0

    // Follow pixel edges with cloth on the right: clockwise around cloth and counterclockwise around cut-outs.
    fun trace(mask: ByteArray, start: Int, hole: Boolean): List<ClassicMatPoint>? {
        val startX = start % width
        val startY = start / width
        var x = startX
        var y = startY
        var previous = if (hole) 2 else 3
        val vertices = ArrayList<ClassicMatPoint>()
        var steps = 0
        do {
            val nw = pixel(mask, x - 1, y - 1)
            val ne = pixel(mask, x, y - 1)
            val se = pixel(mask, x, y)
            val sw = pixel(mask, x - 1, y)
            // A diagonal pinch has two possible continuations and no simple polygon at this vertex.
            if (nw == se && ne == sw && nw != ne) return null
            val direction = when {
                se > ne -> 0
                sw > se -> 1
                nw > sw -> 2
                ne > nw -> 3
                else -> return null
            }
            if (direction != previous) {
                if (vertices.size == MAX_VERTICES) return null
                vertices.add(ClassicMatPoint(Mm(x * CLASSIC_MM_PER_PIXEL), Mm(y * CLASSIC_MM_PER_PIXEL)))
            }
            when (direction) {
                0 -> x++
                1 -> y++
                2 -> x--
                else -> y--
            }
            previous = direction
            if (++steps > size * 4) return null
        } while (x != startX || y != startY)
        return vertices.takeIf { it.size >= 4 }
    }

    private companion object {
        const val MAX_VERTICES = 32_768
    }
}
