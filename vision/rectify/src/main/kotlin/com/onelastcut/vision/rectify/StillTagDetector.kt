package com.onelastcut.vision.rectify

import com.onelastcut.core.model.TagId
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.opencv.android.OpenCVLoader
import org.opencv.core.Core
import org.opencv.core.CvException
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.objdetect.ArucoDetector
import org.opencv.objdetect.DetectorParameters
import org.opencv.objdetect.Objdetect

internal sealed interface StillTagDetection {
    /** Raw distorted sensor pixels, not a measurement, still identity, or calibrated raster. */
    class Detected(val widthPx: Int, val heightPx: Int, val tags: List<DetectedTagCorners>) : StillTagDetection
    data class Refused(val reason: StillTagRefusal) : StillTagDetection
}

internal enum class StillTagRefusal {
    INPUT_EXTENT,
    BUSY,
    NATIVE_UNAVAILABLE,
    NATIVE_FAILURE,
    INVALID_CORNERS,
    INCOMPLETE_OR_DUPLICATE_SET,
}

/**
 * Reads packed 8-bit luma (row-major, x right/y down) of a full, unmirrored sensor still.
 * The caller must keep [luma] unchanged until this returns and establish the input's origin and orientation
 * independently. This does not crop, rotate, resize, or inspect a JPEG. The output is in #181's winding.
 * Cancellation discards the result, but cannot interrupt OpenCV's synchronous native call.
 */
internal suspend fun detectStillTags(widthPx: Int, heightPx: Int, luma: ByteArray): StillTagDetection =
    withContext(Dispatchers.Default) {
        ensureActive()
        if (!validExtent(widthPx, heightPx, luma.size)) return@withContext refuse(StillTagRefusal.INPUT_EXTENT)
        if (!detectionInProgress.compareAndSet(false, true)) return@withContext refuse(StillTagRefusal.BUSY)
        try {
            val decoder = stillDecoder ?: return@withContext refuse(StillTagRefusal.NATIVE_UNAVAILABLE)
            ensureActive()
            val detected = detect(decoder, widthPx, heightPx, luma)
            ensureActive()
            detected
        } catch (_: LinkageError) {
            refuse(StillTagRefusal.NATIVE_UNAVAILABLE)
        } catch (_: CvException) {
            refuse(StillTagRefusal.NATIVE_FAILURE)
        } finally {
            detectionInProgress.set(false)
        }
    }

// Bound concurrent native working sets and reject oversize stills rather than resampling them.
private val detectionInProgress = AtomicBoolean()
private const val MAX_SIDE = 6144
private const val MAX_PIXELS = 16_000_000L
private const val EXPECTED_VERSION = "4.14.0"
private fun validExtent(width: Int, height: Int, bytes: Int): Boolean {
    val area = width.toLong() * height
    return width in 1..MAX_SIDE && height in 1..MAX_SIDE && area <= MAX_PIXELS && area == bytes.toLong()
}

// Java bindings own the algorithm wrappers for their lifetime and offer no close(). Reuse one instance.
private val stillDecoder: ArucoDetector? by lazy {
    if (!OpenCVLoader.initLocal() || Core.getVersionString() != EXPECTED_VERSION) {
        null
    } else {
        ArucoDetector(
            Objdetect.getPredefinedDictionary(Objdetect.DICT_APRILTAG_36h11),
            DetectorParameters().apply {
                set_cornerRefinementMethod(Objdetect.CORNER_REFINE_APRILTAG)
                set_cornerRefinementMaxIterations(30)
                set_cornerRefinementMinAccuracy(0.1)
                set_aprilTagQuadDecimate(0f)
            },
        )
    }
}

private fun detect(decoder: ArucoDetector, width: Int, height: Int, luma: ByteArray): StillTagDetection {
    val image = Mat()
    val ids = Mat()
    val corners = mutableListOf<Mat>()
    try {
        image.create(height, width, CvType.CV_8UC1)
        if (image.put(0, 0, luma) != luma.size) return refuse(StillTagRefusal.NATIVE_FAILURE)
        decoder.detectMarkers(image, corners, ids)
        if (ids.total() != corners.size.toLong()) return refuse(StillTagRefusal.NATIVE_FAILURE)
        if (corners.isEmpty()) return refuse(StillTagRefusal.INCOMPLETE_OR_DUPLICATE_SET)
        if (ids.cols() != 1 || ids.type() != CvType.CV_32SC1) return refuse(StillTagRefusal.NATIVE_FAILURE)
        val tagId = IntArray(1)
        val tags = sortedMapOf<Int, DetectedTagCorners>()
        for ((index, quad) in corners.withIndex()) {
            if (ids.get(index, 0, tagId) != Int.SIZE_BYTES) return refuse(StillTagRefusal.NATIVE_FAILURE)
            val id = tagId.single()
            if (id !in 0..5) continue
            if (id in tags) return refuse(StillTagRefusal.INCOMPLETE_OR_DUPLICATE_SET)
            val points = readCorners(quad, width, height) ?: return refuse(StillTagRefusal.INVALID_CORNERS)
            tags[id] = DetectedTagCorners(TagId(id), points)
        }
        if (tags.size != 6) return refuse(StillTagRefusal.INCOMPLETE_OR_DUPLICATE_SET)
        return StillTagDetection.Detected(width, height, Collections.unmodifiableList(tags.values.toList()))
    } finally {
        corners.forEach(Mat::release)
        ids.release()
        image.release()
    }
}

private fun readCorners(quad: Mat, width: Int, height: Int): List<StillPixel>? {
    if (quad.total() != 4L || quad.type() != CvType.CV_32FC2) return null
    val xy = FloatArray(8)
    if (quad.get(0, 0, xy) != xy.size * Float.SIZE_BYTES) return null
    val points = (0..3).map { StillPixel(xy[2 * it].toDouble(), xy[2 * it + 1].toDouble()) }
    if (points.any { !(it.x >= 0 && it.x < width && it.y >= 0 && it.y < height) }) return null
    if (!points.map { PlanePoint(it.x, it.y) }.winds(1)) return null
    // OpenCV starts at the decoded code's top-left and traverses clockwise in the y-down frame.
    // Reverse the winding for #181 without changing that physical starting corner.
    return Collections.unmodifiableList(listOf(points[0], points[3], points[2], points[1]))
}

private fun refuse(reason: StillTagRefusal) = StillTagDetection.Refused(reason)
