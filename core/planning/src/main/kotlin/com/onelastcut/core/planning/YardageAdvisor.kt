package com.onelastcut.core.planning

import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.LayoutSolver
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import kotlin.time.TimeSource

/** One eighth of an inch: the unit the tailor reads off the tape and buys cloth by. */
val EIGHTH_INCH = Um(3_175)

/**
 * `pieces` and every solve setting (turns, gap, grid, links) come from [Problem]; only the cloth is replaced by a plain
 * rectangle `length` along the grain (x) and `width` across it, with `edgeGuard` on all four edges.
 */
data class YardageQuestion(
    val pieces: Problem,
    val width: Um,
    val edgeGuard: Um,
    val shortest: Um,
    val longest: Um,
    val step: Um = EIGHTH_INCH,
)

data class YardageBudget(val totalMillis: Long, val perSolve: Budget, val maxSolves: Int = 24)

sealed interface YardageAdvice {
    /**
     * The order fits on `length`. `shorterRuledOut` is true only when the solver proved NO FIT one step shorter, so
     * `length` is the true shortest on this step. Otherwise a shorter length was too tight on the grid or not decided.
     */
    data class Shortest(val length: Um, val fit: Verdict, val shorterRuledOut: Boolean) : YardageAdvice

    /** Proven: even `longest` cannot hold the order. */
    data class NoneUpTo(val longest: Um, val proof: Verdict.NoFit) : YardageAdvice

    /** Not decided. `fitsAt` is a length already shown to fit, if any, so the tailor still has an upper figure. */
    data class Unresolved(val reason: String, val fitsAt: Um?) : YardageAdvice
}

/**
 * Bisects the cloth length on whole steps. More length never removes a layout from a rectangle, so a fit at one
 * length is a fit at every longer one. Only a proven NO FIT moves the lower bound with proof; TOO TIGHT moves it
 * without proof, and an undecided solve stops the search so nothing is guessed.
 */
suspend fun adviseYardage(
    question: YardageQuestion,
    solver: LayoutSolver,
    budget: YardageBudget,
    clock: TimeSource = TimeSource.Monotonic,
): YardageAdvice {
    val started = clock.markNow()
    val q = question
    val template = q.pieces
    when {
        q.width.value <= 0 || q.step.value <= 0 || q.edgeGuard.value < 0 ->
            return YardageAdvice.Unresolved("Expected a positive width and step", null)
        q.shortest.value <= 0 || q.longest.value < q.shortest.value ->
            return YardageAdvice.Unresolved("Expected 0 < shortest <= longest", null)
        q.longest.value > GEOMETRY_LIMIT || q.width.value > GEOMETRY_LIMIT ->
            return YardageAdvice.Unresolved("Length or width out of range", null)
        template.pieces.isEmpty() -> return YardageAdvice.Unresolved("The order has no pieces", null)
        template.holes.isNotEmpty() || template.flaws.isNotEmpty() || template.bands.isNotEmpty() ->
            return YardageAdvice.Unresolved("Holes, flaws and bands belong to a real cloth", null)
        budget.totalMillis <= 0 || budget.maxSolves <= 0 ->
            return YardageAdvice.Unresolved("Invalid yardage budget", null)
    }
    val steps = (q.longest.value - q.shortest.value) / q.step.value
    fun lengthAt(index: Long) = Um(q.shortest.value + index * q.step.value)
    var solves = 0

    suspend fun solve(index: Long): Verdict? {
        if (solves >= budget.maxSolves || started.elapsedNow().inWholeMilliseconds >= budget.totalMillis) return null
        solves++
        checkFlatCancellation()
        val length = lengthAt(index).value
        val cloth = PolygonUm(
            listOf(point(0, 0), point(length, 0), point(length, q.width.value), point(0, q.width.value)),
        )
        return solver.decide(template.copy(cloth = cloth, edgeGuard = List(4) { q.edgeGuard }), budget.perSolve)
    }

    val top = solve(steps) ?: return YardageAdvice.Unresolved("Yardage budget elapsed", null)
    when (top) {
        is Verdict.NoFit -> return YardageAdvice.NoneUpTo(lengthAt(steps), top)
        is Verdict.Tight, is Verdict.Unresolved ->
            return YardageAdvice.Unresolved("Not decided at the longest length: ${top.describe()}", null)
        is Verdict.Fits, is Verdict.FitsWithJoin -> Unit
    }
    // Invariant: `hi` fits; every index below `lo` is known not to fit; `proven` says whether lo - 1 is a proven miss.
    var hi = steps
    var fit: Verdict = top
    var lo = 0L
    var proven = true
    while (lo < hi) {
        val mid = lo + (hi - lo) / 2
        val verdict = solve(mid) ?: return YardageAdvice.Unresolved("Yardage budget elapsed", lengthAt(hi))
        when (verdict) {
            is Verdict.Fits, is Verdict.FitsWithJoin -> {
                hi = mid
                fit = verdict
            }
            is Verdict.NoFit -> {
                lo = mid + 1
                proven = true
            }
            is Verdict.Tight -> {
                lo = mid + 1
                proven = false
            }
            is Verdict.Unresolved ->
                return YardageAdvice.Unresolved("Not decided at ${lengthAt(mid).value} um", lengthAt(hi))
        }
    }
    // lo == 0 means the shortest asked-for length already fits; nothing shorter was asked about.
    return YardageAdvice.Shortest(lengthAt(hi), fit, shorterRuledOut = hi > 0 && proven)
}

private fun point(x: Long, y: Long) = PointUm(Um(x), Um(y))

private fun Verdict.describe() = when (this) {
    is Verdict.Unresolved -> reason
    is Verdict.Tight -> "too tight on the grid"
    else -> this::class.simpleName.orEmpty()
}
