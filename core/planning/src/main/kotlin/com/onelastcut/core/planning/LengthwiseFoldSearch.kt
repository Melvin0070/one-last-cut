package com.onelastcut.core.planning

import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.TransformUm
import com.onelastcut.core.geometry.isSeparatedFrom
import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.LineUm
import com.onelastcut.core.model.Link
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.SolvePiece
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

sealed interface LengthwiseFoldLayout {
    data class Verified(
        val crease: LineUm,
        val placements: List<FoldHalfPlacement>,
        val pairs: List<FoldPairPlacement> = emptyList(),
    ) : LengthwiseFoldLayout
    data class Warning(val reason: Reason) : LengthwiseFoldLayout

    enum class Reason { UNSUPPORTED_INPUT, BUDGET_EXHAUSTED, NO_WITNESS }
}

/** One cut through two layers. [at] is the solve origin on the crease, not a bounding-box corner. */
data class FoldHalfPlacement(
    val pieceId: PieceId,
    val turn: Turn,
    val at: PointUm,
    val cut: LengthwiseFoldCheck.Verified,
)

/**
 * Search one caller-confirmed lengthwise crease for fold halves and reciprocal mirror pairs.
 * All cuts share one marked face. Only same-turn links within a pair are supported. Borders,
 * repeats, independent flat pieces and other links are refused, not dropped.
 *
 * Candidate contacts and grid points are hints, not a complete geometry search. A
 * warning (including [LengthwiseFoldLayout.Reason.NO_WITNESS]) says nothing about flat feasibility.
 * This function never emits an order verdict. Each proposed placement consumes one budget node.
 * Keep caller collections stable during snapshot capture. A witness attests only to that snapshot:
 * changes to the cloth or active constraints require a new check.
 */
suspend fun searchLengthwiseFold(
    problem: Problem,
    crease: LineUm,
    slipGuard: Um,
    budget: Budget,
): LengthwiseFoldLayout {
    val limit = FoldSearchLimit(budget, coroutineContext)
    val unsupported = LengthwiseFoldLayout.Warning(LengthwiseFoldLayout.Reason.UNSUPPORTED_INPUT)
    if (!limit.hasTime()) return budgetWarning()
    val snapshot = problem.foldSnapshot() ?: return unsupported
    if (snapshot.pieces.map { it.id }.toSet().size != snapshot.pieces.size ||
        snapshot.grid.value !in 1..GEOMETRY_LIMIT || snapshot.pieceGap.value !in 0..GEOMETRY_LIMIT
    ) {
        return unsupported
    }
    val prepared = prepareFoldCuts(snapshot, limit) ?: return if (limit.hasTime()) unsupported else budgetWarning()
    if (prepared.cuts.any { !it.allows(crease) }) return unsupported
    val env = FoldEnvironment.prepare(snapshot, crease, slipGuard, prepared.handledLinks) ?: return unsupported
    val zone = FoldZone(crease, crease, env, XSpan(snapshot.cloth.vertices), null, true)
    // A confirmed single crease can be folded either way, but all marks share one face.
    for (below in listOf(true, false)) {
        val placements = FoldSearch(snapshot, listOf(zone.copy(below = below)), slipGuard, prepared.cuts, limit).run()
        if (placements != null && limit.hasTime()) return placements.single()
    }
    if (!limit.hasTime()) return budgetWarning()
    return LengthwiseFoldLayout.Warning(LengthwiseFoldLayout.Reason.NO_WITNESS)
}

internal data class PreparedFoldCuts(val cuts: List<CutToPlace>, val handledLinks: Set<Link>)

