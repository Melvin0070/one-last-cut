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
    val byId = snapshot.pieces.associateBy { it.id }
    val handledLinks = mutableSetOf<Link>()
    val cuts = mutableListOf<CutToPlace>()
    val seen = mutableSetOf<PieceId>()
    for (piece in snapshot.pieces.sortedBy { it.id.value }) {
        if (!limit.hasTime()) return budgetWarning()
        if (!seen.add(piece.id)) continue
        val twinId = piece.pairOf
        if (twinId != null) {
            val twin = byId[twinId] ?: return unsupported
            if (twin.pairOf != piece.id || !seen.add(twin.id)) return unsupported
            val orientations = prepareFoldPair(piece, twin) ?: return unsupported
            cuts.add(PairToPlace(orientations))
            handledLinks.add(Link.SameTurn(piece.id, twin.id))
            handledLinks.add(Link.SameTurn(twin.id, piece.id))
            continue
        }
        val whole = prepareFoldHalf(piece, crease) ?: return unsupported
        val mark = piece.fold ?: return unsupported
        val orientations = listOf(Turn.DEG_0, Turn.DEG_180).filter { it in piece.turns }.map { turn ->
            val transform = TransformUm(turn)
            val half = transform.apply(piece.cutLine).valueOrNull() ?: return unsupported
            val edge = transform.apply(mark.edge).valueOrNull() ?: return unsupported
            // The validated half lies strictly on one side except at its crease edge.
            Orientation(
                turn,
                half.vertices.any {
                    it.y.value < 0
                },
                XSpan(half.vertices), XSpan(listOf(edge.from, edge.to)),
            )
        }
        if (orientations.isEmpty()) return unsupported
        cuts.add(HalfToPlace(piece, whole, orientations))
    }
    val env = FoldEnvironment.prepare(snapshot, crease, slipGuard, handledLinks) ?: return unsupported
    return FoldSearch(snapshot, crease, env, slipGuard, cuts, limit).run()
}

