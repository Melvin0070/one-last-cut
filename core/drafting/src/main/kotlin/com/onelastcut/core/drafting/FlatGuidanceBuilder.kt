package com.onelastcut.core.drafting

import com.onelastcut.core.geometry.OffsetResult
import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.TransformResult
import com.onelastcut.core.geometry.TransformUm
import com.onelastcut.core.geometry.offset
import com.onelastcut.core.model.Axis
import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.GuidanceBuilder
import com.onelastcut.core.model.Layout
import com.onelastcut.core.model.LineUm
import com.onelastcut.core.model.MarkingPlan
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Piece
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.SearchBasis
import com.onelastcut.core.model.SolvePiece
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VecUm
import com.onelastcut.core.model.Verdict
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToLong

/** Why [FlatGuidanceBuilder] issued no steps. */
enum class GuidanceRefusal { CLOTH, UNSUPPORTED, REFERENCES, GEOMETRY, NOT_VERIFIED, OFF_TAPE }

sealed interface GuidanceResult {
    data class Ready(val plan: MarkingPlan) : GuidanceResult
    data class Refused(val reason: GuidanceRefusal) : GuidanceResult
}

/**
 * The production [GuidanceBuilder] for flat, single-layer layouts of rectangular pieces.
 *
 * It does not trust the layout it is given. It rebuilds the solve problem from the cloth record with the shop's
 * [baseGuard], [pieceGap] and [grid], then the marking renderer re-checks every placement exactly (cloth clearance,
 * flaws, piece gap) after rounding to the tape. Anything it cannot verify is refused, never approximated.
 * The interface returns a plain [MarkingPlan], so a refusal there is a plan with no steps; call [build] for the reason.
 * Folds, borders, print repeats, joins and curved or darted pieces are not yet supported and are refused.
 */
