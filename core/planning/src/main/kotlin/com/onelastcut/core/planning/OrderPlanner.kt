package com.onelastcut.core.planning

import com.onelastcut.core.drafting.TemplateDrafter
import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.CurveMode
import com.onelastcut.core.model.DraftResult
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.solver.ApprovedInnerSleeveSweep
import com.onelastcut.core.solver.ApprovedJoinOption
import com.onelastcut.core.solver.ApprovedUnderarmPiecing
import com.onelastcut.core.solver.IntactFirstJoinSolver
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Cloth in the cloth frame, x along the grain. [edgeGuard] has one entry per segment of [outline], then of each hole.
 * [flaws] are already grown by the base guard. A one-way print or nap allows only turn zero.
 * It has no place for border bands or a print repeat: a caller that needs either must not plan with it.
 */
data class PlanCloth(
    val outline: PolygonUm,
    val holes: List<PolygonUm>,
    val edgeGuard: List<Um>,
    val flaws: List<PolygonUm>,
    val oneWay: Boolean = false,
) {
    companion object {
        fun rectangle(length: Um, width: Um, guard: Um, flaws: List<PolygonUm> = emptyList()): PlanCloth {
            val zero = Um(0)
            val corners =
                listOf(PointUm(zero, zero), PointUm(length, zero), PointUm(length, width), PointUm(zero, width))
            return PlanCloth(PolygonUm(corners), emptyList(), List(4) { guard }, flaws)
        }
    }
}

/** Every option shares [boardMillis]; [perOption] caps each one. At most four options are worked on at once. */
data class PlanSettings(
    val grid: Um,
    val pieceGap: Um,
    val boardMillis: Long = 8_000,
    val perOption: Budget = Budget(8_000, 200_000),
)

/** Joins the shop and customer allow, drafted by the caller. The join solver takes exact rectangular panels only. */
data class JoinCandidates(
    val options: List<ApprovedJoinOption> = emptyList(),
    val innerSleeve: ApprovedInnerSleeveSweep? = null,
    val underarm: ApprovedUnderarmPiecing? = null,
)

sealed interface PlanOutcome {
    data object Pending : PlanOutcome

    /** The order cannot be put to the solver as it stands. This says nothing about the cloth. */
    data class NotPlanned(val reason: String) : PlanOutcome

    /**
     * [verdict] answers exactly [problem]. For a join, [problem] is the plain order and the verdict carries the
     * pieces that replace the split one.
     */
    data class Decided(val problem: Problem, val verdict: Verdict, val route: PlanRoute) : PlanOutcome
}

/** [order] is the order this option drafts, so its sleeve length is the option's. */
data class PlannedOption(val order: Order, val joined: Boolean, val outcome: PlanOutcome)

/** The order as written first, then each other acceptable sleeve length, then one joined option if it was tried. */
data class OrderPlan(val options: List<PlannedOption>)

/**
 * The one way from cloth and an order to verdicts. Each option is drafted afresh and solved over every turn its
 * template allows, with a pair on a common turn. NO FIT appears only with a proof for that whole option; anything
 * unfinished, failed or cancelled is unresolved or ends the flow.
 */
