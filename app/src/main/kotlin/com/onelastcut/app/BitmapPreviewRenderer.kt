package com.onelastcut.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.FileRef
import com.onelastcut.core.model.Layout
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Piece
import com.onelastcut.core.model.PreviewRenderer
import com.onelastcut.core.model.PreviewSet
import com.onelastcut.core.model.RectifiedPlan
import com.onelastcut.core.model.Rigid2D
import com.onelastcut.core.model.Variant
import com.onelastcut.core.model.Verdict
import java.io.File
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * What drawing needs that [PreviewRenderer.render] is not given: the pieces' cut lines, the cloth's frame, and where
 * the raster sits on the table. [RectifiedPlan] does not carry the raster origin (see `ClassicRasterCrop`), so the
 * raster's producer states it as [rasterLeft] and [rasterTop], the table-frame position of its upper-left pixel edge.
 * [verdict] must carry the layout being rendered; it is what [ClothPreviewBuilder] checks before anything is drawn.
 */
data class PreviewScene(
    val verdict: Verdict,
    val variant: Variant,
    val pieces: List<Piece>,
    val cloth: ClothRecord,
    val rasterLeft: Mm,
    val rasterTop: Mm,
)

sealed interface PreviewDrawing {
    data class Drawn(val set: PreviewSet) : PreviewDrawing
    data class NotDrawn(val reason: NotDrawnReason) : PreviewDrawing
}

enum class NotDrawnReason {
    NO_SCENE,
    LAYOUT_NOT_IN_SCENE,

    /** [ClothPreviewBuilder] refused: an unknown piece, an unverified verdict, or no confirmed cloth frame. */
    LAYOUT_NOT_DRAWABLE,
    NO_RASTER,
    RASTER_DOES_NOT_COVER,
}

/**
 * S12's true-cloth preview (T-704) drawn from the metric raster. Files go to `previews/<key>/` under the app-private
 * [filesDir], every one at [OUTPUT_MM_PER_PX]:
 *
 * - `on-cloth.jpg`: the cloth outline's bounding box in the cloth frame, seen from above as in the raster (never
 *   mirrored, so cloth +y is up unless the frame is reflected), cloth dimmed and the placed pieces at full brightness.
 * - `front.jpg`, `back.jpg`: each piece's own pixels as it lies face up once cut, turned a whole number of quarter
 *   turns so its hem is down, on a [GARMENT_MARGIN_MM] margin. Pieces are split by name as S12's vector drawing does.
 *
 * [PreviewSet] has no "no preview" value. When [draw] refuses, [render] returns an empty `asGarment` and an `onCloth`
 * that names a file which does not exist, so a caller storing it fails to read it instead of signing a stand-in
 * picture. Callers that can should use [draw] and handle [PreviewDrawing.NotDrawn].
 */
