package com.onelastcut.vision.rectify

import com.onelastcut.core.model.Homography
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.TagId
import java.util.Collections
import org.opencv.core.CvException
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.objdetect.ArucoDetector
import org.opencv.objdetect.DetectorParameters
import org.opencv.objdetect.Objdetect

/** What one live frame shows of the markers. It coaches the tailor and arms the shutter. It never measures cloth. */
sealed interface PreviewTags {
    /** Four outer corners per marker found, in frame pixels. The rest is null until all six are found. */
    data class Seen(
        val corners: Map<TagId, List<Pair<Double, Double>>>,
        val imageToTable: Homography? = null,
        val maxIncidenceDeg: Double? = null,
        val moved: TagId? = null,
    ) : PreviewTags

    /** Native detection did not load or failed. */
    data object DetectorUnavailable : PreviewTags
}

/** One table's markers in the live stream (section 5.2). Call from one analysis thread. */
class PreviewTagLocator(private val centres: Map<TagId, PointMm>) {
    /** [intrinsics] must describe a frame of this size. Without them the viewing angle stays unknown, not assumed. */
    fun locate(widthPx: Int, heightPx: Int, luma: ByteArray, intrinsics: SensorIntrinsics?): PreviewTags {
        require(luma.size == widthPx * heightPx)
        return try {
            val decoder = previewDecoder ?: return PreviewTags.DetectorUnavailable
            previewTags(decoder.quads(widthPx, heightPx, luma), centres, intrinsics)
        } catch (_: LinkageError) {
            PreviewTags.DetectorUnavailable
        } catch (_: CvException) {
            PreviewTags.DetectorUnavailable
        }
    }
}

private val previewDecoder: ArucoDetector? by lazy {
    if (!nativeDetectorReady) {
        null
    } else {
        ArucoDetector(
            Objdetect.getPredefinedDictionary(Objdetect.DICT_APRILTAG_36h11),
            // The slower AprilTag refinement is kept for the still; a live frame only needs to coach.
            DetectorParameters().apply { set_cornerRefinementMethod(Objdetect.CORNER_REFINE_SUBPIX) },
        )
    }
}

private fun ArucoDetector.quads(width: Int, height: Int, luma: ByteArray): List<DetectedTagCorners> {
    val image = Mat(height, width, CvType.CV_8UC1)
    val ids = Mat()
    val corners = mutableListOf<Mat>()
    try {
        image.put(0, 0, luma)
        detectMarkers(image, corners, ids)
        val id = IntArray(1)
        return corners.mapIndexedNotNull { index, quad ->
            ids.get(index, 0, id)
            val points = if (TagId(id[0]) in kitIds) readCorners(quad, width, height) else null
            points?.let { DetectedTagCorners(TagId(id[0]), it) }
        }
    } finally {
        for (quad in corners) quad.release()
        ids.release()
        image.release()
    }
}

internal fun previewTags(
    quads: List<DetectedTagCorners>,
    centres: Map<TagId, PointMm>,
    intrinsics: SensorIntrinsics?,
): PreviewTags.Seen {
    // Two sightings of one id cannot both be the marker, so neither counts as found.
    val found = quads.groupBy { it.id }.values.mapNotNull { it.singleOrNull() }.sortedBy { it.id.value }
    val corners = Collections.unmodifiableMap(found.associate { tag -> tag.id to tag.corners.map { it.x to it.y } })
    val seen = PreviewTags.Seen(corners)
    if (found.size != kitIds.size || centres.keys != kitIds) return seen
    val table = found.map { centres.getValue(it.id).plane() }
    val image = found.map { tag -> tag.corners.map { PlanePoint(it.x, it.y) }.diagonalCentre() ?: return seen }
    val fit = fitTableToImage(table, image)?.takeIf { it.supports(table, image) } ?: return seen
    val offsets = found.indices.map { ((fit.imageToTable.map(image[it]) ?: return seen) - table[it]).norm() }
    val worst = offsets.indices.maxBy { offsets[it] }
    val turns = rotationsFromStill(found, centres) ?: return seen
    val hull = innerTagHull(
        found.map {
            val centre = centres.getValue(it.id)
            SurveyedTagCorners(it.id, centre, squareAt(centre, turns.getValue(it.id)))
        },
    )
    val transform = Homography(Collections.unmodifiableList(fit.imageToTable.rowMajor()))
    return seen.copy(
        imageToTable = transform,
        maxIncidenceDeg = intrinsics?.let { k -> hull?.let { maxStillIncidence(transform, k, it) } },
        moved = found[worst].id.takeIf { offsets[worst] > MAX_PREVIEW_OFFSET_MM },
    )
}

/** Section 5.2. Coarser than the still audit: it only catches a marker that is clearly out of place. */
private const val MAX_PREVIEW_OFFSET_MM = 2.0
