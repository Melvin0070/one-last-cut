package com.onelastcut.core.planning

import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.TransformUm
import com.onelastcut.core.geometry.isSeparatedFrom
import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.LineUm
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
    data class Verified(val crease: LineUm, val placements: List<FoldHalfPlacement>) : LengthwiseFoldLayout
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
 * Search one caller-confirmed lengthwise crease for an entire set of independent fold halves.
 * All placed halves lie on the same face of the fold. Exact checks use both original cloth layers
 * and the separation of whole unfolded pieces. No links, pairs, borders, or repeats are dropped.
 *
 * Candidate contacts and a one-dimensional grid are hints, not a complete geometry search. A
 * warning (including [LengthwiseFoldLayout.Reason.NO_WITNESS]) says nothing about flat feasibility.
 * This function never emits an order verdict. Each proposed placement consumes one budget node.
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
    if (problem.pieces.size !in 1..32 || problem.pieces.map { it.id }.toSet().size != problem.pieces.size ||
        problem.grid.value !in 1..GEOMETRY_LIMIT || problem.pieceGap.value !in 0..GEOMETRY_LIMIT
    ) {
        return unsupported
    }
    val env = FoldEnvironment.prepare(problem, crease, slipGuard) ?: return unsupported
    val halves = problem.pieces.sortedBy { it.id.value }.map { piece ->
        if (!limit.hasTime()) return budgetWarning()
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
        HalfToPlace(piece, whole, orientations)
    }
    return FoldSearch(problem, crease, env, slipGuard, halves, limit).run()
}

private class FoldSearch(
    private val problem: Problem,
    private val crease: LineUm,
    private val env: FoldEnvironment,
    private val slipGuard: Um,
    private val halves: List<HalfToPlace>,
    private val limit: FoldSearchLimit,
) {
    private val creaseSpan = XSpan(listOf(crease.from, crease.to))
    private val clothSpan = XSpan(problem.cloth.vertices)
    private val boundaries = (listOf(problem.cloth) + problem.holes).flatMap {
        it.vertices
    }.map { it.x.value }.distinct()
    private val flaws = problem.flaws.flatMap { it.vertices }.map { it.x.value }.distinct()
    private val placed = ArrayList<PlacedCut>(halves.size)

    fun run(): LengthwiseFoldLayout {
        val found = listOf(true, false).any { below ->
            halves.all { half -> half.orientations.any { it.below == below } } && placeNext(0, below)
        }
        return when {
            found && limit.hasTime() -> LengthwiseFoldLayout.Verified(crease, placed.map { it.witness })
            limit.exhausted || !limit.hasTime() -> budgetWarning()
            else -> LengthwiseFoldLayout.Warning(LengthwiseFoldLayout.Reason.NO_WITNESS)
        }
    }

    private fun placeNext(index: Int, below: Boolean): Boolean {
        if (index == halves.size) return true
        if (!limit.hasTime()) return false
        val (piece, whole, orientations) = halves[index]
        for (orientation in orientations.filter { it.below == below }) {
            for (x in origins(orientation)) {
                if (!limit.takeNode()) return false
                val at = PointUm(Um(x), crease.from.y)
                val cut = env.verify(piece, whole, orientation.turn, at) as? LengthwiseFoldCheck.Verified ?: continue
                val region = PolygonRegionUm(cut.unfoldedCutLine)
                val span = XSpan(cut.unfoldedCutLine.vertices)
                if (placed.any { other ->
                        !span.separated(other.span, problem.pieceGap.value) &&
                            !region.isSeparatedFrom(other.region, problem.pieceGap)
                    }
                ) {
                    continue
                }
                placed.add(PlacedCut(FoldHalfPlacement(piece.id, orientation.turn, at, cut), region, span))
                if (placeNext(index + 1, below)) return true
                placed.removeAt(placed.lastIndex)
                if (limit.exhausted) return false
            }
        }
        return false
    }

    private fun origins(orientation: Orientation): Sequence<Long> = sequence {
        val (left, right) = orientation.span
        val lo = maxOf(-GEOMETRY_LIMIT, creaseSpan.lo - orientation.edge.lo, clothSpan.lo + env.guard.value - left)
        val hi = minOf(GEOMETRY_LIMIT, creaseSpan.hi - orientation.edge.hi, clothSpan.hi - env.guard.value - right)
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
        yieldAll(hints)
        var x = lo + problem.grid.value
        while (x < hi) {
            if (x !in hints) yield(x)
            x += problem.grid.value
        }
    }
}

private data class HalfToPlace(val piece: SolvePiece, val whole: PolygonUm, val orientations: List<Orientation>)
private data class Orientation(val turn: Turn, val below: Boolean, val span: XSpan, val edge: XSpan)
private data class PlacedCut(val witness: FoldHalfPlacement, val region: PolygonRegionUm, val span: XSpan)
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
