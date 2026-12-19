package com.onelastcut.vision.reading

import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.UncertainPolygon
import kotlin.math.ceil

internal data class EdgeRefineRing(val detailed: List<PointMm>, val polygon: UncertainPolygon)

internal fun edgeRefineRing(
    path: EdgeRefinePath,
    probes: List<EdgeRefineProbe.Sample>,
    normals: List<EdgeRefineVec?>,
    direction: Int,
): EdgeRefineRing {
    val points = path.points.mapIndexed { i, raw ->
        val probe = probes[i]
        if (probe.offset == null) {
            raw
        } else {
            val filtered = median(path.nearby(i).map { probes[it].offset ?: 0.0 }.toDoubleArray())
            // Limit the filter to attenuation: it must not introduce a move unsupported by this local profile.
            val offset = filtered.coerceIn(minOf(0.0, probe.offset), maxOf(0.0, probe.offset))
            raw + checkNotNull(normals[i]) * offset
        }
    }.map { edgeRefineGridPoint(PointMm(Mm(it.x), Mm(it.y))) }
    val kept = if (probes.all { it.offset == null }) path.corners else simplify(points)
    val uncertainty = kept.mapIndexed { i, start ->
        val stop = kept.getOrElse(i + 1) { points.size }
        val a = points[start].vec()
        val chord = points[stop % points.size].vec() - a
        val length = chord.length()
        var dpOut = 0.0
        var rejected = 0
        val widths = DoubleArray(stop - start + 1)
        for (j in start..stop) {
            val index = j % points.size
            widths[j - start] = probes[index].bandWidth
            if (probes[index].offset == null) rejected++
            if (length > 0) dpOut = maxOf(dpOut, direction * (points[index].vec() - a).cross(chord) / length)
        }
        widths.sort()
        val p90 = widths[ceil(0.9 * widths.size).toInt() - 1]
        val penalty = if (rejected > widths.size / 2.0) 0.5 else 0.0
        Mm(ceil((maxOf(0.5, p90) + dpOut + penalty) * 2) / 2)
    }
    return EdgeRefineRing(points, UncertainPolygon(kept.map { points[it] }, uncertainty))
}

private fun simplify(points: List<PointMm>): List<Int> {
    val vectors = points.map { it.vec() }
    val first = vectors.first()
    val split = vectors.indices.maxBy { (vectors[it] - first).length() }
    if (split == 0) return points.indices.toList()
    val kept = sortedSetOf(0, split)
    val pending = ArrayDeque<Pair<Int, Int>>()
    pending.addLast(0 to split)
    pending.addLast(split to points.size)
    while (pending.isNotEmpty()) {
        val (start, stop) = pending.removeLast()
        val a = vectors[start]
        val chord = vectors[stop % points.size] - a
        val lengthSquared = chord.dot(chord)
        var distance = 1.0
        var farthest = -1
        for (i in start + 1 until stop) {
            val delta = vectors[i] - a
            val fraction = if (lengthSquared == 0.0) 0.0 else (delta.dot(chord) / lengthSquared).coerceIn(0.0, 1.0)
            val gap = (delta - chord * fraction).length()
            if (gap > distance) {
                farthest = i
                distance = gap
            }
        }
        if (farthest >= 0) {
            kept.add(farthest)
            pending.addLast(start to farthest)
            pending.addLast(farthest to stop)
        }
    }
    return kept.toList()
}
