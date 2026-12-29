package com.onelastcut.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Refused
import com.onelastcut.core.model.TagId
import com.onelastcut.core.model.Um
import com.onelastcut.vision.capture.SurveyInput
import com.onelastcut.vision.capture.SurveyResult
import com.onelastcut.vision.capture.TagPair
import com.onelastcut.vision.capture.solveSurvey
import com.onelastcut.vision.reading.ClassicMatResult
import kotlin.math.abs
import kotlin.math.hypot
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable

@Serializable
internal data class ScanTable(val bars: List<Mm>, val distances: Map<TagPair, Mm>) {
    fun solve() = solveSurvey(SurveyInput(distances, bars.indices.associate { TagId(it) to bars[it] }))
}

@Serializable
internal data class ImageFraction(val x: Double, val y: Double) {
    /** The same point after the image is turned clockwise by [degrees]. */
    fun turned(degrees: Int) = when (degrees) {
        90 -> ImageFraction(1 - y, x)
        180 -> ImageFraction(1 - x, 1 - y)
        270 -> ImageFraction(y, 1 - x)
        else -> this
    }
}

/** The decode that was measured, in sensor orientation. [sample] above 1 means the still was over the memory bound. */
@Serializable
internal data class ScanPixels(val width: Int, val height: Int, val sample: Int)

internal const val SCAN_LOW_MEMORY = "Low memory. Use a tape or restart the app."
internal const val SCAN_REFUSED = "Photo refused by the marker audit."
internal const val SCAN_RANGE = "Table outside scan range. Use a tape."
internal const val SCAN_UNCLEAR = "Edges unclear. Leave bare mat around all four sides."
internal const val SCAN_BARE = "Leave more bare mat around the cloth."
internal const val SCAN_HOLES = "Check for holes or uneven edges. Only plain rectangles are supported."
internal const val SCAN_GAPS = "Too many openings to check one by one. Use a tape."
internal const val SCAN_SQUARE = "Cloth too far from a rectangle to square. Use a tape."
internal const val SCAN_CHALK = "Edges too uneven to chalk a rectangle from. Use a tape."
internal const val SCAN_UNREADABLE = "Full-size photo unreadable. Nothing was measured. Retake or use a tape."

/** [ESTIMATE] comes from [ClothScanner], which audits nothing. Scans saved before the audit existed read as that. */
@Serializable
internal enum class ScanBasis { ESTIMATE, AUDITED }

@Serializable
internal data class ClothScan(
    val message: String,
    val corners: List<ImageFraction> = emptyList(),
    val grain: Int? = null,
    val width: Int? = null,
    val table: ScanTable? = null,
    val pixels: ScanPixels? = null,
    val basis: ScanBasis = ScanBasis.ESTIMATE,
    /** Set when the table is surveyed and this photo still could not be audited. */
    val estimated: EstimateReason? = null,
    val refusal: Refused? = null,
    val audit: ScanAudit? = null,
    /** What the tailor has to answer before this photo's cloth is used, with the answers so far. */
    val skipped: List<ScanGap> = emptyList(),
    /** Where the sized rectangle starts in the top view of [ScanGap.area]. Null when there is no size. */
    val origin: PointUm? = null,
    /** Set for an audited cloth, which is planned on its own outline. An estimate never has one. */
    val outline: ScannedOutline? = null,
    /** The planner's reason behind a [message] that refuses the cloth. */
    val cause: String? = null,
    /** The hand-drawn box the tailor confirmed as covering every damaged opening. */
    val boxed: FlawBox? = null,
    /** Null for a photo nothing was read from, and for scans saved before there was a choice. */
    val reading: ReadingFacts? = null,
    /** The traced outline on the photo, for comparing readings. [corners] are the sized rectangle inside it. */
    val trace: List<ImageFraction> = emptyList(),
    /** How far the real edge may lie from the traced one. Null in scans saved before readings could differ in it. */
    val edge: Um? = null,
    /** The other readings of this photo, with their sizes or why they gave none. None of them is used. */
    val others: List<ClothScan> = emptyList(),
) {
    /** Turns corners found on the unrotated still to match the preview, which is rotated clockwise by [degrees]. */
    fun turned(degrees: Int): ClothScan = copy(
        corners = corners.map { it.turned(degrees) },
        trace = trace.map { it.turned(degrees) },
        others = others.map { it.turned(degrees) },
        skipped = skipped.map { gap -> gap.copy(corners = gap.corners.map { it.turned(degrees) }) },
    )

    fun applyTo(
        input: TapeInput,
    ) = input.copy(length = grain?.toString().orEmpty(), width = width?.toString().orEmpty())
}