internal fun prepareFoldCuts(problem: Problem, limit: FoldSearchLimit): PreparedFoldCuts? {
    if (problem.pieces.map { it.id }.toSet().size != problem.pieces.size ||
        problem.grid.value !in 1..GEOMETRY_LIMIT || problem.pieceGap.value !in 0..GEOMETRY_LIMIT
    ) {
        return null
    }
    val byId = problem.pieces.associateBy { it.id }
    val handledLinks = mutableSetOf<Link>()
    val cuts = mutableListOf<CutToPlace>()
    val seen = mutableSetOf<PieceId>()
    for (piece in problem.pieces.sortedBy { it.id.value }) {
        if (!limit.hasTime()) return null
        if (!seen.add(piece.id)) continue
        val twinId = piece.pairOf
        if (twinId != null) {
            val twin = byId[twinId] ?: return null
            if (twin.pairOf != piece.id || !seen.add(twin.id)) return null
            val orientations = prepareFoldPair(piece, twin) ?: return null
            cuts.add(PairToPlace(setOf(piece.id, twin.id), orientations))
            handledLinks.add(Link.SameTurn(piece.id, twin.id))
            handledLinks.add(Link.SameTurn(twin.id, piece.id))
            continue
        }
        val whole = piece.unfolded() ?: return null
        val mark = piece.fold ?: return null
        val orientations = listOf(Turn.DEG_0, Turn.DEG_180).filter { it in piece.turns }.map { turn ->
            val transform = TransformUm(turn)
            val half = transform.apply(piece.cutLine).valueOrNull() ?: return null
            val edge = transform.apply(mark.edge).valueOrNull() ?: return null
            val below = half.vertices.any { it.y.value < 0 }
            Orientation(turn, below, XSpan(half.vertices), XSpan(listOf(edge.from, edge.to)))
        }
        if (orientations.isEmpty()) return null
        cuts.add(HalfToPlace(piece, whole, orientations))
    }
    if (problem.links.any { it !in handledLinks }) return null
    return PreparedFoldCuts(cuts, handledLinks)
}

internal data class FoldZone(
    val crease: LineUm,
    val approvedCrease: LineUm,
    val env: FoldEnvironment,
    val xLimit: XSpan,
    val panelDepth: Long?,
    val below: Boolean,
    val onlyPair: Set<PieceId>? = null,
    val excludedPair: Set<PieceId>? = null,
) {
    fun allows(cut: CutToPlace): Boolean = cut.allows(approvedCrease) && cut.supportsFace(below) &&
        (onlyPair == null || (cut is PairToPlace && cut.ids == onlyPair)) &&
        !(cut is PairToPlace && cut.ids == excludedPair)
}

