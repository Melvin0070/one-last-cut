package com.onelastcut.vision.reading

import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.Polygon
import com.onelastcut.core.model.UncertainPolygon
import kotlin.math.ceil

internal enum class EdgeRefineReason { INPUT, WORK_LIMIT, RASTER_SUPPORT, CONFIDENCE_BAND, CANDIDATE_TOPOLOGY }

internal data class EdgeRefineAudit(val sampled: Int, val accepted: Int, val atLimit: Int) {
    val snapAtLimitPct: Double get() = if (sampled == 0) 0.0 else 100.0 * atLimit / sampled
}

internal data class EdgeRefineHighlight(val ring: Int, val segment: Int)

internal sealed interface EdgeRefineResult {
    /** Estimate only. The caller must surface audit and highlights and must not bypass cloth confirmation. */
    data class Estimated(
        val outer: UncertainPolygon,
        val holes: List<UncertainPolygon>,
        val highlights: List<EdgeRefineHighlight>,
        val audit: EdgeRefineAudit,
    ) : EdgeRefineResult

    /** For preview only: no solver-ready uncertainty is manufactured for a refused candidate. */
    data class Retained(
        val outer: Polygon,
        val holes: List<Polygon>,
        val reason: EdgeRefineReason,
        val audit: EdgeRefineAudit,
    ) : EdgeRefineResult
}

/**
 * Pass the selected decoder probability directly to refinement, without thresholding or copying it.
 * [registration] must describe the Lab L* and certified contours from this same 0.5 mm grid;
 * [origin] is the upper-left pixel edge in table coordinates. Keep [lightness] stable during the call.
 * An estimate still needs caller confirmation and presentation of its audit and highlights.
 */
internal fun refineAdmittedMaskEdges(
    proposal: ModelMaskAdmissionResult.Proposal,
    registration: ModelMaskAdmissionRegistration,
    origin: PointMm,
    lightness: FloatArray,
    outer: Polygon,
    holes: List<Polygon> = emptyList(),
): EdgeRefineResult {
    if (proposal.candidate.registration !== registration) {
        return EdgeRefineResult.Retained(outer, holes, EdgeRefineReason.INPUT, EdgeRefineAudit(0, 0, 0))
    }
    return refineEdges(EdgeRefineRaster(origin, lightness, proposal.candidate), outer, holes)
}

/**
 * Post-contouring portion of §4. The caller supplies an already certified, registered 0.5 mask region
 * (including all confirmed holes) and co-registered Lab L* and unsmoothed decoder probability. No logits,
 * contour extraction, colour conversion, measurement certification or solver hand-off happen here.
 * Vertices of the certified region must be on the micrometre grid. Do not mutate buffers during refinement.
 */
