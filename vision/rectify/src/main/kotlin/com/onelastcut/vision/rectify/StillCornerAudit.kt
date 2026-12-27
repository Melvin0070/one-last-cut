package com.onelastcut.vision.rectify

import com.onelastcut.core.model.Homography
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.TagId
import java.util.Collections
import kotlin.math.abs
import kotlin.math.sqrt

/** Undistorted if required by the caller, in an unmirrored sensor frame: x right, y down. */
internal data class StillPixel(val x: Double, val y: Double)

/** Four outer black-border corners in matching decoded marker order, with negative signed area in the sensor frame. */
internal data class DetectedTagCorners(val id: TagId, val corners: List<StillPixel>)

/** The validated surveyed centre and four 120 mm square corners in matching marker order, with positive signed area. */
internal data class SurveyedTagCorners(val id: TagId, val centre: PointMm, val corners: List<PointMm>)

internal data class StillTagGeometry(
    val id: TagId,
    val printScale: Double,
    val edgeErrors: List<Mm>,
    val centreError: Mm,
)

sealed interface CornerRefusal {
    data class MarkerSet(val missing: Set<TagId>, val repeated: Set<TagId>, val unexpected: Set<TagId>) : CornerRefusal
    data class InvalidQuadrilateral(val id: TagId, val frame: CornerFrame) : CornerRefusal
    data object InvalidSurveyLayout : CornerRefusal
    data object UnreliableTransform : CornerRefusal
    data class PrintScale(val byTag: Map<TagId, Double>) : CornerRefusal
    data class TagOutlier(val id: TagId, val errorPx: Double) : CornerRefusal
    data class TagSize(val id: TagId, val edgeIndex: Int, val error: Mm) : CornerRefusal
    data class TagPosition(val id: TagId, val error: Mm) : CornerRefusal
    data class Reprojection(val rmsPx: Double) : CornerRefusal
}

enum class CornerFrame { IMAGE, TABLE }

internal sealed interface StillCornerAudit {
    /** Corner geometry only. Not a MeasurementAudit or permission to measure cloth or produce a raster. */
    data class Consistent(
        val imageToTable: Homography,
        val rmsPx: Double,
        val perTag: List<StillTagGeometry>,
        val refinement: FitRefinement,
    ) : StillCornerAudit
    data class Refused(val reason: CornerRefusal) : StillCornerAudit
}

internal const val TAG_SIDE_MM = 120.0
private const val MAX_SCALE_ERROR = 0.005
private const val MAX_EDGE_ERROR_MM = 0.6
private val tableIds = (0..5).map(::TagId)

/**
 * Six-marker audit with a linear acceptance gate followed by bounded geometric corner refinement.
 * It does not run USAC/MAGSAC, resolve duplicate detections or accept a five-tag still.
 */