// The fallback where a photo cannot be audited (no lens data, no marker detector) or has no table. Always labelled
// an estimate, and never used after an audit refused the photo (decision 0028).
internal object ClothScanner {
    /** The classic reading alone. */
    fun read(photo: Bitmap, table: ScanTable?): ClothScan = guarded {
        when (val found = view(photo, table)) {
            is ScanView.None -> found.scan
            is ScanView.Table -> classicReading(found.view)
        }
    }

    suspend fun read(photo: Bitmap, table: ScanTable?, readings: ClothReadings): ClothScan =
        guarded { readings.read(view(photo, table)) }

    private inline fun guarded(read: () -> ClothScan) = try {
        read()
    } catch (e: CancellationException) {
        throw e
    } catch (_: RuntimeException) {
        ClothScan("Scanner unavailable. Enter tape measurements.")
    }

    private fun pixels(photo: Bitmap) = IntArray(photo.width * photo.height).also {
        photo.getPixels(it, 0, photo.width, 0, 0, photo.width, photo.height)
    }

    private fun coordinates(points: List<ScanPoint>) = FloatArray(points.size * 2) {
        val p = points[it / 2]
        (if (it % 2 == 0) p.x else p.y).toFloat()
    }

    private fun project(points: List<ScanPoint>, matrix: Matrix): List<ScanPoint> {
        val xy = coordinates(points)
        matrix.mapPoints(xy)
        return points.indices.map { ScanPoint(xy[2 * it].toDouble(), xy[2 * it + 1].toDouble()) }
    }

    private fun view(photo: Bitmap, table: ScanTable?): ScanView {
        fun none(message: String) = ScanView.None(ClothScan(message))
        fun frame() = KitCorners(photo.width, photo.height) { y, row ->
            photo.getPixels(row, 0, photo.width, 0, y, photo.width, 1)
        }
        val solved = table?.solve() as? SurveyResult.Solved
        if (solved == null) {
            val possible = frame().unscaledOutline()
            val message = if (possible.isEmpty()) "No scale" else "Possible edges · No scale"
            return ScanView.None(ClothScan("$message. Set up markers or enter tape measurements.", possible))
        }
        val missing = none("Show all six markers clearly or enter tape measurements.")
        val tags = frame().find() ?: return missing
        val centres = tags.map { centre(it) ?: return missing }
        val world = tags.indices.map { id ->
            val p = solved.centres.getValue(TagId(id))
            ScanPoint(p.x.value, p.y.value)
        }
        val invalid = none("Check marker positions and camera angle. Retake or use a tape.")
        val indices = listOf(0, 2, 5, 3)
        val h = Matrix()
        if (!h.setPolyToPoly(
                coordinates(indices.map { centres[it] }), 0, coordinates(indices.map { world[it] }), 0, 4,
            )
        ) {
            return invalid
        }
        val mapped = project(centres, h)
        val squares = project(tags.flatten(), h).chunked(4)
        for (i in world.indices) {
            if (distance(mapped[i], world[i]) !in 0.0..1.0) return invalid
            val side = table.bars[i].value * 1.2
            for (j in 0..3) {
                val d = distance(squares[i][j], squares[i][(j + 1) % 4])
                if (!d.isFinite() || abs(d - side) > 0.6) return invalid
            }
        }
        // Keep the A4 sheets outside the bare, 30 mm sampling ring.
        val left = maxOf(world[0].x, world[3].x)
        val right = minOf(world[2].x, world[5].x)
        val near = world.take(3).maxOf { it.y } + 185
        val far = world.drop(3).minOf { it.y } - 185
        val w = ((right - left) * 2).toInt()
        val height = ((far - near) * 2).toInt()
        if (w !in 121..4096 || height !in 121..4096 || w * height > 8_100_000) {
            return none(SCAN_RANGE)
        }
        val region =
            listOf(ScanPoint(left, far), ScanPoint(right, far), ScanPoint(right, near), ScanPoint(left, near))
        val inverse = Matrix()
        if (!h.invert(inverse)) return invalid
        val source = project(region, inverse)
        if (source.any { it.x !in 0.0..photo.width.toDouble() || it.y !in 0.0..photo.height.toDouble() }) {
            return invalid
        }
        val target = region.map { ScanPoint((it.x - left) * 2, (far - it.y) * 2) }
        val warp = Matrix()
        if (!warp.setPolyToPoly(coordinates(source), 0, coordinates(target), 0, 4)) return invalid
        val needed = w * height * 20L + 32_000_000
        // The marker search leaves up to 96 MB of garbage, which the runtime still counts as used until it collects.
        if (needed > availableHeap()) System.gc()
        if (needed > availableHeap()) return none(SCAN_LOW_MEMORY)
        val crop = Bitmap.createBitmap(w, height, Bitmap.Config.ARGB_8888)
        val rgb = try {
            Canvas(crop).drawBitmap(photo, warp, Paint(Paint.FILTER_BITMAP_FLAG))
            pixels(crop)
        } finally {
            crop.recycle()
        }
        val size = photo.width to photo.height
        fun onPhoto(points: List<ScanPoint>) = project(points.map { ScanPoint(left + it.x, far - it.y) }, inverse)
            .map { ImageFraction(it.x / size.first, it.y / size.second) }
        return ScanView.Table(
            TopView(w, height, rgb) { shape, edge ->
                size(shape, edge, w, height, table, ::onPhoto).copy(trace = shape.trace(edge, ::onPhoto))
            },
        )
    }

