package com.onelastcut.core.planning

import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/** What would make a refused order fit. Each question has its own budget and stops when its caller is cancelled. */
data class AdviceBudget(val totalMillis: Long = 20_000, val perSolve: Budget = Budget(8_000, 200_000))

sealed interface SleeveAdvice {
    /**
     * [order] fits on the cloth, checked exactly. [nextStepRuledOut] is true only when the next longer step is
     * proven not to fit. Otherwise it was too tight on the grid or not tried, and a longer sleeve may still fit.
     */
    data class Fits(val order: Order, val fit: Verdict.Fits, val nextStepRuledOut: Boolean) : SleeveAdvice

    /** Proven for [order], whose sleeve is the shortest step the pattern can draw. */
    data class EvenShortestMisses(val order: Order) : SleeveAdvice
    data class Unresolved(val reason: String) : SleeveAdvice
}

/** A layout already found for the same cloth and order with its sleeve cut to [length]. */
data class KnownSleeve(val length: Mm, val fit: Verdict.Fits)

/**
 * A shorter sleeve that fits, found by bisecting whole [step]s. Shorter cut lines lie inside longer ones only to about
 * a micrometre of drafting round-off, so bisection picks which steps to try and every claim rests on its own solve.
 * The answer is never shorter than a [known] sleeve that passes the exact check again here; the rest are ignored.
 */
suspend fun OrderPlanner.longestSleeveThatFits(
    cloth: PlanCloth,
    order: Order,
    step: Um = HALF_INCH,
    budget: AdviceBudget = AdviceBudget(),
    known: List<KnownSleeve> = emptyList(),
): SleeveAdvice {
    require(step.value > 0) { "Expected a positive step" }
    val start = TimeSource.Monotonic.markNow()
    val ordered = order.options.sleeveLength.restrictedExactUm()
        ?: return SleeveAdvice.Unresolved("Sleeve length is not in whole micrometres")
    val held = known.sortedByDescending { it.length.value }.firstNotNullOfOrNull { heldSleeve(cloth, order, it) }
    val floor = held?.order?.options?.sleeveLength?.restrictedExactUm()?.value ?: 0
    val ladder = mutableListOf<Pair<Order, Problem>>()
    var length = (ordered.value - 1) / step.value * step.value
    while (length > floor && ladder.size < MAX_SLEEVE_STEPS) {
        checkFlatCancellation()
        val shorter = order.withSleeve(Mm(length / 1_000.0))
        val problem = problem(cloth, shorter) ?: break
        ladder += shorter to problem
        length -= step.value
    }
    if (ladder.isEmpty()) return held ?: SleeveAdvice.Unresolved("The pattern has no shorter sleeve")

    var low = 0
    var high = ladder.size
    var best: Verdict.Fits? = null
    // The last miss is always the step just above the best fit, or the shortest step when nothing fits.
    var missProven = false
    fun stopped(reason: String) = best?.let { SleeveAdvice.Fits(ladder[high].first, it, false) }
        ?: held ?: SleeveAdvice.Unresolved(reason)
    while (low < high) {
        val left = budget.totalMillis - start.elapsedNow().inWholeMilliseconds
        if (left <= 0) return stopped("Sleeve budget elapsed")
        val mid = low + (high - low) / 2
        val limit = budget.perSolve.copy(millis = minOf(left, budget.perSolve.millis))
        val verdict = decision.decide(ladder[mid].second, limit)
        checkFlatCancellation()
        when (verdict) {
            is Verdict.Fits -> {
                high = mid
                best = verdict
            }
            // A length that ran out of time proves nothing, but a shorter one is easier and may still be decided.
            else -> {
                low = mid + 1
                missProven = verdict.provesNoFit()
            }
        }
    }
    best?.let { return SleeveAdvice.Fits(ladder[high].first, it, missProven) }
    if (held != null) {
        val nextStep = ladder.last().first.options.sleeveLength.restrictedExactUm()?.value == floor + step.value
        return held.copy(nextStepRuledOut = missProven && nextStep)
    }
    if (missProven) return SleeveAdvice.EvenShortestMisses(ladder.last().first)
    return SleeveAdvice.Unresolved("The shortest sleeve was too tight or not decided")
}

