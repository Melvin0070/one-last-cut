package com.onelastcut.vision.capture

import androidx.camera.core.ImageProxy
import com.onelastcut.core.model.Homography
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.TagId
import kotlin.math.abs
import kotlin.math.hypot

data class FramePoint(val x: Double, val y: Double)

/** One analysis frame, 8-bit, with chroma at half size. The arrays are reused for the next frame. */
class YuvFrame(val widthPx: Int, val heightPx: Int, val y: ByteArray, val u: ByteArray, val v: ByteArray) {
    internal fun luma(x: Int, y: Int) = this.y[y * widthPx + x].toInt() and 255

    internal fun luma(x: Double, y: Double): Double? {
        val col = x.toInt()
        val row = y.toInt()
        if (x < 0 || y < 0 || col >= widthPx - 1 || row >= heightPx - 1) return null
        val fx = x - col
        val fy = y - row
        return (luma(col, row) * (1 - fx) + luma(col + 1, row) * fx) * (1 - fy) +
            (luma(col, row + 1) * (1 - fx) + luma(col + 1, row + 1) * fx) * fy
    }
}

/** Copies the borrowed frame into packed planes, whatever row and pixel strides the phone uses. */
internal class FrameCopier {
    private var frame: YuvFrame? = null

    fun copy(image: ImageProxy): YuvFrame? {
        if (image.planes.size != 3) return null
        val width = image.width
        val height = image.height
        val chroma = (width / 2) * (height / 2)
        val target = frame?.takeIf { it.widthPx == width && it.heightPx == height }
            ?: YuvFrame(width, height, ByteArray(width * height), ByteArray(chroma), ByteArray(chroma))
                .also { frame = it }
        read(image.planes[0], width, height, target.y)
        read(image.planes[1], width / 2, height / 2, target.u)
        read(image.planes[2], width / 2, height / 2, target.v)
        return target
    }

    private fun read(plane: ImageProxy.PlaneProxy, width: Int, height: Int, out: ByteArray) {
        val source = plane.buffer.duplicate()
        val row = ByteArray((width - 1) * plane.pixelStride + 1)
        for (y in 0 until height) {
            source.position(y * plane.rowStride)
            source.get(row)
            for (x in 0 until width) out[y * width + x] = row[x * plane.pixelStride]
        }
    }
}

/**
 * The part of the table where cloth can be measured against the mat: between the two rows of sheets and inside the end
 * markers. The live coverage gate and the still's crop use the same rectangle, so a green gate means a usable crop.
 */
data class ClothRegion(val left: Double, val right: Double, val near: Double, val far: Double) {
    companion object {
        /** Bare mat needed inside every edge. The mat's colour is read there. */
        const val BARE_MAT_MM = 30.0

        // Half a marker sideways keeps the region inside the marker frame. Half an A4 sheet plus room for a turned
        // sheet keeps white paper out of it lengthways.
        private const val SIDE_INSET_MM = 60.0
        private const val ROW_INSET_MM = 185.0

        fun of(centres: Map<TagId, PointMm>): ClothRegion? {
            val at = (0..5).map { centres[TagId(it)] ?: return null }
            val region = ClothRegion(
                left = maxOf(at[0].x.value, at[3].x.value) + SIDE_INSET_MM,
                right = minOf(at[2].x.value, at[5].x.value) - SIDE_INSET_MM,
                near = at.take(3).maxOf { it.y.value } + ROW_INSET_MM,
                far = at.drop(3).minOf { it.y.value } - ROW_INSET_MM,
            )
            val room = 4 * BARE_MAT_MM
            return region.takeIf { it.right - it.left > room && it.far - it.near > room }
        }
    }
}

/** What a frame shows of the cloth. [marginMm] is the least distance from the cloth to the region's edge. */
data class ClothFacts(
    val marginMm: Double,
    val medianLuma: Double,
    val clippedShare: Double,
    val largestClippedMm2: Double,
)

private const val CELL_MM = 5.0
private const val MAT_DISTANCE = 20.0
private const val MIN_CLOTH_SHARE = 0.02
private const val CLIPPED_LUMA = 250

