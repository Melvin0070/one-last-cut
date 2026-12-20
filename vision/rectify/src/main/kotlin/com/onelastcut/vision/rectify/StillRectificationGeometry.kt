package com.onelastcut.vision.rectify

import com.onelastcut.core.model.CaptureMeta
import com.onelastcut.core.model.Homography
import com.onelastcut.core.model.IntrinsicsSource
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.TableSurvey
import com.onelastcut.core.model.TagId
import java.util.Collections
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private val kitIds = (0..5).map(::TagId).toSet()
private const val PAD_MM = 10.0

internal fun surveyedCorners(survey: TableSurvey, rotations: Map<TagId, Double>): List<SurveyedTagCorners>? {
    if (survey.id.value.isBlank() || survey.residualMm !in 0.0..1.0 ||
        survey.tagPositions.keys != kitIds || rotations.keys != kitIds
    ) {
        return null
    }
    val half = TAG_SIDE_MM / 2
    val offsets = listOf(-half to half, -half to -half, half to -half, half to half)
    return kitIds.map { id ->
        val centre = survey.tagPositions.getValue(id)
        val angle = rotations.getValue(id)
        if (!centre.x.value.isFinite() || !centre.y.value.isFinite() || !angle.isFinite()) return null
        val c = cos(angle)
        val s = sin(angle)
        val corners = offsets.map { (x, y) ->
            PointMm(Mm(centre.x.value + c * x - s * y), Mm(centre.y.value + s * x + c * y))
        }
        if (!corners.map(PointMm::plane).winds(1)) return null
        SurveyedTagCorners(id, centre, corners)
    }.takeIf { validSurveyLayout(it.map { tag -> tag.centre.plane() }) }
}

internal fun innerTagHull(tags: List<SurveyedTagCorners>): List<PointMm>? {
    val middle = PlanePoint(tags.map { it.centre.x.value }.average(), tags.map { it.centre.y.value }.average())
    val inner = tags.map { tag -> tag.corners.minBy { (it.plane() - middle).norm() } }
        .distinct().sortedWith(compareBy({ it.x.value }, { it.y.value }))
    fun chain(points: List<PointMm>): List<PointMm> {
        val result = mutableListOf<PointMm>()
        for (point in points) {
            while (result.size >= 2) {
                val end = result.last().plane()
                val prev = result[result.lastIndex - 1].plane()
                if ((end - prev).cross(point.plane() - end) > 0) break
                result.removeAt(result.lastIndex)
            }
            result.add(point)
        }
        return result.dropLast(1)
    }
    // Keep the measurement domain separate from the enclosing, padded image rectangle.
    val hull = chain(inner) + chain(inner.asReversed())
    return Collections.unmodifiableList(hull).takeIf { it.size >= 3 }
}

internal fun paddedBounds(hull: List<PointMm>) = MetricRasterBounds(
    Mm(hull.minOf { it.x.value } - PAD_MM), Mm(hull.minOf { it.y.value } - PAD_MM),
    Mm(hull.maxOf { it.x.value } + PAD_MM), Mm(hull.maxOf { it.y.value } + PAD_MM),
)

internal fun SensorIntrinsics.matches(meta: CaptureMeta): Boolean =
    source != IntrinsicsSource.ASSUMED && source == meta.intrinsicsSource &&
        fx.isFinite() && fx > 0 && fy.isFinite() && fy > 0 &&
        cx in 0.0..(meta.widthPx - 1.0) && cy in 0.0..(meta.heightPx - 1.0)

/** The cross product of the first two columns of K⁻¹H gives the plane normal in camera coordinates. */
internal fun maxStillIncidence(imageToTable: Homography, k: SensorIntrinsics, hull: List<PointMm>): Double? {
    val inv = adjugate(imageToTable.rowMajor.toDoubleArray())
    if (hull.size < 3) return null
    fun column(i: Int) = Ray(
        (inv[i] - k.cx * inv[i + 6]) / k.fx,
        (inv[i + 3] - k.cy * inv[i + 6]) / k.fy,
        inv[i + 6],
    )
    val x = column(0)
    val y = column(1)
    val xAxis = x.unit() ?: return null
    val yAxis = y.unit() ?: return null
    val normal = xAxis.cross(yAxis).unit() ?: return null
    val origin = column(2)
    val depth = abs(normal.dot(origin))
    if (!depth.isFinite() || depth <= 0) return null
    // The normal component is constant over the plane; the norm of the transverse component is convex.
    // Its maximum over the hull is attained at a vertex. No preview estimate is used.
    return hull.maxOf { point ->
        val vx = point.x.value
        val vy = point.y.value
        val ray = Ray(
            x.x * vx + y.x * vy + origin.x,
            x.y * vx + y.y * vy + origin.y,
            x.z * vx + y.z * vy + origin.z,
        )
        val transverse = ray.cross(normal).norm()
        if (!transverse.isFinite()) return null
        Math.toDegrees(atan2(transverse, depth))
    }
}

private fun PointMm.plane() = PlanePoint(x.value, y.value)

private data class Ray(val x: Double, val y: Double, val z: Double) {
    fun cross(other: Ray) = Ray(y * other.z - z * other.y, z * other.x - x * other.z, x * other.y - y * other.x)
    fun dot(other: Ray) = x * other.x + y * other.y + z * other.z
    fun norm() = hypot(hypot(x, y), z)
    fun unit(): Ray? {
        val length = norm()
        return if (length.isFinite() && length > 0) Ray(x / length, y / length, z / length) else null
    }
}