class FlatGuidanceBuilder(
    private val baseGuard: Um,
    private val pieceGap: Um,
    private val grid: Um,
) : GuidanceBuilder {
    override fun marking(cloth: ClothRecord, layout: Layout, pieces: List<Piece>): MarkingPlan =
        when (val result = build(cloth, layout, pieces)) {
            is GuidanceResult.Ready -> result.plan
            is GuidanceResult.Refused -> REFUSED
        }

    fun build(cloth: ClothRecord, layout: Layout, pieces: List<Piece>): GuidanceResult {
        fun refuse(reason: GuidanceRefusal) = GuidanceResult.Refused(reason)
        if (baseGuard.value !in 1..LIMIT || pieceGap.value !in 1..LIMIT || grid.value !in 1..LIMIT) {
            return refuse(GuidanceRefusal.NOT_VERIFIED)
        }
        if (cloth.partial || cloth.grainAxis != Axis.X || cloth.borders.isNotEmpty() ||
            cloth.repeat != PrintRepeat.None
        ) {
            return refuse(GuidanceRefusal.UNSUPPORTED)
        }
        val stock = cloth.stock() ?: return refuse(GuidanceRefusal.CLOTH)
        val references = stock.outline.references() ?: return refuse(GuidanceRefusal.REFERENCES)
        val seamToSolver = TransformUm(Turn.DEG_270)
        val solve = pieces.map { piece ->
            val cut = piece.cutLine.vertices.exactRing(seamToSolver) ?: return refuse(GuidanceRefusal.GEOMETRY)
            SolvePiece(piece.id, cut, piece.turns, emptyList(), null, null)
        }
        val problem = Problem(
            stock.outline, stock.holes, stock.guards, stock.flaws, emptyList(), PrintRepeat.None, solve, pieceGap,
            grid, emptyList(),
        )
        // The renderer demands a verified flat fit. This is a claim it re-checks, not one it trusts.
        val claim = Verdict.Fits(
            layout, FoldScheme.FLAT, Um(0), null,
            SearchBasis(
                grid, pieces.flatMap { it.turns }.toSet(), stock.guards.maxBy { it.value }, pieceGap,
                Proof.SAFE_LAYOUT, 0, 0, 0,
            ),
        )
        return when (val rendered = buildVerifiedFlatMarking(problem, claim, pieces, references)) {
            is FlatMarkingResult.Ready -> GuidanceResult.Ready(rendered.plan)
            is FlatMarkingResult.Refused -> refuse(
                when (rendered.reason) {
                    FlatMarkingRefusal.NOT_VERIFIED -> GuidanceRefusal.NOT_VERIFIED
                    FlatMarkingRefusal.UNSUPPORTED -> GuidanceRefusal.UNSUPPORTED
                    FlatMarkingRefusal.REFERENCES -> GuidanceRefusal.REFERENCES
                    FlatMarkingRefusal.GEOMETRY -> GuidanceRefusal.GEOMETRY
                    FlatMarkingRefusal.OFF_TAPE -> GuidanceRefusal.OFF_TAPE
                },
            )
        }
    }

    private class Stock(
        val outline: PolygonUm,
        val holes: List<PolygonUm>,
        val guards: List<Um>,
        val flaws: List<PolygonUm>,
    )

    private fun ClothRecord.stock(): Stock? {
        val frame = tableToCloth ?: return null
        if (frame.reflected) return null
        val turn = when (frame.rotationDeg) {
            0.0, -0.0 -> Turn.DEG_0
            90.0, -270.0 -> Turn.DEG_90
            180.0, -180.0 -> Turn.DEG_180
            270.0, -90.0 -> Turn.DEG_270
            else -> return null
        }
        val transform = TransformUm(
            turn,
            VecUm(frame.translation.dx.exactUm() ?: return null, frame.translation.dy.exactUm() ?: return null),
        )
        if (holes.size + flaws.size > 64) return null
        val outline = this.outline.vertices.exactRing(transform) ?: return null
        val holes = this.holes.map { it.vertices.exactRing(transform) ?: return null }
        val guards = (listOf(this.outline) + this.holes).flatMap { boundary ->
            if (boundary.vertices.size != boundary.uncertainty.size) return null
            boundary.uncertainty.map { extra ->
                val margin = extra.value * 1_000
                if (!margin.isFinite() || margin !in 0.0..LIMIT.toDouble()) return null
                Um(baseGuard.value + ceil(margin).toLong()).takeIf { it.value <= LIMIT } ?: return null
            }
        }
        // As in planning: flaws are grown by the base guard and must stay a single ring.
        val flaws = flaws.map { flaw ->
            val raw = flaw.polygon.vertices.exactRing(transform) ?: return null
            val grown = (PolygonRegionUm(raw).offset(baseGuard) as? OffsetResult.Offset)?.regions?.singleOrNull()
            grown?.takeIf { it.holes.isEmpty() }?.outer ?: return null
        }
        return Stock(outline, holes, guards, flaws)
    }

    private companion object {
        const val LIMIT = 100_000_000L
        val REFUSED = MarkingPlan(null, emptyList())
    }
}

/** The approved reference corner is the cloth-frame origin, with one outline side along +x and one along +y. */
private fun PolygonUm.references(): ApprovedFlatReferences? {
    val origin = PointUm(Um(0), Um(0))
    val index = vertices.indexOf(origin)
    if (index < 0 || vertices.any { it.x.value < 0 || it.y.value < 0 }) return null
    val neighbours =
        listOf(vertices[(index + 1) % vertices.size], vertices[(index + vertices.lastIndex) % vertices.size])
    val along = neighbours.singleOrNull { it.x.value > 0 && it.y.value == 0L } ?: return null
    val across = neighbours.singleOrNull { it.x.value == 0L && it.y.value > 0 } ?: return null
    return ApprovedFlatReferences(LineUm(origin, along), LineUm(across, origin))
}

private fun Mm.exactUm(): Um? {
    val scaled = value * 1_000
    if (!scaled.isFinite() || abs(scaled) > 100_000_000L) return null
    val rounded = scaled.roundToLong()
    return Um(rounded).takeIf { abs(scaled - rounded) <= 1e-6 }
}

private fun List<PointMm>.exactRing(transform: TransformUm): PolygonUm? {
    if (size !in 3..128) return null
    val ring = PolygonUm(map { PointUm(it.x.exactUm() ?: return null, it.y.exactUm() ?: return null) })
    return (transform.apply(ring) as? TransformResult.Success)?.value
}
