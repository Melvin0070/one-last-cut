package com.onelastcut.core.planning

import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.TransformUm
import com.onelastcut.core.geometry.coversWithClearance
import com.onelastcut.core.geometry.isSeparatedFrom
import com.onelastcut.core.model.Layout
import com.onelastcut.core.model.Link
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.SearchBasis
import com.onelastcut.core.model.SolvePiece
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VecUm
import com.onelastcut.core.model.Verdict

/**
 * One order on a squared cloth, as problems in the squared frame.
 *
 * - [inner] is the cautious side: the inner rectangle, with holes, flaws and areas to avoid grown. It may produce FITS, and nothing
 *   else: a miss on it says only that the order does not fit the cloth left after squaring.
 * - [outer] is the generous side: the outer rectangle, with holes and flaws shrunk to a part certainly missing. It may
 *   produce NO FIT, and nothing else.
 * - [fold] is [inner] with every hole and flaw boxed square to the grain, which the fold search needs. It may produce a
 *   way of folding, never a verdict on the order.
 *
 * Edge uncertainty is already spent in the rectangles and obstacles, so every edge guard here is the base [guard]. On
 * the cautious side [chalk] is added to it everywhere: how far a cut may land from its place because the rectangle was
 * chalked from the cloth's own edges ([ChalkFrame.reserve], decision 0029).
 */
class SquaredProblems internal constructor(
    val cloth: SquaredCloth,
    val guard: Um,
    val inner: Problem,
    val outer: Problem,
    val fold: Problem,
    val chalk: Um = Um(0),
)

/**
 * Builds the problems for [pieces] prepared in the solver's piece frame with their final allowed turns. [guard] is the
 * base guard of decision 0007, without any edge uncertainty, and must not be negative. [chalk] is charged to [inner]
 * and never to [outer]: it is a cost of marking, and says nothing about whether the cloth is large enough.
 */
fun squaredProblems(
    cloth: SquaredCloth,
    pieces: List<SolvePiece>,
    guard: Um,
    pieceGap: Um,
    grid: Um,
    links: List<Link> = emptyList(),
    chalk: Um = Um(0),
): SquaredProblems {
    require(guard.value in 0..GEOMETRY_LIMIT) { "Base guard out of range" }
    require(chalk.value in 0..GEOMETRY_LIMIT) { "Chalk allowance out of range" }
    val kept = Um(guard.value + chalk.value)
    fun problem(outline: PolygonUm, obstacles: List<PolygonUm>, edge: Um) = Problem(
        outline, emptyList(), List(4) { edge }, obstacles.foldFrozenList(), emptyList(), PrintRepeat.None,
        pieces.map { it.foldSnapshot() }.foldFrozenList(), pieceGap, grid, links.foldFrozenList(),
    )
    val holes = cloth.measured.holes
    val flaws = cloth.measured.flaws
    val grown = (holes + cloth.measured.avoid).map { hole ->
        cloth.frame.nearestSquared(hole.ring).grownAtLeast(kept.value + hole.uncertainty.maxOf { it.value })
    } + flaws.map { cloth.frame.nearestSquared(it).grownAtLeast(kept.value) }
    val certain = (holes + flaws.map { flaw -> MeasuredRing(flaw, List(flaw.vertices.size) { Um(0) }) })
        .mapNotNull { certainlyMissing(cloth.frame, it)?.grownAtMost(guard.value) }
    val inner = problem(cloth.inner.ring(), grown, kept)
    return SquaredProblems(
        cloth,
        guard,
        inner,
        problem(cloth.outer.ring(), certain, guard),
        inner.copy(flaws = grown.map { it.boundingBox().ring() }.foldFrozenList()),
        chalk,
    )
}