private fun OrderPlanner.heldSleeve(cloth: PlanCloth, order: Order, known: KnownSleeve): SleeveAdvice.Fits? {
    if (known.length.value >= order.options.sleeveLength.value) return null
    val shorter = order.withSleeve(known.length)
    val problem = problem(cloth, shorter) ?: return null
    return if (replayFit(problem, known.fit) == null) null else SleeveAdvice.Fits(shorter, known.fit, false)
}

/** The shortest clean rectangle of this cloth's width that holds the order, on whole [step]s up to [longest]. */
suspend fun OrderPlanner.shortestLengthThatFits(
    cloth: PlanCloth,
    order: Order,
    step: Um = TEN_MM,
    longest: Um = FIVE_METRES,
    budget: AdviceBudget = AdviceBudget(),
): YardageAdvice {
    require(step.value > 0 && longest.value >= step.value) { "Expected 0 < step <= longest" }
    val width = cloth.outline.box().height
    val guard = cloth.edgeGuard.maxBy { it.value }
    val open = PlanCloth.rectangle(longest, width, guard).copy(oneWay = cloth.oneWay)
    val problem = problem(open, order) ?: return YardageAdvice.Unresolved("The order cannot be planned", null)
    val floor = problem.minimumLength() ?: step
    // Rows already give a length that fits, so the search never has to solve long, mostly empty cloth.
    val rowEnd = problem.rowLayouts().shortestFirst.firstOrNull()?.let { problem.placedCutLines(it) }
        ?.maxOf { piece -> piece.cutLine.vertices.maxOf { it.x.value } }
    val ceiling = rowEnd?.let { it + guard.value } ?: longest.value
    // One step under the proven floor, so that a fit at the floor also shows the next step down ruled out.
    val from = maxOf((floor.value - 1) / step.value * step.value, step.value)
    val upTo = minOf((ceiling + step.value - 1) / step.value * step.value, longest.value / step.value * step.value)
    val question = YardageQuestion(problem, width, guard, Um(minOf(from, upTo)), Um(upTo), step)
    return adviseYardage(question, decision, YardageBudget(budget.totalMillis, budget.perSolve))
}

/**
 * Which pieces are to blame for a proven miss. Taking a piece away can only make room: the rest keep every rule, and a
 * pair mark goes only when its twin has gone. Null when the miss is not proven.
 */
suspend fun OrderPlanner.conflictingPieces(
    cloth: PlanCloth,
    order: Order,
    budget: AdviceBudget = AdviceBudget(),
): ShortfallDetection? {
    val start = TimeSource.Monotonic.markNow()
    val problem = problem(cloth, order) ?: return null
    val baseline = decision.decide(problem, budget.perSolve.within(budget.totalMillis))
    checkFlatCancellation()
    if (!baseline.provesNoFit()) return null
    val limit = ShortfallBudget(MAX_CONFLICT_PROBES, budget.totalMillis.milliseconds)
    return detectShortfallWithin(problem.pieces.map { it.id }, baseline, limit, start) { retained, left ->
        decision.decide(problem.keeping(retained), budget.perSolve.within(left.inWholeMilliseconds))
            .also { checkFlatCancellation() }
    }
}

private fun Budget.within(millis: Long) = copy(millis = minOf(this.millis, millis))

private fun Problem.keeping(retained: Set<PieceId>) = copy(
    pieces = pieces.filter { it.id in retained }.map { if (it.pairOf in retained) it else it.copy(pairOf = null) },
)

private val HALF_INCH = Um(12_700)
private val TEN_MM = Um(10_000)
private val FIVE_METRES = Um(5_000_000)
private const val MAX_SLEEVE_STEPS = 48
private const val MAX_CONFLICT_PROBES = 16