class OrderPlanner internal constructor(
    private val drafter: TemplateDrafter,
    private val settings: PlanSettings,
    internal val decision: FlatDecision,
) {
    constructor(drafter: TemplateDrafter, settings: PlanSettings) : this(drafter, settings, FlatDecision())

    /**
     * Emits the whole plan each time an option settles, starting with every option pending. [joins] are tried only
     * once the order as written is proven not to fit. Cancel the collector to stop all work.
     */
    fun plan(cloth: PlanCloth, order: Order, joins: JoinCandidates? = null): Flow<OrderPlan> = flow {
        val start = TimeSource.Monotonic.markNow()
        val lengths = (listOf(order.options.sleeveLength) + order.options.acceptableSleeveLengths).distinct()
        val options = lengths.map { PlannedOption(order.withSleeve(it), false, PlanOutcome.Pending) }.toMutableList()
        emit(OrderPlan(options.toList()))
        coroutineScope {
            val settled = Channel<Pair<Int, PlanOutcome>>(Channel.UNLIMITED)
            val slots = Semaphore(PARALLEL_OPTIONS)
            for ((index, option) in options.withIndex()) {
                settle(settled, slots, index) { decide(cloth, option.order, start) }
            }
            var open = options.size
            while (open > 0) {
                val (index, outcome) = settled.receive()
                open--
                options[index] = options[index].copy(outcome = outcome)
                val missed = outcome as? PlanOutcome.Decided
                if (index == 0 && joins != null && missed != null && missed.verdict.provesNoFit()) {
                    options += PlannedOption(order, true, PlanOutcome.Pending)
                    open++
                    settle(settled, slots, options.lastIndex) { join(missed.problem, order, joins, start) }
                }
                emit(OrderPlan(options.toList()))
            }
        }
    }

    /** The exact problem an option is judged on, for replaying a stored fit. Null when it cannot be planned. */
    fun problem(cloth: PlanCloth, order: Order): Problem? =
        (prepare(cloth, order) as? Prepared.Ready)?.problem

    private fun CoroutineScope.settle(
        settled: Channel<Pair<Int, PlanOutcome>>,
        slots: Semaphore,
        index: Int,
        work: suspend () -> PlanOutcome,
    ) {
        launch(Dispatchers.Default) { slots.withPermit { settled.send(index to work()) } }
    }

    private suspend fun decide(cloth: PlanCloth, order: Order, start: TimeMark): PlanOutcome {
        checkFlatCancellation()
        val problem = when (val prepared = prepare(cloth, order)) {
            is Prepared.Refused -> return PlanOutcome.NotPlanned(prepared.reason)
            is Prepared.Ready -> prepared.problem
        }
        val budget = remaining(start)
        if (budget.millis <= 0) {
            val late = Verdict.Unresolved(problem.basis(Proof.INCOMPLETE, 0, start), "Board deadline elapsed")
            return PlanOutcome.Decided(problem, late, PlanRoute.GRID)
        }
        val routed = decision.route(problem, budget)
        return PlanOutcome.Decided(problem, routed.verdict, routed.route)
    }

    private suspend fun join(
        problem: Problem,
        order: Order,
        joins: JoinCandidates,
        start: TimeMark,
    ): PlanOutcome {
        val result = IntactFirstJoinSolver().decide(
            problem, remaining(start), joins.options, order.options.allowedJoins,
            innerSleeve = joins.innerSleeve, underarm = joins.underarm,
        ).verdict
        checkFlatCancellation()
        val verdict = when (result) {
            is Verdict.FitsWithJoin ->
                problem.checkedJoin(result) ?: undecided(result.basis, "Join failed the exact check")
            is Verdict.Unresolved -> result
            // This option is about the join, so an answer for the plain order does not belong on it.
            else -> undecided(result.basis, "Join search did not return a joined layout")
        }
        return PlanOutcome.Decided(problem, verdict, PlanRoute.JOIN)
    }

    private fun Problem.checkedJoin(fit: Verdict.FitsWithJoin): Verdict.FitsWithJoin? {
        val halves = fit.join.pieces.map { straightSolvePiece(it, it.turns) ?: return null }
        val turns = fit.layout.placements.filter { pose -> halves.any { it.id == pose.pieceId } }.map { it.turn }
        if (halves.size != 2 || turns.distinct().size != 1 || pieces.none { it.id == fit.join.splits }) return null
        val joined = copy(pieces = pieces.filter { it.id != fit.join.splits } + halves)
        val placed = joined.placedCutLines(fit.layout) ?: return null
        return fit.copy(minClearance = joined.residualClearance(placed) ?: return null)
    }

    private fun remaining(start: TimeMark) = settings.perOption.copy(
        millis = minOf(settings.perOption.millis, settings.boardMillis - start.elapsedNow().inWholeMilliseconds),
    )

    private sealed interface Prepared {
        data class Ready(val problem: Problem) : Prepared
        data class Refused(val reason: String) : Prepared
    }

    private fun prepare(cloth: PlanCloth, order: Order): Prepared {
        val options = order.options
        val refusal = when {
            // An envelope is larger than the garment piece, so a miss with it would prove nothing about the order.
            options.curveMode != CurveMode.DRAWN -> "Flat planning requires DRAWN curves"
            else -> flatOrderRefusal(order)
        }
        if (refusal != null) return Prepared.Refused(refusal)
        // Joins are searched as their own option. The plain order is drafted without them.
        val draft = drafter.draft(order.copy(options = options.copy(allowedJoins = emptySet())))
        if (draft !is DraftResult.Drafted) return Prepared.Refused("Could not draft every piece from the measurements")
        val pieces = wholeFlatPieces(draft.pieces, cloth.oneWay)
            ?: return Prepared.Refused("A drafted piece has no exact flat outline")
        return Prepared.Ready(
            Problem(
                cloth.outline, cloth.holes, cloth.edgeGuard, cloth.flaws, emptyList(), PrintRepeat.None, pieces,
                settings.pieceGap, settings.grid, emptyList(),
            ),
        )
    }
}

internal fun Order.withSleeve(length: Mm) = copy(options = options.copy(sleeveLength = length))

internal fun Verdict.provesNoFit() = this is Verdict.NoFit && basis.proof == Proof.NONE_ANYWHERE

private const val PARALLEL_OPTIONS = 4