internal class FoldSearch(
    private val problem: Problem,
    private val zones: List<FoldZone>,
    private val slipGuard: Um,
    private val cuts: List<CutToPlace>,
    private val limit: FoldSearchLimit,
) {
    private val clothSpan = XSpan(problem.cloth.vertices)
    private val clothMinY = problem.cloth.vertices.minOf { it.y.value }
    private val clothMaxY = problem.cloth.vertices.maxOf { it.y.value }
    private val boundaries = (listOf(problem.cloth) + problem.holes)
        .flatMap { it.vertices }.map { it.x.value }.distinct()
    private val flaws = problem.flaws.flatMap { it.vertices }.map { it.x.value }.distinct()
    private val placed = ArrayList<PlacedCut>(cuts.size)

    fun run(): List<LengthwiseFoldLayout.Verified>? {
        if (cuts.any { cut -> zones.none { it.allows(cut) } }) return null
        if (!placeNext(0) || !limit.hasTime()) return null
        return zones.mapIndexed { index, zone ->
            val here = placed.filter { it.zone == index }
            LengthwiseFoldLayout.Verified(
                zone.crease, here.mapNotNull { it.half }.foldFrozenList(), here.mapNotNull { it.pair }.foldFrozenList(),
            )
        }
    }

    private fun placeNext(index: Int): Boolean {
        if (index == cuts.size) return true
        if (!limit.hasTime()) return false
        val cut = cuts[index]
        for ((zoneIndex, zone) in zones.withIndex()) {
            if (!zone.allows(cut)) continue
            val placed = when (cut) {
                is HalfToPlace -> placeHalf(cut, index, zoneIndex, zone)
                is PairToPlace -> placePair(cut, index, zoneIndex, zone)
            }
            if (placed) return true
            if (!limit.hasTime()) return false
        }
        return false
    }

    private fun placeHalf(half: HalfToPlace, index: Int, zoneIndex: Int, zone: FoldZone): Boolean {
        val (piece, whole, orientations) = half
        for (orientation in orientations.filter { it.below == zone.below }) {
            for (x in xOrigins(orientation.span, orientation.edge, zone)) {
                if (!limit.takeNode()) return false
                val at = PointUm(Um(x), zone.crease.from.y)
                val checked = zone.env.verify(piece, whole, orientation.turn, at)
                val cut = checked as? LengthwiseFoldCheck.Verified ?: continue
                if (zone.panelDepth != null && cut.placedHalf.vertices.any {
                        kotlin.math.abs(it.y.value - at.y.value) > zone.panelDepth
                    }
                ) {
                    continue
                }
                val region = PolygonRegionUm(cut.unfoldedCutLine)
                val span = XSpan(cut.unfoldedCutLine.vertices)
                val witness = FoldHalfPlacement(piece.id, orientation.turn, at, cut)
                if (accept(PlacedCut(zoneIndex, listOf(region), span, half = witness), index)) return true
                if (limit.exhausted) return false
            }
        }
        return false
    }

    private fun placePair(pair: PairToPlace, index: Int, zoneIndex: Int, zone: FoldZone): Boolean {
        for (orientation in pair.orientations) {
            val span = XSpan(orientation.rotated.vertices)
            for (y in yOrigins(orientation.rotated, zone)) {
                if (!limit.hasTime()) return false
                for (x in xOrigins(span, span, zone)) {
                    if (!limit.takeNode()) return false
                    val at = PointUm(Um(x), Um(y))
                    val witness = orientation.verify(
                        at, zone.crease.from.y, zone.below, zone.env, problem.pieceGap,
                    ) ?: continue
                    val regions = listOf(PolygonRegionUm(witness.front.cut), PolygonRegionUm(witness.back.cut))
                    val placed = PlacedCut(zoneIndex, regions, XSpan(witness.front.cut.vertices), pair = witness)
                    if (accept(placed, index)) return true
                    if (limit.exhausted) return false
                }
            }
        }
        return false
    }

    private fun accept(cut: PlacedCut, index: Int): Boolean {
        if (placed.any { prior ->
                !cut.span.separated(prior.span, problem.pieceGap.value) && cut.regions.any { a ->
                    prior.regions.any { b -> !a.isSeparatedFrom(b, problem.pieceGap) }
                }
            }
        ) {
            return false
        }
        placed.add(cut)
        if (placeNext(index + 1)) return true
        placed.removeAt(placed.lastIndex)
        return false
    }

    private fun yOrigins(ring: PolygonUm, zone: FoldZone): Sequence<Long> {
        val creaseY = zone.crease.from.y.value
        val clothDepth = minOf(creaseY - clothMinY, clothMaxY - creaseY) - zone.env.guard.value
        val depth = minOf(zone.panelDepth ?: GEOMETRY_LIMIT, clothDepth)
        val below = zone.below
        val top = ring.vertices.minOf { it.y.value }
        val bottom = ring.vertices.maxOf { it.y.value }
        val lo = maxOf(-GEOMETRY_LIMIT, (if (below) creaseY - depth else creaseY) - top)
        val hi = minOf(GEOMETRY_LIMIT, (if (below) creaseY else creaseY + depth) - bottom)
        val halfGap = (problem.pieceGap.value + 1) / 2
        val clearanceContact = if (below) hi - halfGap else lo + halfGap
        return gridOrigins(lo, hi, setOf(lo, hi, clearanceContact).filter { it in lo..hi }.sorted())
    }

    private fun xOrigins(span: XSpan, edge: XSpan, zone: FoldZone): Sequence<Long> = sequence {
        val (left, right) = span
        val creaseSpan = XSpan(listOf(zone.crease.from, zone.crease.to))
        val minCutX = maxOf(clothSpan.lo + zone.env.guard.value, zone.xLimit.lo) - left
        val lo = maxOf(-GEOMETRY_LIMIT, creaseSpan.lo - edge.lo, minCutX)
        val maxCutX = minOf(clothSpan.hi - zone.env.guard.value, zone.xLimit.hi) - right
        val hi = minOf(GEOMETRY_LIMIT, creaseSpan.hi - edge.hi, maxCutX)
        if (lo > hi) return@sequence
        val hints = sortedSetOf(lo, hi)
        fun contacts(xs: List<Long>, gap: Long) {
            for (x in xs) {
                val after = x + gap - left
                val before = x - gap - right
                if (after in lo..hi) hints.add(after)
                if (before in lo..hi) hints.add(before)
            }
        }
        contacts(boundaries, zone.env.guard.value)
        contacts(flaws, slipGuard.value)
        contacts(placed.flatMap { listOf(it.span.lo, it.span.hi) }, problem.pieceGap.value)
        yieldAll(gridOrigins(lo, hi, hints))
    }

    private fun gridOrigins(lo: Long, hi: Long, hints: Collection<Long>): Sequence<Long> = sequence {
        if (lo > hi) return@sequence
        yieldAll(hints)
        var x = lo + problem.grid.value
        while (x < hi) {
            if (x !in hints) yield(x)
            x += problem.grid.value
        }
    }
}