internal fun auditStillCorners(
    detections: List<DetectedTagCorners>,
    survey: List<SurveyedTagCorners>,
    tolerance: StillTolerance = StillTolerance.PROPOSED,
): StillCornerAudit {
    fun refuse(reason: CornerRefusal) = StillCornerAudit.Refused(reason)
    val detected = detections.filter { it.id in tableIds }
    markerSetError(survey.map { it.id })?.let { return refuse(it) }
    markerSetError(detected.map { it.id })?.let { return refuse(it) }
    val byId = detected.associateBy { it.id }
    val tags = survey.sortedBy { it.id.value }.map { record ->
        val table = record.corners.map(PointMm::plane)
        val image = byId.getValue(record.id).corners.map { PlanePoint(it.x, it.y) }
        val tableCentre = record.centre.plane()
        if (!tableCentre.isFinite() || !table.winds(1) || table.diagonalCentre() == null) {
            return refuse(CornerRefusal.InvalidQuadrilateral(record.id, CornerFrame.TABLE))
        }
        val imageCentre = if (image.winds(-1)) image.diagonalCentre() else null
        if (imageCentre == null) return refuse(CornerRefusal.InvalidQuadrilateral(record.id, CornerFrame.IMAGE))
        TagPairing(record.id, tableCentre, imageCentre, table, image)
    }
    val tableCentres = tags.map { it.tableCentre }
    val imageCentres = tags.map { it.imageCentre }
    if (!validSurveyLayout(tableCentres)) return refuse(CornerRefusal.InvalidSurveyLayout)
    val tableCorners = tags.flatMap { it.table }
    val imageCorners = tags.flatMap { it.image }

    val centreFit = fitTableToImage(tableCentres, imageCentres)
        ?.takeIf { it.supports(tableCorners, imageCorners) }
        ?: return refuse(CornerRefusal.UnreliableTransform)
    val scales = tags.associate { tag ->
        val edges = edgeLengths(centreFit.imageToTable, tag.image) ?: return refuse(CornerRefusal.UnreliableTransform)
        tag.id to edges.average() / TAG_SIDE_MM
    }
    if (scales.values.all { it > 1 + MAX_SCALE_ERROR } || scales.values.all { it < 1 - MAX_SCALE_ERROR }) {
        return refuse(CornerRefusal.PrintScale(Collections.unmodifiableMap(scales)))
    }

    // A suspect tag must not be able to drag the all-corner fit enough to mask its own outlier.
    // A five-tag fit is only evidence for naming a refusal, never a transform returned to the caller.
    tagOutlier(tags, tableCorners, imageCorners, tolerance)?.let { return refuse(it) }
    val fullFit = fitTableToImage(tableCorners, imageCorners)
        ?.takeIf { it.supports(tableCorners, imageCorners) }
        ?: return refuse(CornerRefusal.UnreliableTransform)
    // Refinement may improve an accepted transform, never rescue a failed linear audit.
    val linearAudit = auditFit(tags, scales, fullFit, FitRefinement.LINEAR_FALLBACK, tolerance)
    if (linearAudit is StillCornerAudit.Refused) return linearAudit
    val refined = refineTableToImage(tableCorners, imageCorners, fullFit)
    val refinedAudit = auditFit(tags, scales, refined.fit, refined.path, tolerance)
    return if (refinedAudit is StillCornerAudit.Consistent) refinedAudit else linearAudit
}

private fun auditFit(
    tags: List<TagPairing>,
    scales: Map<TagId, Double>,
    fullFit: Projective.ProjectivePair,
    refinement: FitRefinement,
    tolerance: StillTolerance,
): StillCornerAudit {
    fun refuse(reason: CornerRefusal) = StillCornerAudit.Refused(reason)
    val errors = tags.map { cornerErrors(fullFit.tableToImage, it) ?: return refuse(CornerRefusal.UnreliableTransform) }
    for ((index, error) in errors.withIndex()) {
        val peak = error.shape.max()
        if (peak > tolerance.cornerPx) return refuse(CornerRefusal.TagOutlier(tags[index].id, peak))
    }
    val perTag = tags.map { tag ->
        val edges = edgeLengths(fullFit.imageToTable, tag.image) ?: return refuse(CornerRefusal.UnreliableTransform)
        val edgeErrors = edges.map { Mm(it - TAG_SIDE_MM) }
        val centre = fullFit.imageToTable.map(tag.imageCentre) ?: return refuse(CornerRefusal.UnreliableTransform)
        val centreError = (centre - tag.tableCentre).norm()
        if (!centreError.isFinite()) return refuse(CornerRefusal.UnreliableTransform)
        val edge = edgeErrors.indexOfFirst { abs(it.value) > MAX_EDGE_ERROR_MM }
        if (edge >= 0) return refuse(CornerRefusal.TagSize(tag.id, edge, edgeErrors[edge]))
        if (centreError >
            tolerance.markerPosition.value
        ) {
            return refuse(CornerRefusal.TagPosition(tag.id, Mm(centreError)))
        }
        StillTagGeometry(tag.id, scales.getValue(tag.id), Collections.unmodifiableList(edgeErrors), Mm(centreError))
    }
    val shapeRms = rms(errors.flatMap { it.shape })
    if (shapeRms > tolerance.cornerRmsPx) return refuse(CornerRefusal.Reprojection(shapeRms))
    val rms = rms(errors.flatMap { it.raw })
    return StillCornerAudit.Consistent(
        Homography(Collections.unmodifiableList(fullFit.imageToTable.rowMajor())),
        rms,
        Collections.unmodifiableList(perTag),
        refinement,
    )
}

