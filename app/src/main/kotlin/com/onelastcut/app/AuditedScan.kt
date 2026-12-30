package com.onelastcut.app

import android.graphics.Matrix
import android.os.Build
import android.util.AtomicFile
import com.onelastcut.core.model.CaptureId
import com.onelastcut.core.model.CaptureMeta
import com.onelastcut.core.model.FileRef
import com.onelastcut.core.model.GateState
import com.onelastcut.core.model.Homography
import com.onelastcut.core.model.IntrinsicsSource
import com.onelastcut.core.model.MeasurementAudit
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Posture
import com.onelastcut.core.model.RectifiedPlan
import com.onelastcut.core.model.Refused
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.Still
import com.onelastcut.core.model.SurveyId
import com.onelastcut.core.model.TableSurvey
import com.onelastcut.core.model.Um
import com.onelastcut.vision.capture.CameraJpeg
import com.onelastcut.vision.capture.ClothRegion
import com.onelastcut.vision.capture.SurveyResult
import com.onelastcut.vision.capture.meta
import com.onelastcut.vision.reading.ClassicMatResult
import com.onelastcut.vision.reading.ClassicMatSegmenter
import com.onelastcut.vision.rectify.AuditedStillRectifier
import com.onelastcut.vision.rectify.MetricRasterSink
import com.onelastcut.vision.rectify.MissingRotations
import com.onelastcut.vision.rectify.RotationBasis
import com.onelastcut.vision.rectify.SensorEvidenceSource
import com.onelastcut.vision.rectify.SensorIntrinsics
import com.onelastcut.vision.rectify.SensorStillEvidence
import com.onelastcut.vision.rectify.StillLensPath
import com.onelastcut.vision.rectify.StillRectification
import com.onelastcut.vision.rectify.SurveyRotationsSource
import com.onelastcut.vision.rectify.encodeMetricRasterJpeg
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/** Why a photo of a surveyed table was only estimated. Saved with the order. */
@Serializable
internal enum class EstimateReason { NO_LENS_DATA, NO_DETECTOR, NO_SHOT_DATA }

@Serializable
internal data class LensRecord(
    val fx: Double,
    val fy: Double,
    val cx: Double,
    val cy: Double,
    val source: IntrinsicsSource,
)

/**
 * What the camera reported with the saved photo, or why the photo cannot be audited. [notAudited] and the pair of
 * [meta] and [lens] exclude each other. Rescanning reads this again, so the same photo gets the same treatment.
 */
@Serializable
internal data class ShotRecord(
    val meta: CaptureMeta? = null,
    val lens: LensRecord? = null,
    val manual: Boolean = false,
    val notAudited: EstimateReason? = null,
)

internal fun shotRecord(image: CameraJpeg, gates: GateState, manual: Boolean): ShotRecord {
    val shot = image.optics?.shot
    val lens = image.optics?.camera?.intrinsics(image.widthPx, image.heightPx)
    return when {
        lens == null -> ShotRecord(manual = manual, notAudited = EstimateReason.NO_LENS_DATA)
        // A zoomed or cropped photo has another optical centre than the one the lens data describe.
        shot == null || !shot.fullFrame -> ShotRecord(manual = manual, notAudited = EstimateReason.NO_SHOT_DATA)
        else -> ShotRecord(
            image.meta(CaptureId(UUID.randomUUID().toString()), gates),
            LensRecord(lens.fx, lens.fy, lens.cx, lens.cy, lens.source),
            manual,
        )
    }
}

/** What stands behind an audited size. No accuracy test has run on a studio table, so the guard is the unmeasured one. */
@Serializable
internal data class ScanAudit(
    val measurement: MeasurementAudit,
    val guard: Mm,
    val accuracyMeasured: Boolean,
    val lensChecked: Boolean,
    val rotationsFromStill: Boolean,
)

/** An audited top view. [origin] is the table point at the upper-left raster edge; y falls going down. */
internal class TableRaster(
    val widthPx: Int,
    val heightPx: Int,
    val origin: PointMm,
    val mmPerPx: Double,
    val rgba: ByteArray,
)

internal sealed interface AuditedPhoto {
    data class No(val refusal: Refused) : AuditedPhoto
    class Yes(val plan: RectifiedPlan, val raster: TableRaster, val audit: ScanAudit) : AuditedPhoto
}

internal fun interface PhotoAudit {
    fun audit(folder: File, photo: OrderPhoto, shot: ShotRecord, survey: TableSurvey): AuditedPhoto
}

internal fun ScanTable.survey(): TableSurvey? = (solve() as? SurveyResult.Solved)?.let {
    TableSurvey(SurveyId("studio-table"), it.centres, it.rms.value, emptyMap())
}

internal fun rasterName(photo: OrderPhoto) = "table-${photo.path}"

