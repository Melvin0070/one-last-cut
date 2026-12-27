package com.onelastcut.core.planning

import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.TransformUm
import com.onelastcut.core.geometry.isSeparatedFrom
import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.LineUm
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VecUm
import kotlin.coroutines.coroutineContext
import kotlin.math.abs

sealed interface PhysicalFoldSearch {
    data class Verified(
        val scheme: FoldScheme,
        val zones: List<LengthwiseFoldLayout.Verified>,
        val stripBoundaryX: Um? = null,
        val remainderScheme: FoldScheme? = null,
    ) : PhysicalFoldSearch

    data class Warning(val reason: LengthwiseFoldLayout.Reason) : PhysicalFoldSearch
}

/**
 * Try a physical fold on warp-aligned rectangular cloth. Solve-frame +x is warp; all returned
 * placements and creases are in the original cloth frame. Gate flaps fold inward and may not
 * cross the centre. The strip is cut from an end, then folded selvedge to selvedge without
 * changing the allowed turns. [sleevePair] must identify the caller-approved reciprocal pair.
 *
 * A half must allow the corresponding full-length prospective crease in `FoldMark.onto`.
 * A remainder uses the part of that same line left after stripping. Each physical zone is
 * an additional constraint, not replacement cloth: original holes, flaws and edge guards
 * apply to every unfolded cut. Active borders and repeat/link rules outside reciprocal
 * same-turn pairs are refused. Nearest-centre lengthwise creases are tried first. All
 * alternatives share one budget, so exhaustion can leave later creases and faces unvisited.
 * This search never returns an order verdict.
 */
suspend fun searchPhysicalFold(
    problem: Problem,
    scheme: FoldScheme,
    slipGuard: Um,
    budget: Budget,
    sleevePair: Set<PieceId>? = null,
): PhysicalFoldSearch = searchPhysicalFold(
    problem, scheme, slipGuard, FoldSearchLimit(budget, coroutineContext), sleevePair,
)

/**
 * The same search on a squared cloth (decision 0027), so the caller need not have an exact rectangle. Give each half the
 * full-length creases of the inner rectangle it may use, normally [SquaredCloth.centreCrease].
 *
 * Every whole cut of a returned layout has also passed the exact check on the cloth as measured. Placements and creases
 * are in the squared frame: the crease must be chalked, because folding the real edges together does not find it.
 * A warning means only "does not fit with this fold"; NO FIT still comes only from [squaredVerdict].
 */
suspend fun searchPhysicalFold(
    problems: SquaredProblems,
    scheme: FoldScheme,
    slipGuard: Um,
    budget: Budget,
    sleevePair: Set<PieceId>? = null,
): PhysicalFoldSearch {
    val found = searchPhysicalFold(problems.fold, scheme, slipGuard, budget, sleevePair)
    if (found !is PhysicalFoldSearch.Verified) return found
    val cuts = found.zones.flatMap { zone ->
        zone.placements.map { it.cut.unfoldedCutLine } + zone.pairs.flatMap { listOf(it.front.cut, it.back.cut) }
    }
    return if (cuts.all { problems.cloth.clearsMeasuredCloth(it, Um(problems.guard.value + problems.chalk.value)) }) {
        found
    } else {
        PhysicalFoldSearch.Warning(LengthwiseFoldLayout.Reason.NO_WITNESS)
    }
}

