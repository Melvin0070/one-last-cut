package com.onelastcut.core.planning

import com.onelastcut.core.geometry.OffsetResult
import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.TransformUm
import com.onelastcut.core.geometry.offset
import com.onelastcut.core.model.Axis
import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.UncertainPolygon
import com.onelastcut.core.model.VecUm
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToLong

internal sealed interface RestrictedFlatStock {
    data class Ready(
        val problem: Problem,
        val oneWay: Boolean,
        val rawFlaws: List<PolygonRegionUm>,
    ) : RestrictedFlatStock
    data class Refused(val reason: String) : RestrictedFlatStock
}

internal fun prepareRestrictedFlatStock(
    cloth: ClothRecord,
    guard: Um,
    grid: Um,
    gap: Um,
): RestrictedFlatStock {
    fun refuse(reason: String) = RestrictedFlatStock.Refused(reason)
    if (guard.value !in 1..GEOMETRY_LIMIT || grid.value !in 1..GEOMETRY_LIMIT || gap.value !in 1..GEOMETRY_LIMIT) {
        return refuse("Expected a positive base guard, piece gap and grid")
    }
    if (cloth.partial || cloth.grainAxis != Axis.X) {
        return refuse("Expected full cloth with confirmed cloth-frame grain X")
    }
    if (cloth.borders.isNotEmpty()) return refuse("Cloth border bands are outside flat board scope")
    if (cloth.repeat != PrintRepeat.None) return refuse("Print repeats are outside flat board scope")
    val reference = cloth.tableToCloth ?: return refuse("Confirm cloth reference edges first")
    val turn = when (reference.rotationDeg) {
        0.0, -0.0 -> Turn.DEG_0
        90.0, -270.0 -> Turn.DEG_90
        180.0, -180.0 -> Turn.DEG_180
        270.0, -90.0 -> Turn.DEG_270
        else -> return refuse("Only exact quarter-turn cloth frames are supported")
    }
    if (reference.reflected) return refuse("Reflected cloth frames are outside flat board scope")
    val dx = reference.translation.dx.restrictedExactUm() ?: return refuse("Inexact cloth-frame translation")
    val dy = reference.translation.dy.restrictedExactUm() ?: return refuse("Inexact cloth-frame translation")
    val transform = TransformUm(turn, VecUm(dx, dy))
    if (cloth.holes.size > 64 || cloth.flaws.size > 64 - cloth.holes.size) return refuse("Too many cloth obstructions")
    val outline = cloth.outline.vertices.restrictedRing(transform) ?: return refuse("Invalid or inexact cloth outline")
    if (!outline.hasReferenceCorner()) {
        return refuse("Cloth frame does not identify positive reference edges at its origin")
    }
    val holes = cloth.holes.map { hole ->
        hole.vertices.restrictedRing(transform) ?: return refuse("Invalid or inexact cloth hole")
    }
    if (!PolygonRegionUm(outline, holes).isSupportedRegion()) return refuse("Invalid cloth region")
    val guards = (listOf(cloth.outline) + cloth.holes).flatMap { boundary ->
        boundary.restrictedGuards(guard) ?: return refuse("Invalid cloth edge uncertainty")
    }
    val rawFlaws = cloth.flaws.map { flaw ->
        val ring = flaw.polygon.vertices.restrictedRing(transform) ?: return refuse("Invalid or inexact cloth flaw")
        PolygonRegionUm(ring)
    }
    val flaws = rawFlaws.map { raw ->
        val grown = (raw.offset(guard) as? OffsetResult.Offset)?.regions?.singleOrNull()
            ?.takeIf { it.holes.isEmpty() && it.isSupportedRegion() }
            ?: return refuse("Cannot represent guarded flaw using a single ring")
        grown.outer
    }
    return RestrictedFlatStock.Ready(
        Problem(outline, holes, guards, flaws, emptyList(), PrintRepeat.None, emptyList(), gap, grid, emptyList()),
        cloth.oneWay,
        rawFlaws,
    )
}

private fun PolygonUm.hasReferenceCorner(): Boolean {
    val index = vertices.indexOf(PointUm(Um(0), Um(0)))
    if (index < 0 || vertices.any { it.x.value < 0 || it.y.value < 0 }) return false
    val neighbours = listOf(
        vertices[(index + 1) % vertices.size],
        vertices[(index + vertices.lastIndex) % vertices.size],
    )
    return neighbours.any { it.x.value > 0 && it.y.value == 0L } &&
        neighbours.any { it.x.value == 0L && it.y.value > 0 }
}

private fun UncertainPolygon.restrictedGuards(guard: Um): List<Um>? {
    if (vertices.size != uncertainty.size) return null
    return uncertainty.map {
        val margin = it.restrictedMarginUm() ?: return null
        Um(guard.value + margin.value).takeIf { sum -> sum.value <= GEOMETRY_LIMIT } ?: return null
    }
}

internal fun List<PointMm>.restrictedRing(transform: TransformUm): PolygonUm? {
    if (size !in 3..128) return null
    val ring = PolygonUm(
        map {
            PointUm(it.x.restrictedExactUm() ?: return null, it.y.restrictedExactUm() ?: return null)
        },
    )
    return transform.apply(ring).valueOrNull()?.takeIf { result ->
        result.vertices.all { abs(it.x.value) <= GEOMETRY_LIMIT && abs(it.y.value) <= GEOMETRY_LIMIT }
    }
}

internal fun Mm.restrictedExactUm(): Um? {
    val scaled = value * 1_000
    if (!scaled.isFinite() || abs(scaled) > GEOMETRY_LIMIT) return null
    val rounded = scaled.roundToLong()
    // Only float round-trip noise, not sub-micrometre coordinate rounding.
    return Um(rounded).takeIf { abs(scaled - rounded) <= 1e-6 }
}

internal fun Mm.restrictedMarginUm(): Um? {
    val scaled = value * 1_000
    return if (scaled.isFinite() && scaled in 0.0..GEOMETRY_LIMIT.toDouble()) Um(ceil(scaled).toLong()) else null
}