    private fun size(
        shape: ClassicMatResult.Outline,
        edge: Um,
        w: Int,
        height: Int,
        table: ScanTable,
        onPhoto: (List<ScanPoint>) -> List<ImageFraction>,
    ): ClothScan {
        if (shape.outer.any { it.x.value !in 30.0..(w * 0.5 - 30) || it.y.value !in 30.0..(height * 0.5 - 30) }) {
            return ClothScan(SCAN_BARE)
        }
        if (shape.skipped.size > MAX_GAPS) return ClothScan(SCAN_GAPS)
        val gaps = shape.gaps(onPhoto)
        val box = rectangularBounds(shape, edge.beyondClassic() / 1e3) ?: return ClothScan(SCAN_HOLES, skipped = gaps)
        return ClothScan(
            "Camera estimate", onPhoto(box), (box[1].x - box[0].x).toInt(), (box[2].y - box[1].y).toInt(), table,
            skipped = gaps, origin = box[0].um(),
        )
    }

    private fun distance(a: ScanPoint, b: ScanPoint) = hypot(a.x - b.x, a.y - b.y)

    // The intersection of diagonals survives perspective. Averaging image corners does not.
    private fun centre(p: List<ScanPoint>): ScanPoint? {
        val a = p[0]
        val b = p[1]
        val dx = p[2].x - a.x
        val dy = p[2].y - a.y
        val ex = p[3].x - b.x
        val ey = p[3].y - b.y
        val t = ((b.x - a.x) * ey - (b.y - a.y) * ex) / (dx * ey - dy * ex)
        return if (t in 0.0..1.0) ScanPoint(a.x + t * dx, a.y + t * dy) else null
    }
}

/** How far the outer edges may lie outside the rectangle that sizes them. */
internal const val MAX_INSET_MM = 5

// The grain runs parallel to the marker rows. Take the inner limit of each edge, never an enclosing box.
// [doubt] is taken off all round, for an edge known less well than the classic reading knows it.
internal fun rectangularBounds(shape: ClassicMatResult.Outline, doubt: Double = 0.0): List<ScanPoint>? {
    val ring = shape.outer
    if (shape.holes.isNotEmpty() || ring.size < 4) return null
    val l = ring.minOf { it.x.value }
    val r = ring.maxOf { it.x.value }
    val t = ring.minOf { it.y.value }
    val b = ring.maxOf { it.y.value }
    if (r - l < 50 + 2 * doubt || b - t < 50 + 2 * doubt) return null
    var inset = 0.0
    for (i in ring.indices) {
        val a = ring[i]
        val next = ring[(i + 1) % ring.size]
        val x = a.x.value
        val y = a.y.value
        val mx = (x + next.x.value) / 2
        val my = (y + next.y.value) / 2
        inset = maxOf(inset, minOf(x - l, r - x, y - t, b - y), minOf(mx - l, r - mx, my - t, b - my))
    }
    if (inset > MAX_INSET_MM) return null
    inset += doubt
    return listOf(
        ScanPoint(l + inset, t + inset), ScanPoint(r - inset, t + inset),
        ScanPoint(r - inset, b - inset), ScanPoint(l + inset, b - inset),
    )
}