internal fun searchPhysicalFold(
    problem: Problem,
    scheme: FoldScheme,
    slipGuard: Um,
    limit: FoldSearchLimit,
    sleevePair: Set<PieceId>?,
): PhysicalFoldSearch {
    val unsupported = PhysicalFoldSearch.Warning(LengthwiseFoldLayout.Reason.UNSUPPORTED_INPUT)
    val exhausted = PhysicalFoldSearch.Warning(LengthwiseFoldLayout.Reason.BUDGET_EXHAUSTED)
    if (!limit.hasTime()) return exhausted
    val stable = problem.foldSnapshot() ?: return unsupported
    val rectangle = ClothRectangle.of(stable) ?: return unsupported
    val prepared = prepareFoldCuts(stable, limit) ?: return if (limit.hasTime()) unsupported else exhausted
    val constraints = FoldEnvironment.Constraints.prepare(stable, slipGuard, prepared.handledLinks)
        ?: return if (limit.hasTime()) unsupported else exhausted
    if (!limit.hasTime()) return exhausted
    val sleeve = prepared.cuts.filterIsInstance<PairToPlace>().singleOrNull { it.ids == sleevePair }
    if (scheme == FoldScheme.FLAT ||
        (scheme == FoldScheme.STRIP_THEN_FOLD && (sleeve == null || prepared.cuts.size < 2))
    ) {
        return unsupported
    }
    val middle = rectangle.y0 + rectangle.width / 2
    fun zone(y: Long, range: XSpan, depth: Long, below: Boolean): FoldZone? {
        val approval = rectangle.line(y, rectangle.x)
        val crease = rectangle.line(y, range)
        val env = constraints.at(crease) ?: return null
        return FoldZone(crease, approval, env, range, depth, below)
    }

    // A pair has no FoldMark, so alternatives come from the explicit marks on submitted halves.
    // Keep the ordinary selvedge-to-selvedge midpoint where it is exactly representable.
    val approvedLengthwise = stable.pieces.asSequence().flatMap { it.fold?.onto.orEmpty().asSequence() }
        .filter { it.from.y == it.to.y && it.from.isBounded() && it.to.isBounded() }
        .filter { rectangle.line(it.from.y.value, rectangle.x).sameSegment(it) }
        .map { it.from.y.value }
        .filter { it > rectangle.y0 && it < rectangle.y1 && (it - rectangle.y0) % 5_000L == 0L }
        .toList()
    val lengthwise = (approvedLengthwise + listOfNotNull(middle.takeIf { rectangle.width % 2L == 0L }))
        .distinct().sortedWith(compareBy({ abs(2 * (it - rectangle.y0) - rectangle.width) }, { it }))

    fun zones(kind: FoldScheme, x: XSpan): Sequence<List<FoldZone>> = when (kind) {
        FoldScheme.LENGTHWISE -> lengthwise.asSequence().flatMap { y ->
            if (!limit.takeNode()) {
                emptySequence()
            } else {
                val depth = minOf(y - rectangle.y0, rectangle.y1 - y)
                val first = zone(y, x, depth, true)
                if (first == null) emptySequence() else sequenceOf(listOf(first), listOf(first.copy(below = false)))
            }
        }
        FoldScheme.GATE -> if (rectangle.width % 4L != 0L) {
            emptySequence()
        } else {
            val depth = rectangle.width / 4
            val left = zone(rectangle.y0 + depth, x, depth, false)
            val right = zone(rectangle.y1 - depth, x, depth, true)
            if (left == null || right == null) emptySequence() else sequenceOf(listOf(left, right))
        }
        else -> emptySequence()
    }

    val normalLengthwiseAvailable = rectangle.width % 2L == 0L
    if (scheme == FoldScheme.GATE && rectangle.width % 4L != 0L) return unsupported
    if (scheme == FoldScheme.LENGTHWISE && lengthwise.isEmpty()) return unsupported
    if (scheme == FoldScheme.STRIP_THEN_FOLD && !normalLengthwiseAvailable) return unsupported
    fun tryZones(
        candidate: List<FoldZone>,
        split: Long? = null,
        remainder: FoldScheme? = null,
    ): PhysicalFoldSearch.Verified? {
        val orderedCuts = if (sleeve != null && split != null) {
            listOf(sleeve) + prepared.cuts.filter { it !== sleeve }
        } else {
            prepared.cuts
        }
        val answer = FoldSearch(stable, candidate, slipGuard, orderedCuts, limit).run() ?: return null
        if (!replayFold(stable, answer, candidate.first().env, limit)) return null
        return PhysicalFoldSearch.Verified(scheme, answer.foldFrozenList(), split?.let(::Um), remainder)
    }

    if (scheme != FoldScheme.STRIP_THEN_FOLD) {
        for (candidate in zones(scheme, rectangle.x)) {
            tryZones(candidate)?.let { return it }
            if (!limit.hasTime()) return exhausted
        }
    } else if (sleeve != null && sleeve.orientations.isNotEmpty()) {
        val smallest = sleeve.orientations.minOf { orientation ->
            XSpan(orientation.rotated.vertices).let { it.hi - it.lo }
        }
        // Original exterior guard and fresh strip edge slip both consume usable length.
        var depth = smallest + constraints.guard.value + slipGuard.value
        while (depth < rectangle.x.hi - rectangle.x.lo) {
            // Depth/side enumeration also shares the node limit, even if it has no legal anchors.
            for (fromStart in listOf(true, false)) {
                if (!limit.takeNode()) return exhausted
                val split = if (fromStart) rectangle.x.lo + depth else rectangle.x.hi - depth
                val stripRange = if (fromStart) XSpan(rectangle.x.lo, split) else XSpan(split, rectangle.x.hi)
                val restRange = if (fromStart) XSpan(split, rectangle.x.hi) else XSpan(rectangle.x.lo, split)
                val sealLo = split - slipGuard.value
                val sealHi = split + slipGuard.value
                val stripCutRange = if (fromStart) stripRange.copy(hi = sealLo) else stripRange.copy(lo = sealHi)
                val restCutRange = if (fromStart) restRange.copy(lo = sealHi) else restRange.copy(hi = sealLo)
                // Cut off sleeves from the narrow strip folded exactly selvedge to selvedge.
                val stripMidpoint = zone(middle, stripRange, rectangle.width / 2, true) ?: continue
                val stripCandidates = listOf(listOf(stripMidpoint), listOf(stripMidpoint.copy(below = false)))
                for (stripZones in stripCandidates) {
                    val strip = stripZones.single().copy(xLimit = stripCutRange, onlyPair = sleeve.ids)
                    for (remainder in listOf(FoldScheme.LENGTHWISE, FoldScheme.GATE)) {
                        for (rest in zones(remainder, restRange)) {
                            val restZones = rest.map { it.copy(xLimit = restCutRange, excludedPair = sleeve.ids) }
                            val candidates = listOf(strip) + restZones
                            tryZones(candidates, split, remainder)?.let { return it }
                            if (!limit.hasTime()) return exhausted
                        }
                    }
                }
            }
            depth += 5_000
        }
    }
    return if (limit.hasTime()) PhysicalFoldSearch.Warning(LengthwiseFoldLayout.Reason.NO_WITNESS) else exhausted
}