/** The still, through marker detection and the full audit. [Dispatchers.Default], for seconds. */
internal object StillAudit : PhotoAudit {
    override fun audit(folder: File, photo: OrderPhoto, shot: ShotRecord, survey: TableSurvey): AuditedPhoto {
        val meta = checkNotNull(shot.meta)
        var kept: StillRectification.Audited? = null
        val rectifier = AuditedStillRectifier(
            folder, Build.MODEL, Posture.NEAR_NADIR,
            SensorEvidenceSource { still ->
                shot.lens?.let { lens ->
                    SensorStillEvidence(
                        still.meta.captureId, still.imageRef, Sha256(photo.hash),
                        SensorIntrinsics(lens.fx, lens.fy, lens.cx, lens.cy, lens.source),
                        // Nobody has run the straight-edge test on any phone yet (decision 0028).
                        StillLensPath.UNCHECKED, still.meta.distortionCorrection,
                    )
                }
            },
            // The studio's table setup takes tape readings only, so it has no anchor photos to take turns from.
            SurveyRotationsSource { null },
            MetricRasterSink { audited -> store(folder, rasterName(photo), audited)?.also { kept = audited } },
            MissingRotations.READ_FROM_STILL,
        )
        val still = Still(FileRef(photo.path), photo.rotation, meta, null, shot.manual)
        val plan = when (val result = rectifier.rectify(still, survey)) {
            is Refused -> return AuditedPhoto.No(result)
            is RectifiedPlan -> result
        }
        val audited = checkNotNull(kept)
        val frame = audited.frame
        return AuditedPhoto.Yes(
            plan,
            TableRaster(
                frame.width, frame.height, PointMm(frame.origin.x, frame.origin.y), frame.mmPerPx.value,
                audited.copyRgba(),
            ),
            ScanAudit(
                plan.audit, plan.baseGuard, plan.accuracyMeasured,
                lensChecked = audited.lensPath == StillLensPath.NO_CORRECTION_REQUIRED,
                rotationsFromStill = audited.rotationBasis == RotationBasis.THIS_STILL,
            ),
        )
    }

    private fun store(folder: File, name: String, audited: StillRectification.Audited): FileRef? {
        val jpeg = encodeMetricRasterJpeg(audited) ?: return null
        val file = AtomicFile(File(folder, name))
        return try {
            val stream = file.startWrite()
            try {
                stream.write(jpeg)
                file.finishWrite(stream)
                FileRef(name)
            } catch (_: IOException) {
                file.failWrite(stream)
                null
            }
        } catch (_: IOException) {
            null
        }
    }
}

internal sealed interface ClothTrace {
    data class Refused(val scan: ClothScan) : ClothTrace
    class Traced(
        val shape: ClassicMatResult.Outline,
        val gaps: List<ScanGap>,
        val onPhoto: (List<ScanPoint>) -> List<ImageFraction>?,
    ) : ClothTrace
}

/**
 * Reads a nearly rectangular cloth from an audited photo, for planning on its own outline. A refused audit is the
 * answer: it is never estimated instead.
 */
internal object AuditedScanner {
    suspend fun read(
        folder: File,
        photo: OrderPhoto,
        shot: ShotRecord,
        table: ScanTable,
        audit: PhotoAudit = StillAudit,
        checker: ClothChecker = ClothChecker(),
    ): ClothScan = withContext(Dispatchers.Default) {
        val survey = table.survey() ?: return@withContext ClothScan(SCAN_RANGE)
        try {
            when (val result = audit.audit(folder, photo, shot, survey)) {
                is AuditedPhoto.No -> ClothScan(SCAN_REFUSED, basis = ScanBasis.AUDITED, refusal = result.refusal)
                is AuditedPhoto.Yes -> {
                    var view: CheckedView? = null
                    val scan = measure(result, survey, table, checkNotNull(shot.meta)) { view = it }
                    (
                        view?.takeIf {
                            scan.grain != null
                        }?.let { scan.copy(check = checker.check(it)) } ?: scan
                        ).turned(photo.rotation)
                }
            }
        } catch (_: OutOfMemoryError) {
            ClothScan(SCAN_LOW_MEMORY)
        }
    }

    /** The traced cloth alone, for a cloth that has been cut and need not be a rectangle any more. */
    suspend fun trace(
        folder: File,
        photo: OrderPhoto,
        shot: ShotRecord,
        table: ScanTable,
        audit: PhotoAudit,
    ): ClothTrace = withContext(Dispatchers.Default) {
        val survey = table.survey() ?: return@withContext ClothTrace.Refused(ClothScan(SCAN_RANGE))
        try {
            when (val result = audit.audit(folder, photo, shot, survey)) {
                is AuditedPhoto.No -> ClothTrace.Refused(
                    ClothScan(SCAN_REFUSED, basis = ScanBasis.AUDITED, refusal = result.refusal),
                )
                is AuditedPhoto.Yes -> trace(result, survey, checkNotNull(shot.meta))
            }
        } catch (_: OutOfMemoryError) {
            ClothTrace.Refused(ClothScan(SCAN_LOW_MEMORY))
        }
    }