internal sealed interface CutToPlace {
    fun allows(crease: LineUm): Boolean
    fun supportsFace(below: Boolean): Boolean
}

internal data class HalfToPlace(
    val piece: SolvePiece,
    val whole: PolygonUm,
    val orientations: List<Orientation>,
) : CutToPlace {
    override fun allows(crease: LineUm) = piece.fold?.onto?.any(crease::sameSegment) == true
    override fun supportsFace(below: Boolean) = orientations.any { it.below == below }
}

internal data class PairToPlace(val ids: Set<PieceId>, val orientations: List<FoldPairOrientation>) : CutToPlace {
    override fun allows(crease: LineUm) = true
    override fun supportsFace(below: Boolean) = orientations.isNotEmpty()
}

internal data class Orientation(val turn: Turn, val below: Boolean, val span: XSpan, val edge: XSpan)
private data class PlacedCut(
    val zone: Int,
    val regions: List<PolygonRegionUm>,
    val span: XSpan,
    val half: FoldHalfPlacement? = null,
    val pair: FoldPairPlacement? = null,
)
internal data class XSpan(val lo: Long, val hi: Long) {
    constructor(vertices: List<PointUm>) : this(vertices.minOf { it.x.value }, vertices.maxOf { it.x.value })

    fun separated(other: XSpan, gap: Long): Boolean = hi + gap <= other.lo || other.hi + gap <= lo
}

internal class FoldSearchLimit(private val budget: Budget, private val context: CoroutineContext) {
    private val started = System.nanoTime()
    private var remaining = budget.nodes
    val nodes get() = budget.nodes - remaining
    var exhausted = false
        private set

    fun elapsedMillis(): Long = (System.nanoTime() - started) / 1_000_000

    fun hasTime(): Boolean {
        context.ensureActive()
        if (budget.nodes <= 0 || elapsedMillis() >= budget.millis) exhausted = true
        return !exhausted
    }

    fun remainingBudget(): Budget? {
        if (!hasTime() || remaining <= 0) {
            exhausted = true
            return null
        }
        return Budget(budget.millis - elapsedMillis(), remaining)
    }

    fun recordNodes(used: Long) {
        remaining -= used.coerceIn(0, remaining)
    }

    fun takeNode(): Boolean {
        if (!hasTime() || remaining <= 0) {
            exhausted = true
            return false
        }
        remaining--
        return true
    }
}

private fun budgetWarning() = LengthwiseFoldLayout.Warning(LengthwiseFoldLayout.Reason.BUDGET_EXHAUSTED)