private class FoldSearch(
    private val problem: Problem,
    private val crease: LineUm,
    private val env: FoldEnvironment,
    private val slipGuard: Um,
    private val cuts: List<CutToPlace>,
    private val limit: FoldSearchLimit,
) {
    private val creaseSpan = XSpan(listOf(crease.from, crease.to))
    private val clothSpan = XSpan(problem.cloth.vertices)
    private val creaseY = crease.from.y.value
    private val clothDepth = minOf(
        creaseY - problem.cloth.vertices.minOf { it.y.value },
        problem.cloth.vertices.maxOf { it.y.value } - creaseY,
    ) - env.guard.value
    private val boundaries = (listOf(problem.cloth) + problem.holes).flatMap {
        it.vertices
    }.map { it.x.value }.distinct()
    private val flaws = problem.flaws.flatMap { it.vertices }.map { it.x.value }.distinct()
    private val placed = ArrayList<PlacedCut>(cuts.size)

    fun run(): LengthwiseFoldLayout {
        val found = listOf(true, false).any { below ->
            cuts.all { it.supportsFace(below) } && placeNext(0, below)
        }
        return when {
            found && limit.hasTime() -> LengthwiseFoldLayout.Verified(
                crease, placed.mapNotNull { it.half }.foldFrozenList(), placed.mapNotNull { it.pair }.foldFrozenList(),
            )
            limit.exhausted || !limit.hasTime() -> budgetWarning()
            else -> LengthwiseFoldLayout.Warning(LengthwiseFoldLayout.Reason.NO_WITNESS)
        }
    }

    private fun placeNext(index: Int, below: Boolean): Boolean {
        if (index == cuts.size) return true
        if (!limit.hasTime()) return false
        return when (val cut = cuts[index]) {
            is HalfToPlace -> placeHalf(cut, index, below)
            is PairToPlace -> placePair(cut, index, below)
        }
    }

    private fun placeHalf(half: HalfToPlace, index: Int, below: Boolean): Boolean {
        val (piece, whole, orientations) = half
        for (orientation in orientations.filter { it.below == below }) {
            for (x in xOrigins(orientation.span, orientation.edge)) {
                if (!limit.takeNode()) return false
                val at = PointUm(Um(x), crease.from.y)
                val cut = env.verify(piece, whole, orientation.turn, at) as? LengthwiseFoldCheck.Verified ?: continue
                val region = PolygonRegionUm(cut.unfoldedCutLine)
                val span = XSpan(cut.unfoldedCutLine.vertices)
                val witness = FoldHalfPlacement(piece.id, orientation.turn, at, cut)
                if (accept(PlacedCut(listOf(region), span, half = witness), index, below)) return true
                if (limit.exhausted) return false
            }
        }
        return false
    }

    private fun placePair(pair: PairToPlace, index: Int, below: Boolean): Boolean {
        for (orientation in pair.orientations) {
            val span = XSpan(orientation.rotated.vertices)
            for (y in yOrigins(orientation.rotated, below)) {
                if (!limit.hasTime()) return false
                for (x in xOrigins(span, span)) {
                    if (!limit.takeNode()) return false
                    val at = PointUm(Um(x), Um(y))
                    val witness = orientation.verify(at, crease.from.y, below, env, problem.pieceGap) ?: continue
                    val regions = listOf(PolygonRegionUm(witness.front.cut), PolygonRegionUm(witness.back.cut))
                    val placedCut = PlacedCut(regions, XSpan(witness.front.cut.vertices), pair = witness)
                    if (accept(placedCut, index, below)) return true
                    if (limit.exhausted) return false
                }
            }
        }
        return false
    }

    private fun accept(cut: PlacedCut, index: Int, below: Boolean): Boolean {
        if (placed.any { prior ->
                !cut.span.separated(prior.span, problem.pieceGap.value) && cut.regions.any { a ->
                    prior.regions.any { b -> !a.isSeparatedFrom(b, problem.pieceGap) }
                }
            }
        ) {
            return false
        }
        placed.add(cut)
        if (placeNext(index + 1, below)) return true
        placed.removeAt(placed.lastIndex)
        return false
    }

    private fun yOrigins(ring: PolygonUm, below: Boolean): Sequence<Long> {
        val top = ring.vertices.minOf { it.y.value }
        val bottom = ring.vertices.maxOf { it.y.value }
        val lo = maxOf(-GEOMETRY_LIMIT, (if (below) creaseY - clothDepth else creaseY) - top)
        val hi = minOf(GEOMETRY_LIMIT, (if (below) creaseY else creaseY + clothDepth) - bottom)
        val halfGap = (problem.pieceGap.value + 1) / 2
        val clearanceContact = if (below) hi - halfGap else lo + halfGap
        return gridOrigins(lo, hi, setOf(lo, hi, clearanceContact).filter { it in lo..hi }.sorted())
    }

    private fun xOrigins(span: XSpan, edge: XSpan): Sequence<Long> = sequence {
        val (left, right) = span
        val lo = maxOf(-GEOMETRY_LIMIT, creaseSpan.lo - edge.lo, clothSpan.lo + env.guard.value - left)
        val hi = minOf(GEOMETRY_LIMIT, creaseSpan.hi - edge.hi, clothSpan.hi - env.guard.value - right)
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
        contacts(boundaries, env.guard.value)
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

private sealed interface CutToPlace {
    fun supportsFace(below: Boolean): Boolean
}

private data class HalfToPlace(
    val piece: SolvePiece,
    val whole: PolygonUm,
    val orientations: List<Orientation>,
) : CutToPlace {
    override fun supportsFace(below: Boolean) = orientations.any { it.below == below }
}

private data class PairToPlace(val orientations: List<FoldPairOrientation>) : CutToPlace {
    override fun supportsFace(below: Boolean) = orientations.isNotEmpty()
}

private data class Orientation(val turn: Turn, val below: Boolean, val span: XSpan, val edge: XSpan)
private data class PlacedCut(
    val regions: List<PolygonRegionUm>,
    val span: XSpan,
    val half: FoldHalfPlacement? = null,
    val pair: FoldPairPlacement? = null,
)
private data class XSpan(val lo: Long, val hi: Long) {
    constructor(vertices: List<PointUm>) : this(vertices.minOf { it.x.value }, vertices.maxOf { it.x.value })

    fun separated(other: XSpan, gap: Long): Boolean = hi + gap <= other.lo || other.hi + gap <= lo
}

private class FoldSearchLimit(private val budget: Budget, private val context: CoroutineContext) {
    private val started = System.nanoTime()
    private var remaining = budget.nodes
    var exhausted = false
        private set

    fun hasTime(): Boolean {
        context.ensureActive()
        if ((System.nanoTime() - started) / 1_000_000 >= budget.millis) exhausted = true
        return !exhausted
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