    private fun trace(
        photo: AuditedPhoto.Yes,
        survey: TableSurvey,
        meta: CaptureMeta,
        seen: (CheckedView) -> Unit = {},
    ): ClothTrace {
        fun refuse(message: String) = ClothTrace.Refused(ClothScan(message))
        val raster = photo.raster
        val region = ClothRegion.of(survey.tagPositions) ?: return refuse(SCAN_RANGE)
        val x0 = ceil((region.left - raster.origin.x.value) / raster.mmPerPx).toInt()
        val x1 = floor((region.right - raster.origin.x.value) / raster.mmPerPx).toInt()
        val y0 = ceil((raster.origin.y.value - region.far) / raster.mmPerPx).toInt()
        val y1 = floor((raster.origin.y.value - region.near) / raster.mmPerPx).toInt()
        val w = x1 - x0
        val h = y1 - y0
        if (x0 < 0 || y0 < 0 || x1 > raster.widthPx || y1 > raster.heightPx ||
            w !in 121..4096 || h !in 121..4096 || w * h > 8_100_000
        ) {
            return refuse(SCAN_RANGE)
        }
        val rgb = IntArray(w * h) {
            val i = ((y0 + it / w) * raster.widthPx + x0 + it % w) * 4
            (raster.rgba[i].toInt() and 255 shl 16) or (raster.rgba[i + 1].toInt() and 255 shl 8) or
                (raster.rgba[i + 2].toInt() and 255)
        }
        val shape = ClassicMatSegmenter.segment(w, h, rgb, matPresent = true) as? ClassicMatResult.Outline
            ?: return refuse(SCAN_UNCLEAR)
        val wide = w * raster.mmPerPx
        val high = h * raster.mmPerPx
        val bare = ClothRegion.BARE_MAT_MM
        if (shape.outer.any { it.x.value !in bare..(wide - bare) || it.y.value !in bare..(high - bare) }) {
            return refuse(SCAN_BARE)
        }
        fun onTable(p: ScanPoint) = ScanPoint(
            raster.origin.x.value + x0 * raster.mmPerPx + p.x,
            raster.origin.y.value - y0 * raster.mmPerPx - p.y,
        )
        // Outside the markers' inner corners the transform is extrapolated, and nothing there was audited.
        if (shape.outer.any { !inside(photo.plan.tagHull.vertices, onTable(ScanPoint(it.x.value, it.y.value))) }) {
            return refuse(SCAN_BARE)
        }
        if (shape.skipped.size > MAX_GAPS) return refuse(SCAN_GAPS)
        fun onPhoto(points: List<ScanPoint>) = photoPoints(photo.plan.imageToTable, points.map(::onTable))
            ?.map { ImageFraction((it.x + 0.5) / meta.widthPx, (it.y + 0.5) / meta.heightPx) }
        seen(CheckedView(w, h, rgb, shape, ::onPhoto))
        return ClothTrace.Traced(shape, shape.gaps(::onPhoto), ::onPhoto)
    }

    private fun measure(
        photo: AuditedPhoto.Yes,
        survey: TableSurvey,
        table: ScanTable,
        meta: CaptureMeta,
        seen: (CheckedView) -> Unit,
    ): ClothScan {
        val traced = when (val result = trace(photo, survey, meta, seen)) {
            is ClothTrace.Refused -> return result.scan
            is ClothTrace.Traced -> result
        }
        val (shape, gaps) = traced.shape to traced.gaps
        val squared = when (val result = squarePhoto(shape, Um((photo.audit.guard.value * 1_000).roundToLong()))) {
            is SquaredPhoto.Refused ->
                return ClothScan(result.message, basis = ScanBasis.AUDITED, skipped = gaps, cause = result.cause)
            is SquaredPhoto.Ready -> result
        }
        val size = nominalRectangle(shape, squared.cloth)
        val plan = squared.cloth.planArea().ring().vertices.map { ScanPoint(it.x.value / 1e3, it.y.value / 1e3) }
        return ClothScan(
            "Audited photo", traced.onPhoto(plan) ?: return ClothScan(SCAN_RANGE),
            ((size.right.value - size.left.value) / 1_000).toInt(),
            ((size.bottom.value - size.top.value) / 1_000).toInt(), table,
            ScanPixels(meta.widthPx, meta.heightPx, 1), ScanBasis.AUDITED, audit = photo.audit,
            skipped = gaps, origin = PointUm(size.left, size.top), outline = squared.outline,
        )
    }

    private fun inside(hull: List<PointMm>, p: ScanPoint): Boolean {
        val sides = hull.indices.map { i ->
            val a = ScanPoint(hull[i].x.value, hull[i].y.value)
            val b = hull[(i + 1) % hull.size].let { ScanPoint(it.x.value, it.y.value) }
            (b - a).cross(p - a)
        }
        return sides.all { it >= 0 } || sides.all { it <= 0 }
    }

    /** For drawing only; the sizes never pass through these floats. */
    private fun photoPoints(imageToTable: Homography, points: List<ScanPoint>): List<ScanPoint>? {
        val back = Matrix()
        val there = Matrix().apply { setValues(imageToTable.rowMajor.map(Double::toFloat).toFloatArray()) }
        if (!there.invert(back)) return null
        val xy = points.flatMap { listOf(it.x.toFloat(), it.y.toFloat()) }.toFloatArray()
        back.mapPoints(xy)
        return points.indices.map { ScanPoint(xy[2 * it].toDouble(), xy[2 * it + 1].toDouble()) }
    }
}