/** Null when no cloth stands out from the mat, or part of the region is outside the frame. */
internal fun clothFacts(frame: YuvFrame, imageToTable: Homography, region: ClothRegion): ClothFacts? {
    val h = inverse(imageToTable.rowMajor) ?: return null
    val columns = ((region.right - region.left) / CELL_MM).toInt()
    val rows = ((region.far - region.near) / CELL_MM).toInt()
    val luma = IntArray(columns * rows)
    val u = IntArray(luma.size)
    val v = IntArray(luma.size)
    for (row in 0 until rows) {
        for (col in 0 until columns) {
            val x = region.left + (col + 0.5) * CELL_MM
            val y = region.near + (row + 0.5) * CELL_MM
            val w = h[6] * x + h[7] * y + h[8]
            val px = ((h[0] * x + h[1] * y + h[2]) / w + 0.5).toInt()
            val py = ((h[3] * x + h[4] * y + h[5]) / w + 0.5).toInt()
            if (px !in 0 until frame.widthPx || py !in 0 until frame.heightPx) return null
            val i = row * columns + col
            val chroma =
                minOf(py / 2, frame.heightPx / 2 - 1) * (frame.widthPx / 2) + minOf(px / 2, frame.widthPx / 2 - 1)
            luma[i] = frame.luma(px, py)
            u[i] = frame.u[chroma].toInt() and 255
            v[i] = frame.v[chroma].toInt() and 255
        }
    }
    fun edgeCells(i: Int) = minOf(i % columns, columns - 1 - i % columns, i / columns, rows - 1 - i / columns)
    val bare = (ClothRegion.BARE_MAT_MM / CELL_MM).toInt()
    val ring = BooleanArray(luma.size) { edgeCells(it) < bare }
    val matY = median(luma, ring)
    val matU = median(u, ring)
    val matV = median(v, ring)
    val differs = BooleanArray(luma.size) {
        // Light falls off across a table, so brightness counts for half as much as colour.
        val dy = (luma[it] - matY) / 2
        val du = u[it] - matU
        val dv = v[it] - matV
        dy * dy + du * du + dv * dv > MAT_DISTANCE * MAT_DISTANCE
    }
    // A lone speck of lint or thread is not a cloth edge.
    val cloth = BooleanArray(luma.size) { differs[it] && marked(differs, it, columns, rows) >= 4 }
    val clipped = BooleanArray(luma.size) { cloth[it] && luma[it] >= CLIPPED_LUMA }
    var area = 0
    var margin = Int.MAX_VALUE
    var bright = 0
    for (i in cloth.indices) {
        if (!cloth[i]) continue
        area++
        margin = minOf(margin, edgeCells(i))
        if (clipped[i]) bright++
    }
    if (area < luma.size * MIN_CLOTH_SHARE) return null
    return ClothFacts(
        marginMm = margin * CELL_MM,
        medianLuma = median(luma, cloth),
        clippedShare = bright / area.toDouble(),
        largestClippedMm2 = largestBlob(clipped, columns, rows) * CELL_MM * CELL_MM,
    )
}

// This runs for every live frame, so it counts instead of sorting and allocates no list per cell.
private fun median(values: IntArray, chosen: BooleanArray): Double {
    val counts = IntArray(256)
    var total = 0
    for (i in values.indices) {
        if (!chosen[i]) continue
        counts[values[i]]++
        total++
    }
    fun ranked(rank: Int): Int {
        var seen = 0
        return counts.indices.first {
            seen += counts[it]
            seen > rank
        }
    }
    return (ranked((total - 1) / 2) + ranked(total / 2)) / 2.0
}

private fun marked(cells: BooleanArray, i: Int, columns: Int, rows: Int): Int {
    var count = 0
    for (y in maxOf(0, i / columns - 1)..minOf(rows - 1, i / columns + 1)) {
        for (x in maxOf(0, i % columns - 1)..minOf(columns - 1, i % columns + 1)) {
            if (y * columns + x != i && cells[y * columns + x]) count++
        }
    }
    return count
}