/** Rebuild whole cuts from the original named pieces and their proper transforms. */
private fun replayFold(
    original: Problem,
    zones: List<LengthwiseFoldLayout.Verified>,
    environment: FoldEnvironment,
    limit: FoldSearchLimit,
): Boolean {
    val pieces = original.pieces.associateBy { it.id }
    val used = mutableSetOf<PieceId>()
    val previous = mutableListOf<PolygonRegionUm>()
    fun replay(layer: FoldPairLayer, half: Boolean): Boolean {
        if (!limit.hasTime() || !used.add(layer.pieceId)) return false
        val piece = pieces[layer.pieceId] ?: return false
        if (layer.turn !in piece.turns) return false
        val source = if (half) piece.unfolded() ?: return false else piece.cutLine
        val actual = TransformUm(layer.turn, VecUm(layer.at.x, layer.at.y)).apply(source).valueOrNull()
        if (actual == null || actual != layer.cut) return false
        val region = PolygonRegionUm(actual)
        if (!environment.clearsCloth(region) || previous.any { !it.isSeparatedFrom(region, original.pieceGap) }) {
            return false
        }
        previous.add(region)
        return true
    }
    for (zone in zones) {
        for (half in zone.placements) {
            if (!replay(FoldPairLayer(half.pieceId, half.turn, half.at, half.cut.unfoldedCutLine), true)) return false
        }
        for (pair in zone.pairs) {
            if (pieces[pair.front.pieceId]?.pairOf != pair.back.pieceId || pair.front.turn != pair.back.turn ||
                !replay(pair.front, false) || !replay(pair.back, false)
            ) {
                return false
            }
        }
    }
    return used.size == pieces.size && limit.hasTime()
}

private data class ClothRectangle(val x: XSpan, val y0: Long, val y1: Long) {
    val width get() = y1 - y0

    fun line(y: Long, range: XSpan): LineUm = LineUm(PointUm(Um(range.lo), Um(y)), PointUm(Um(range.hi), Um(y)))

    companion object {
        fun of(problem: Problem): ClothRectangle? {
            val points = problem.cloth.vertices
            if (points.size != 4 || !points.all { it.isBounded() }) return null
            val x = XSpan(points)
            val top = points.minOf { it.y.value }
            val bottom = points.maxOf { it.y.value }
            if (x.lo >= x.hi || top >= bottom || points.toSet() != setOf(
                    PointUm(Um(x.lo), Um(top)), PointUm(Um(x.hi), Um(top)),
                    PointUm(Um(x.lo), Um(bottom)), PointUm(Um(x.hi), Um(bottom)),
                )
            ) {
                return null
            }
            return ClothRectangle(x, top, bottom)
        }
    }
}