class BitmapPreviewRenderer(
    private val filesDir: File,
    private val scene: () -> PreviewScene?,
) : PreviewRenderer {
    override fun render(plan: RectifiedPlan, layout: Layout): PreviewSet = when (val drawing = draw(plan, layout)) {
        is PreviewDrawing.Drawn -> drawing.set
        is PreviewDrawing.NotDrawn -> {
            filesDir.resolve(NOT_DRAWN).delete()
            PreviewSet(FileRef(NOT_DRAWN), emptyList())
        }
    }

    fun draw(plan: RectifiedPlan, layout: Layout): PreviewDrawing {
        val scene = scene() ?: return refuse(NotDrawnReason.NO_SCENE)
        val scenedLayout = when (val v = scene.verdict) {
            is Verdict.Fits -> v.layout
            is Verdict.FitsWithJoin -> v.layout
            else -> null
        }
        if (scenedLayout != layout) return refuse(NotDrawnReason.LAYOUT_NOT_IN_SCENE)
        val preview = ClothPreviewBuilder.build(scene.verdict, scene.variant, scene.pieces, scene.cloth)
            ?: return refuse(NotDrawnReason.LAYOUT_NOT_DRAWABLE)
        val frame = scene.cloth.tableToCloth ?: return refuse(NotDrawnReason.LAYOUT_NOT_DRAWABLE)
        if (!plan.mmPerPx.isFinite() || plan.mmPerPx <= 0.0) return refuse(NotDrawnReason.NO_RASTER)
        val left = scene.rasterLeft.value
        val top = scene.rasterTop.value
        if (!left.isFinite() || !top.isFinite()) return refuse(NotDrawnReason.NO_RASTER)

        val file = filesDir.resolve(plan.imageRef.path)
        if (!file.isFile) return refuse(NotDrawnReason.NO_RASTER)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return refuse(NotDrawnReason.NO_RASTER)

        val clothToTable = rigid(frame).inverse() ?: return refuse(NotDrawnReason.LAYOUT_NOT_DRAWABLE)
        val k = 1 / plan.mmPerPx
        val tableToRaster = Affine(k, 0.0, -left * k, 0.0, -k, top * k)
        val clothToRaster = tableToRaster * clothToTable
        val covered = preview.pieces.all { piece ->
            piece.outline.all {
                val (u, v) = clothToRaster.map(it.x, it.y)
                u in 0.0..bounds.outWidth.toDouble() && v in 0.0..bounds.outHeight.toDouble()
            }
        }
        if (!covered) return refuse(NotDrawnReason.RASTER_DOES_NOT_COVER)

        // Decode no finer than the output needs: a full 0.5 mm raster of a saree would not fit in memory.
        var sample = 1
        while (plan.mmPerPx * sample * 2 <= OUTPUT_MM_PER_PX) sample *= 2
        val raster = BitmapFactory.decodeFile(
            file.path,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            },
        ) ?: return refuse(NotDrawnReason.NO_RASTER)
        val decodedToRaster = Affine(
            bounds.outWidth.toDouble() / raster.width, 0.0, 0.0,
            0.0, bounds.outHeight.toDouble() / raster.height, 0.0,
        )
        val rasterToCloth = (clothToRaster.inverse() ?: return refuse(NotDrawnReason.LAYOUT_NOT_DRAWABLE)) *
            decodedToRaster

        // A rigid frame with no reflection keeps the raster's handedness only if cloth +y points up on the page.
        val upSign = if (frame.reflected) 1.0 else -1.0
        val aboveFromCloth = Affine(1.0, 0.0, 0.0, 0.0, upSign, 0.0)

        val dir = filesDir.resolve(PREVIEWS).resolve(key(plan, layout, scene, preview))
        dir.mkdirs()
        try {
            val onCloth = writeOnCloth(dir, raster, rasterToCloth, aboveFromCloth, scene.cloth, frame, preview)
            val front = writeGarment(dir, "front.jpg", raster, rasterToCloth, aboveFromCloth, preview, "back")
                ?: return refuse(NotDrawnReason.LAYOUT_NOT_DRAWABLE).also { dir.deleteRecursively() }
            val back = writeGarment(dir, "back.jpg", raster, rasterToCloth, aboveFromCloth, preview, "front")
                ?: return refuse(NotDrawnReason.LAYOUT_NOT_DRAWABLE).also { dir.deleteRecursively() }
            return PreviewDrawing.Drawn(PreviewSet(onCloth, listOf(front, back)))
        } finally {
            raster.recycle()
        }
    }

    private fun writeOnCloth(
        dir: File,
        raster: Bitmap,
        rasterToCloth: Affine,
        aboveFromCloth: Affine,
        cloth: ClothRecord,
        frame: Rigid2D,
        preview: ClothPreview,
    ): FileRef {
        val toCloth = rigid(frame)
        val outline = cloth.outline.vertices.map { toCloth.map(it.x.value, it.y.value) }
            .map { aboveFromCloth.map(it.first, it.second) }
        val minX = outline.minOf { it.first }
        val minY = outline.minOf { it.second }
        val width = pixels(outline.maxOf { it.first } - minX)
        val height = pixels(outline.maxOf { it.second } - minY)
        val k = 1 / OUTPUT_MM_PER_PX
        val toPage = Affine(k, 0.0, -minX * k, 0.0, k, -minY * k) * aboveFromCloth
        val rasterToPage = (toPage * rasterToCloth).matrix()

        val page = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(page)
        canvas.drawColor(BACKGROUND)
        canvas.drawBitmap(raster, rasterToPage, imagePaint)
        canvas.drawColor(DIM)
        preview.pieces.forEach { piece ->
            val path = path(piece.outline, toPage)
            canvas.save()
            canvas.clipPath(path)
            canvas.drawBitmap(raster, rasterToPage, imagePaint)
            canvas.restore()
            canvas.drawPath(path, outlinePaint)
            piece.hem?.let { (a, b) -> line(canvas, toPage, a, b, borderPaint) }
        }
        preview.folds.forEach { (a, b) -> line(canvas, toPage, a, b, foldPaint) }
        return save(dir, "on-cloth.jpg", page)
    }

    private fun writeGarment(
        dir: File,
        name: String,
        raster: Bitmap,
        rasterToCloth: Affine,
        aboveFromCloth: Affine,
        preview: ClothPreview,
        exclude: String,
    ): FileRef? {
        // Same split as S12's GarmentDrawing, so the files and the screen show the same pieces.
        val shown = preview.pieces.filter { it.name != exclude }
        val turned = shown.map { piece ->
            val hemDown = hemDown(piece, aboveFromCloth) ?: return null
            val toTurned = hemDown * aboveFromCloth
            piece to toTurned
        }
        val body = turned.filter { it.first.name == "front" || it.first.name == "back" }
        val others = turned - body.toSet()
        val ordered = others.filterIndexed { i, _ -> i % 2 == 0 } + body + others.filterIndexed { i, _ -> i % 2 == 1 }

        var x = GARMENT_MARGIN_MM
        var tallest = 0.0
        val placed = ordered.map { (piece, toTurned) ->
            val pts = piece.outline.map { toTurned.map(it.x, it.y) }
            val minX = pts.minOf { it.first }
            val minY = pts.minOf { it.second }
            val w = pts.maxOf { it.first } - minX
            val h = pts.maxOf { it.second } - minY
            val toPage = Affine(1.0, 0.0, x - minX, 0.0, 1.0, GARMENT_MARGIN_MM - minY) * toTurned
            x += w + GARMENT_MARGIN_MM
            tallest = max(tallest, h)
            piece to (Affine(1 / OUTPUT_MM_PER_PX, 0.0, 0.0, 0.0, 1 / OUTPUT_MM_PER_PX, 0.0) * toPage)
        }
        val page = Bitmap.createBitmap(
            pixels(max(x, 2 * GARMENT_MARGIN_MM)),
            pixels(tallest + 2 * GARMENT_MARGIN_MM),
            Bitmap.Config.ARGB_8888,
        )
        val canvas = Canvas(page)
        canvas.drawColor(BACKGROUND)
        placed.forEach { (piece, toPage) ->
            val path = path(piece.outline, toPage)
            canvas.save()
            canvas.clipPath(path)
            canvas.drawBitmap(raster, (toPage * rasterToCloth).matrix(), imagePaint)
            canvas.restore()
            piece.hem?.let { (a, b) -> line(canvas, toPage, a, b, borderPaint) }
        }
        return save(dir, name, page)
    }

    /**
     * The quarter turn that puts the piece's hem (its garment +y) at the bottom of the page. Only a turn: a flip would
     * show the cloth's print mirrored. The garment-to-cloth map is read off [ClothPreviewBuilder]'s own output, the
     * drafted outline against the placed one, so the planner's placement transform is not restated here.
     */
    private fun hemDown(piece: PreviewPiece, aboveFromCloth: Affine): Affine? {
        val g = piece.garmentOutline
        val c = piece.outline
        if (g.size != c.size || g.size < 3) return null
        var best = 1 to 2
        var area = 0.0
        for (j in 1 until g.size) {
            for (k in j + 1 until g.size) {
                val a = abs(cross(g[j].x - g[0].x, g[j].y - g[0].y, g[k].x - g[0].x, g[k].y - g[0].y))
                if (a > area) {
                    area = a
                    best = j to k
                }
            }
        }
        if (area <= 0.0) return null
        val (j, k) = best
        val garment = Affine(g[j].x - g[0].x, g[k].x - g[0].x, 0.0, g[j].y - g[0].y, g[k].y - g[0].y, 0.0)
        val cloth = Affine(c[j].x - c[0].x, c[k].x - c[0].x, 0.0, c[j].y - c[0].y, c[k].y - c[0].y, 0.0)
        val linear = cloth * (garment.inverse() ?: return null)
        val (dx, dy) = (aboveFromCloth * linear).map(0.0, 1.0)
        return when {
            near(dx, 0.0) && near(dy, 1.0) -> Affine.IDENTITY
            near(dx, 1.0) && near(dy, 0.0) -> Affine(0.0, -1.0, 0.0, 1.0, 0.0, 0.0)
            near(dx, 0.0) && near(dy, -1.0) -> Affine(-1.0, 0.0, 0.0, 0.0, -1.0, 0.0)
            near(dx, -1.0) && near(dy, 0.0) -> Affine(0.0, 1.0, 0.0, -1.0, 0.0, 0.0)
            else -> null
        }
    }

    private fun save(dir: File, name: String, page: Bitmap): FileRef {
        val part = dir.resolve("$name.part")
        part.outputStream().use { page.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
        page.recycle()
        val file = dir.resolve(name)
        check(part.renameTo(file)) { "Could not move ${part.name} into place" }
        return FileRef(file.relativeTo(filesDir).path)
    }

    private fun key(plan: RectifiedPlan, layout: Layout, scene: PreviewScene, preview: ClothPreview): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val parts = listOf(plan.imageRef.path, plan.mmPerPx, layout, scene.rasterLeft, scene.rasterTop)
        (parts + listOf(scene.cloth.tableToCloth, preview)).forEach { digest.update(it.toString().toByteArray()) }
        return digest.digest().take(8).joinToString("") { "%02x".format(it) }
    }

    private fun refuse(reason: NotDrawnReason) = PreviewDrawing.NotDrawn(reason)

    private companion object {
        const val PREVIEWS = "previews"
        const val NOT_DRAWN = "$PREVIEWS/not-drawn.jpg"
        const val OUTPUT_MM_PER_PX = 1.0
        const val GARMENT_MARGIN_MM = 20.0
        const val JPEG_QUALITY = 90
        const val BACKGROUND = 0xFF26282C.toInt()
        const val DIM = 0xA6000000.toInt()

        val imagePaint = Paint(Paint.FILTER_BITMAP_FLAG)
        val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = 0xFFF4F1EA.toInt()
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 5f
            color = 0xFFE0A030.toInt()
        }
        val foldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            color = 0xFFF4F1EA.toInt()
        }

        fun pixels(mm: Double) = max(1, ceil(mm / OUTPUT_MM_PER_PX - 1e-9).toInt())

        fun near(a: Double, b: Double) = abs(a - b) < 1e-6

        fun cross(ax: Double, ay: Double, bx: Double, by: Double) = ax * by - ay * bx

        /** Table to cloth, as [Rigid2D] states it: reflection about x, then rotation, then translation. */
        fun rigid(frame: Rigid2D): Affine {
            val r = Math.toRadians(frame.rotationDeg)
            val f = if (frame.reflected) -1.0 else 1.0
            return Affine(
                cos(r), -sin(r) * f, frame.translation.dx.value,
                sin(r), cos(r) * f, frame.translation.dy.value,
            )
        }

        fun path(points: List<DrawPoint>, transform: Affine) = Path().apply {
            points.forEachIndexed { i, p ->
                val (x, y) = transform.map(p.x, p.y)
                if (i == 0) moveTo(x.toFloat(), y.toFloat()) else lineTo(x.toFloat(), y.toFloat())
            }
            close()
        }

        fun line(canvas: Canvas, transform: Affine, a: DrawPoint, b: DrawPoint, paint: Paint) {
            val (ax, ay) = transform.map(a.x, a.y)
            val (bx, by) = transform.map(b.x, b.y)
            canvas.drawLine(ax.toFloat(), ay.toFloat(), bx.toFloat(), by.toFloat(), paint)
        }
    }
}

/** `x' = a·x + b·y + c`, `y' = d·x + e·y + f`, in doubles until the last step so millimetres do not drift. */
internal data class Affine(val a: Double, val b: Double, val c: Double, val d: Double, val e: Double, val f: Double) {
    fun map(x: Double, y: Double) = (a * x + b * y + c) to (d * x + e * y + f)

    /** This after [other]. */
    operator fun times(other: Affine) = Affine(
        a * other.a + b * other.d, a * other.b + b * other.e, a * other.c + b * other.f + c,
        d * other.a + e * other.d, d * other.b + e * other.e, d * other.c + e * other.f + f,
    )

    fun inverse(): Affine? {
        val det = a * e - b * d
        if (!det.isFinite() || abs(det) < 1e-12) return null
        return Affine(e / det, -b / det, (b * f - c * e) / det, -d / det, a / det, (c * d - a * f) / det)
    }

    fun matrix() = Matrix().apply {
        setValues(
            floatArrayOf(a.toFloat(), b.toFloat(), c.toFloat(), d.toFloat(), e.toFloat(), f.toFloat(), 0f, 0f, 1f),
        )
    }

    companion object {
        val IDENTITY = Affine(1.0, 0.0, 0.0, 0.0, 1.0, 0.0)
    }
}