internal fun refineEdges(
    raster: EdgeRefineRaster,
    outer: Polygon,
    holes: List<Polygon> = emptyList(),
): EdgeRefineResult {
    val original = (listOf(outer) + holes).map { it.vertices }
    var sampled = 0
    var accepted = 0
    var atLimit = 0
    fun audit() = EdgeRefineAudit(sampled, accepted, atLimit)
    fun retain(reason: EdgeRefineReason) = EdgeRefineResult.Retained(outer, holes, reason, audit())
    if (!raster.validShape() || !edgeRefineValidRegion(original) ||
        original.any { it.any { p -> edgeRefineGridPoint(p) != p } }
    ) {
        return retain(EdgeRefineReason.INPUT)
    }
    val sampler = EdgeRefineSampler(raster)
    val estimates = ArrayList<EdgeRefineRing>()
    var remaining = EDGE_MAX_VERTICES
    for ((index, ring) in original.withIndex()) {
        val path = EdgeRefinePath.create(ring, remaining) ?: return retain(EdgeRefineReason.WORK_LIMIT)
        remaining -= path.points.size
        val direction = edgeRefineWinding(ring) * if (index == 0) 1 else -1
        val normals = path.points.indices.map { path.normal(it, direction) }
        val probes = path.points.indices.map { i ->
            val normal = normals[i] ?: return retain(EdgeRefineReason.CANDIDATE_TOPOLOGY)
            when (val probe = edgeRefineProbe(sampler, path.points[i], normal)) {
                is EdgeRefineProbe.Unsupported -> return retain(probe.reason)
                is EdgeRefineProbe.Sample -> {
                    sampled++
                    if (probe.offset != null) accepted++
                    if (probe.atLimit) atLimit++
                    probe
                }
            }
        }
        estimates.add(edgeRefineRing(path, probes, normals, direction))
    }
    val detailed = estimates.map { it.detailed }
    val reduced = estimates.map { it.polygon.vertices }
    fun sameWinding(rings: List<List<PointMm>>) = rings.indices.all {
        edgeRefineWinding(rings[it]) ==
            edgeRefineWinding(original[it])
    }
    if (!edgeRefineValidRegion(detailed) || !edgeRefineValidRegion(reduced) || !sameWinding(detailed) ||
        !sameWinding(reduced)
    ) {
        return retain(EdgeRefineReason.CANDIDATE_TOPOLOGY)
    }
    val polygons = estimates.map { it.polygon }
    val highlights = polygons.flatMapIndexed { r, polygon ->
        polygon.vertices.indices.mapNotNull { s ->
            val length = (polygon.vertices[(s + 1) % polygon.vertices.size].vec() - polygon.vertices[s].vec()).length()
            if (length > 50 && polygon.uncertainty[s].value > 10) EdgeRefineHighlight(r, s) else null
        }
    }
    return EdgeRefineResult.Estimated(polygons.first(), polygons.drop(1), highlights, audit())
}

internal fun PointMm.vec() = EdgeRefineVec(x.value, y.value)

internal class EdgeRefinePath private constructor(
    val points: List<EdgeRefineVec>,
    val corners: List<Int>,
    val positions: List<Double>,
    private val perimeter: Double,
) {
    fun normal(index: Int, direction: Int): EdgeRefineVec? {
        val radius = minOf(2.5, perimeter / 4)
        val t = positions[index]
        val chord = at(t + radius) - at(t - radius)
        val length = chord.length()
        return if (length < 0.001) null else EdgeRefineVec(chord.y, -chord.x) * (direction / length)
    }

    fun nearby(index: Int): List<Int> {
        val neighbours = mutableListOf(index)
        for (step in listOf(-1, 1)) {
            var i = (index + step).mod(points.size)
            while (i != index) {
                val gap = ((positions[i] - positions[index]) * step).mod(perimeter)
                if (gap > 2.5 || i in neighbours) break
                neighbours.add(i)
                i = (i + step).mod(points.size)
            }
        }
        return neighbours
    }

    private fun at(position: Double): EdgeRefineVec {
        val t = position.mod(perimeter)
        val found = positions.binarySearch(t)
        if (found >= 0) return points[found]
        val i = -found - 2
        val j = (i + 1) % points.size
        val end = if (j == 0) perimeter else positions[j]
        return points[i] + (points[j] - points[i]) * ((t - positions[i]) / (end - positions[i]))
    }

    companion object {
        fun create(vertices: List<PointMm>, capacity: Int): EdgeRefinePath? {
            val points = ArrayList<EdgeRefineVec>()
            val corners = ArrayList<Int>()
            val positions = ArrayList<Double>()
            var total = 0.0
            for (i in vertices.indices) {
                val a = vertices[i].vec()
                val line = vertices[(i + 1) % vertices.size].vec() - a
                val length = line.length()
                val steps = ceil(length).toInt()
                if (steps > capacity - points.size) return null
                corners.add(points.size)
                // Preserve certified corners while subdividing intervals to at most 1 mm.
                for (j in 0 until steps) {
                    points.add(a + line * (j.toDouble() / steps))
                    positions.add(total + length * j / steps)
                }
                total += length
            }
            return EdgeRefinePath(points, corners, positions, total)
        }
    }
}