/** A box that lies inside the real obstacle wherever its edge is, or null when its middle is not certainly inside. */
private fun certainlyMissing(frame: SquareFrame, obstacle: MeasuredRing): Box? {
    val bounds = frame.nearestSquared(obstacle.ring).boundingBox()
    val x = bounds.x0 + bounds.width / 2
    val y = bounds.y0 + bounds.height / 2
    val box = largestClearBox(edgeBoxes(frame, obstacle), Box(x - 1, y - 1, x + 1, y + 1)) ?: return null
    val ring = PolygonUm(
        obstacle.ring.vertices.map { PointUm(Um(it.x.value * frame.d), Um(it.y.value * frame.d)) },
    )
    return box.takeIf {
        PolygonRegionUm(ring).coversWithClearance(PolygonRegionUm(frame.scaled(it.ring())))
    }
}

/** Starts the reason of an [Verdict.Unresolved] whose inner search finished without a layout and proved nothing more. */
const val TOO_TIGHT_ON_SQUARED_CLOTH = "Too tight on the squared cloth"

/**
 * The verdict on the real cloth from the two squared searches.
 *
 * - FITS: the inner search fits and the layout passes an exact check against the cloth as measured. The layout is in
 *   the squared frame. A layout that fails the check is a defect and becomes NOT DECIDED.
 * - NO FIT: the outer search proved that no layout exists at any position.
 * - TOO TIGHT: only when squaring gave up nothing, so that both problems are the whole cloth. The inner search then
 *   settles NO FIT as well and [outer] need not be solved.
 * - NOT DECIDED: everything else. When the inner search finished without a layout the reason starts with
 *   [TOO_TIGHT_ON_SQUARED_CLOTH].
 *
 * [inner] and [outer] must come from [SquaredProblems.inner] and [SquaredProblems.outer], and cover every allowed turn;
 * pass a null [outer] when it was not solved. Joins are not checked here, so a layout with one is NOT DECIDED.
 */
fun squaredVerdict(problems: SquaredProblems, inner: Verdict, outer: Verdict?): Verdict {
    val spent = inner.basis.plusWork(outer?.basis)
    fun unresolved(reason: String) = Verdict.Unresolved(spent.copy(proof = Proof.INCOMPLETE), reason)
    if (inner is Verdict.Fits) {
        return if (inner.basis.proof == Proof.SAFE_LAYOUT && problems.verifies(inner.layout)) {
            inner
        } else {
            unresolved("The layout failed the check on the measured cloth")
        }
    }
    if (outer is Verdict.NoFit && outer.basis.proof == Proof.NONE_ANYWHERE) {
        return outer.copy(basis = outer.basis.plusWork(inner.basis))
    }
    return when (inner) {
        is Verdict.Unresolved -> unresolved(inner.reason)
        is Verdict.Tight, is Verdict.NoFit -> if (problems.inner == problems.outer) {
            inner
        } else {
            unresolved(
                "$TOO_TIGHT_ON_SQUARED_CLOTH: squaring gave up to " +
                    "${problems.cloth.givenUp.largest.value} µm along a side",
            )
        }
        else -> unresolved("Joins are not checked on a squared cloth")
    }
}

private fun SearchBasis.plusWork(other: SearchBasis?) =
    if (other == null) this else copy(nodes = nodes + other.nodes, millis = millis + other.millis)

/** Every ordered piece placed once, at an allowed turn, clear of the others and safe on the cloth as measured. */
private fun SquaredProblems.verifies(layout: Layout): Boolean {
    val placements = layout.placements.associateBy { it.pieceId }
    if (layout.placements.size != inner.pieces.size || placements.size != inner.pieces.size) return false
    val placed = mutableListOf<PolygonRegionUm>()
    for (piece in inner.pieces) {
        val placement = placements[piece.id] ?: return false
        if (placement.mirrored || placement.turn !in piece.turns) return false
        val whole = (if (piece.fold == null) piece.cutLine else piece.unfolded()) ?: return false
        val cut = TransformUm(placement.turn, VecUm(placement.at.x, placement.at.y)).apply(whole).valueOrNull()
        if (cut == null || !cloth.clearsMeasuredCloth(cut, Um(guard.value + chalk.value))) return false
        val region = PolygonRegionUm(cut)
        if (placed.any { !it.isSeparatedFrom(region, inner.pieceGap) }) return false
        placed += region
    }
    return true
}