private data class TagPairing(
    val id: TagId,
    val tableCentre: PlanePoint,
    val imageCentre: PlanePoint,
    val table: List<PlanePoint>,
    val image: List<PlanePoint>,
)

private fun markerSetError(ids: List<TagId>): CornerRefusal.MarkerSet? {
    val missing = tableIds.toSet() - ids.toSet()
    val repeated = ids.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
    val unexpected = ids.toSet() - tableIds.toSet()
    return if (missing.isEmpty() && repeated.isEmpty() && unexpected.isEmpty()) {
        null
    } else {
        CornerRefusal.MarkerSet(missing, repeated, unexpected)
    }
}

internal fun validSurveyLayout(p: List<PlanePoint>): Boolean =
    p.toSet().size == tableIds.size &&
        listOf(p[0], p[1], p[4], p[3]).winds(1) && listOf(p[1], p[2], p[5], p[4]).winds(1)

private fun edgeLengths(transform: Projective, image: List<PlanePoint>): List<Double>? {
    val mapped = image.map { transform.map(it) ?: return null }
    return mapped.indices.map { i -> (mapped[(i + 1) % 4] - mapped[i]).norm() }
        .takeIf { lengths -> lengths.all(Double::isFinite) }
}

/** [shape] is what is left of [raw] once the marker's own mean shift, which a survey error causes, is removed. */
private class CornerErrors(val raw: List<Double>, val shape: List<Double>)

private fun cornerErrors(transform: Projective, tag: TagPairing): CornerErrors? {
    val offsets = tag.table.indices.map { i -> (transform.map(tag.table[i]) ?: return null) - tag.image[i] }
    if (offsets.any { !it.isFinite() }) return null
    val shift = PlanePoint(offsets.map { it.x }.average(), offsets.map { it.y }.average())
    return CornerErrors(offsets.map { it.norm() }, offsets.map { (it - shift).norm() })
}

private fun rms(errors: List<Double>) = sqrt(errors.sumOf { it * it } / errors.size)

private fun centreErrorMm(fit: Projective.ProjectivePair, tag: TagPairing): Double? =
    fit.imageToTable.map(tag.imageCentre)?.let { (it - tag.tableCentre).norm() }?.takeIf(Double::isFinite)

private fun tagOutlier(
    tags: List<TagPairing>,
    tableCorners: List<PlanePoint>,
    imageCorners: List<PlanePoint>,
    tolerance: StillTolerance,
): CornerRefusal.TagOutlier? {
    val suspects = tags.mapNotNull { omitted ->
        val rest = tags.filter { it.id != omitted.id }
        val fit = fitTableToImage(rest.flatMap { it.table }, rest.flatMap { it.image })
            ?.takeIf { it.supports(tableCorners, imageCorners) }
            ?: return@mapNotNull null
        val good = rest.all { tag ->
            val shape = cornerErrors(fit.tableToImage, tag)?.shape ?: return@all false
            val shift = centreErrorMm(fit, tag) ?: return@all false
            shape.all { it <= tolerance.cornerPx } && shift <= tolerance.markerPosition.value
        }
        val heldOut = cornerErrors(fit.tableToImage, omitted)?.raw?.max() ?: return@mapNotNull null
        val shift = centreErrorMm(fit, omitted) ?: return@mapNotNull null
        // Below a pixel the detector cannot tell a moved marker from noise; the position limit still applies to it.
        if (good && heldOut > tolerance.cornerPx && shift > tolerance.heldOutMarker.value) {
            CornerRefusal.TagOutlier(omitted.id, heldOut)
        } else {
            null
        }
    }
    return suspects.maxByOrNull { it.errorPx }
}
