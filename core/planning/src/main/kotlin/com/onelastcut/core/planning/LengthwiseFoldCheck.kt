package com.onelastcut.core.planning

import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.TransformUm
import com.onelastcut.core.geometry.coversWithClearance
import com.onelastcut.core.geometry.isSeparatedFrom
import com.onelastcut.core.model.LineUm
import com.onelastcut.core.model.Link
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.SolvePiece
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VecUm

/** This geometry check cannot issue an order verdict, even if a particular crease has no usable placement. */
sealed interface LengthwiseFoldCheck {
    data class Verified(
        val placedHalf: PolygonUm,
        val reflectedHalf: PolygonUm,
        val unfoldedCutLine: PolygonUm,
    ) : LengthwiseFoldCheck

    data class Warning(val reason: Reason) : LengthwiseFoldCheck

    enum class Reason { UNSUPPORTED_INPUT, INVALID_PLACEMENT, BLOCKED_LAYER }
}

/**
 * Checks one proposed independent half-piece placement on a confirmed lengthwise crease. [at] is the
 * cloth-frame location of the solve origin. The caller chooses the crease and a nonnegative slip guard.
 * Checks only geometry, not fold logistics, cut order, or any other placement. A warning means only
 * this input or this placement could not be verified. The original flat problem remains authoritative.
 *
 * The intersection of the two free layers is tested implicitly: the placed half must fit the original
 * free cloth AND its reflection must fit the same original free cloth. This avoids clipping, rounding,
 * or replacing a concave region by its bounds. The larger of the read boundary guards is used everywhere
 * (including holes), plus [slipGuard]. Flaws have already received the base guard and get only slip here.
 */
fun verifyLengthwiseFold(
    problem: Problem,
    crease: LineUm,
    turn: Turn,
    at: PointUm,
    slipGuard: Um,
): LengthwiseFoldCheck {
    val unsupported = LengthwiseFoldCheck.Warning(LengthwiseFoldCheck.Reason.UNSUPPORTED_INPUT)
    val snapshot = problem.foldSnapshot() ?: return unsupported
    val piece = snapshot.pieces.singleOrNull() ?: return unsupported
    val environment = FoldEnvironment.prepare(snapshot, crease, slipGuard) ?: return unsupported
    val whole = prepareFoldHalf(piece, crease) ?: return unsupported
    return environment.verify(piece, whole, turn, at)
}

internal fun prepareFoldHalf(piece: SolvePiece, crease: LineUm): PolygonUm? {
    val mark = piece.fold ?: return null
    if (mark.onto.size > 64 || mark.onto.none(crease::sameSegment)) return null
    return piece.unfolded()
}

internal class FoldEnvironment private constructor(
    private val crease: LineUm,
    private val constraints: Constraints,
) {
    internal val reflection = TransformUm(translation = VecUm(Um(0), Um(2 * crease.from.y.value)), reflected = true)
    internal val guard get() = constraints.guard

    fun clearsCloth(cut: PolygonRegionUm): Boolean =
        constraints.cloth.coversWithClearance(cut, guard) &&
            constraints.flaws.all { it.isSeparatedFrom(cut, constraints.slipGuard) }

    fun verify(piece: SolvePiece, whole: PolygonUm, turn: Turn, at: PointUm): LengthwiseFoldCheck {
        val invalid = LengthwiseFoldCheck.Warning(LengthwiseFoldCheck.Reason.INVALID_PLACEMENT)
        if (turn !in piece.turns || (turn != Turn.DEG_0 && turn != Turn.DEG_180) || !at.isBounded()) return invalid
        val mark = piece.fold ?: return invalid
        val place = TransformUm(turn, VecUm(at.x, at.y))
        val cutEdge = place.apply(mark.edge).valueOrNull() ?: return invalid
        if (!crease.contains(cutEdge)) return invalid
        val source = place.apply(piece.cutLine).valueOrNull() ?: return invalid
        val reflected = reflection.apply(source).valueOrNull() ?: return invalid
        // The spliced ring is exactly the union of the two halves (validated local crease,
        // proper turn, and exact reflection). Verify that union directly in the original cloth.
        val unfolded = place.apply(whole).valueOrNull() ?: return invalid
        val cut = PolygonRegionUm(unfolded)
        if (!clearsCloth(cut)) {
            return LengthwiseFoldCheck.Warning(LengthwiseFoldCheck.Reason.BLOCKED_LAYER)
        }
        return LengthwiseFoldCheck.Verified(source.foldSnapshot(), reflected.foldSnapshot(), unfolded.foldSnapshot())
    }

    internal class Constraints private constructor(
        val cloth: PolygonRegionUm,
        val flaws: List<PolygonRegionUm>,
        val guard: Um,
        val slipGuard: Um,
    ) {
        fun at(crease: LineUm): FoldEnvironment? {
            if (crease.from == crease.to || crease.from.y != crease.to.y ||
                !crease.from.isBounded() || !crease.to.isBounded()
            ) {
                return null
            }
            return FoldEnvironment(crease, this)
        }

        companion object {
            fun prepare(problem: Problem, slipGuard: Um, handledLinks: Set<Link>): Constraints? {
                if (problem.links.any { it !in handledLinks } || problem.repeat != PrintRepeat.None ||
                    problem.bands.isNotEmpty() ||
                    problem.holes.size + problem.flaws.size > 64 || slipGuard.value !in 0..GEOMETRY_LIMIT
                ) {
                    return null
                }
                val cloth = PolygonRegionUm(problem.cloth, problem.holes)
                val flaws = problem.flaws.map { PolygonRegionUm(it) }
                val rings = listOf(cloth.outer) + cloth.holes
                if (problem.edgeGuard.size != rings.sumOf { it.vertices.size } ||
                    problem.edgeGuard.any { it.value !in 0..GEOMETRY_LIMIT } ||
                    !cloth.isSupportedRegion() || !rings.all { it.isRectilinear() } ||
                    flaws.any { !it.isSupportedRegion() || !it.outer.isRectilinear() }
                ) {
                    return null
                }
                return Constraints(cloth, flaws, Um(problem.edgeGuard.maxOf { it.value } + slipGuard.value), slipGuard)
            }
        }
    }

    companion object {
        fun prepare(
            problem: Problem,
            crease: LineUm,
            slipGuard: Um,
            handledLinks: Set<Link> = emptySet(),
        ): FoldEnvironment? = Constraints.prepare(problem, slipGuard, handledLinks)?.at(crease)
    }
}

internal fun PointUm.isBounded(): Boolean =
    x.value in -GEOMETRY_LIMIT..GEOMETRY_LIMIT && y.value in -GEOMETRY_LIMIT..GEOMETRY_LIMIT

private fun PolygonUm.isRectilinear(): Boolean = vertices.indices.all { i ->
    val a = vertices[i]
    val b = vertices[(i + 1) % vertices.size]
    (a.x == b.x) xor (a.y == b.y)
}