private fun largestBlob(cells: BooleanArray, columns: Int, rows: Int): Int {
    val left = cells.copyOf()
    val queue = IntArray(cells.size)
    var largest = 0
    for (start in left.indices) {
        if (!left[start]) continue
        left[start] = false
        queue[0] = start
        var size = 1
        var head = 0
        while (head < size) {
            val i = queue[head++]
            for (y in maxOf(0, i / columns - 1)..minOf(rows - 1, i / columns + 1)) {
                for (x in maxOf(0, i % columns - 1)..minOf(columns - 1, i % columns + 1)) {
                    val next = y * columns + x
                    if (left[next]) {
                        left[next] = false
                        queue[size++] = next
                    }
                }
            }
        }
        largest = maxOf(largest, size)
    }
    return largest
}

private fun inverse(m: List<Double>): DoubleArray? {
    if (m.size != 9 || m.any { !it.isFinite() }) return null
    // The scale of a homography cancels in use, so the adjugate serves as the inverse.
    return doubleArrayOf(
        m[4] * m[8] - m[5] * m[7], m[2] * m[7] - m[1] * m[8], m[1] * m[5] - m[2] * m[4],
        m[5] * m[6] - m[3] * m[8], m[0] * m[8] - m[2] * m[6], m[2] * m[3] - m[0] * m[5],
        m[3] * m[7] - m[4] * m[6], m[1] * m[6] - m[0] * m[7], m[0] * m[4] - m[1] * m[3],
    )
}

private const val PROFILE_REACH_PX = 6.0
private const val PROFILE_STEP_PX = 0.25
private const val MIN_EDGE_CONTRAST = 40.0
private const val MIN_PROFILES = 12

// Clear of the corners and of the printed centre tick.
private val profilePlaces = listOf(0.15, 0.25, 0.35, 0.65, 0.75, 0.85)

/**
 * Median 10 to 90 % width, in pixels, of the black-to-white step at the markers' outer borders. The markers are the one
 * thing in view whose edges are known to be sharp. Null when too few borders have enough contrast to judge.
 */
internal fun markerEdgeWidth(frame: YuvFrame, tags: Collection<List<FramePoint>>): Double? {
    val widths = tags.flatMap { quad ->
        val middle = FramePoint(quad.map { it.x }.average(), quad.map { it.y }.average())
        quad.indices.flatMap { i -> sideWidths(frame, quad[i], quad[(i + 1) % quad.size], middle) }
    }.sorted()
    return if (widths.size < MIN_PROFILES) null else widths[widths.size / 2]
}

private fun sideWidths(frame: YuvFrame, a: FramePoint, b: FramePoint, middle: FramePoint): List<Double> {
    val length = hypot(b.x - a.x, b.y - a.y)
    if (length <= 0) return emptyList()
    var nx = (b.y - a.y) / length
    var ny = (a.x - b.x) / length
    if (nx * (middle.x - a.x) + ny * (middle.y - a.y) > 0) {
        nx = -nx
        ny = -ny
    }
    // The border is one of eight cells wide, so a small marker's profile must stop before the code begins.
    val reach = minOf(PROFILE_REACH_PX, length / 8 * 0.9)
    val steps = (2 * reach / PROFILE_STEP_PX).toInt()
    return profilePlaces.mapNotNull { t ->
        val x = a.x + t * (b.x - a.x)
        val y = a.y + t * (b.y - a.y)
        val profile = (0..steps).map { s ->
            val d = -reach + s * PROFILE_STEP_PX
            frame.luma(x + d * nx, y + d * ny) ?: return@mapNotNull null
        }
        stepWidth(profile)
    }
}

private fun stepWidth(profile: List<Double>): Double? {
    val dark = profile.take(3).average()
    val light = profile.takeLast(3).average()
    if (light - dark < MIN_EDGE_CONTRAST) return null
    fun crossing(share: Double): Double? {
        val level = dark + share * (light - dark)
        val i = (1 until profile.size).firstOrNull { profile[it - 1] < level && profile[it] >= level } ?: return null
        return i - 1 + (level - profile[i - 1]) / (profile[i] - profile[i - 1])
    }
    val from = crossing(0.1) ?: return null
    val to = crossing(0.9) ?: return null
    return abs(to - from) * PROFILE_STEP_PX
}
