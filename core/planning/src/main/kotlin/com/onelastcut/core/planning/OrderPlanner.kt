package com.onelastcut.core.planning

import com.onelastcut.core.drafting.GuidanceRefusal
import com.onelastcut.core.drafting.TapeGuideResult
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
import com.onelastcut.core.model.SolvePiece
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

/**
 * A photographed cloth to plan on. [guard] is the base guard of decision 0007. [chalk] is how its rectangle is found
 * again with a tape, or null when the rectangle's sides are edges the tailor can touch.
 */
class SquaredStock(
    val cloth: SquaredCloth,
    val guard: Um,
    val chalk: ChalkFrame?,
    val oneWay: Boolean = false,
)

/** Every option shares [boardMillis]; [perOption] caps each one. At most four options are worked on at once. */
data class PlanSettings(
    val grid: Um,
    val pieceGap: Um,
    val boardMillis: Long = 8_000,
    val perOption: Budget = Budget(8_000, 200_000),
    val rankingMillis: Long = RANKING_MILLIS,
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
     * [verdict] answers exactly [problem]. On a photographed cloth that is the outer problem for NO FIT and the inner
     * one for everything else. For a join, [problem] is the plain order and the verdict carries the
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
    constructor(drafter: TemplateDrafter, settings: PlanSettings) :
        this(drafter, settings, FlatDecision(rankingMillis = settings.rankingMillis))

    /**
     * Emits the whole plan each time an option settles, starting with every option pending. [joins] are tried only
     * once the order as written is proven not to fit. Cancel the collector to stop all work.
     */
    fun plan(cloth: PlanCloth, order: Order, joins: JoinCandidates? = null): Flow<OrderPlan> =
        settleAll(order, joins) { option, start -> decide(cloth, option, start) }

    /**
     * The same for a photographed cloth (decisions 0027 and 0029). FITS is checked on the outline as measured, NO FIT
     * is proven on a rectangle that contains the real cloth, and everything else is unresolved. Joins are not searched.
     *
     * [cut] are pieces already cut out. They are left out of the plan, so [stock] must already be without their cloth:
     * see [SquaredCloth.without]. The answer is about what is left of the order.
     */
    fun plan(stock: SquaredStock, order: Order, cut: List<CutPiece> = emptyList()): Flow<OrderPlan> =
        settleAll(order, null) { option, start -> decide(stock, option, start, cut) }

    private fun settleAll(
        order: Order,
        joins: JoinCandidates?,
        decide: suspend (Order, TimeMark) -> PlanOutcome,
    ): Flow<OrderPlan> = flow {
        val start = TimeSource.Monotonic.markNow()
        val lengths = (listOf(order.options.sleeveLength) + order.options.acceptableSleeveLengths).distinct()
        val options = lengths.map { PlannedOption(order.withSleeve(it), false, PlanOutcome.Pending) }.toMutableList()
        emit(OrderPlan(options.toList()))
        coroutineScope {
            val settled = Channel<Pair<Int, PlanOutcome>>(Channel.UNLIMITED)
            val slots = Semaphore(PARALLEL_OPTIONS)
            for ((index, option) in options.withIndex()) {
                settle(settled, slots, index) { decide(option.order, start) }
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

    /** Null when the order cannot be planned. The inner problem is the one a stored fit answers. */
    fun problems(stock: SquaredStock, order: Order, cut: List<CutPiece> = emptyList()): SquaredProblems? =
        (pieces(order, stock.oneWay, cut) as? Drafted.Pieces)?.let { stock.problems(it) }

    /** [replayFit] for a photographed cloth: on the squared rectangle, and again on the outline as measured. */
    fun replayFit(
        stock: SquaredStock,
        order: Order,
        fit: Verdict.Fits,
        cut: List<CutPiece> = emptyList(),
    ): List<PlacedPiece>? {
        val problems = problems(stock, order, cut) ?: return null
        if (squaredVerdict(problems, fit, null) !is Verdict.Fits) return null
        return replayFit(problems.inner, fit)
    }

    /**
     * Marking steps for a stored fit, measured from the two chalked lines of [SquaredStock.chalk], which come first.
     * The cuts that the rounded marks lead to pass the check on the outline as measured, with the chalk reach in full.
     */
    fun tapeGuide(
        stock: SquaredStock,
        order: Order,
        fit: Verdict.Fits,
        cut: List<CutPiece> = emptyList(),
    ): TapeGuideResult {
        val refused = TapeGuideResult.Refused(GuidanceRefusal.NOT_VERIFIED)
        if (replayFit(stock, order, fit, cut) == null) return refused
        // The planned margin has room for rounding in it. A mark may use that room, but not the chalk's own reach.
        val reach = stock.chalk?.reach ?: Um(0)
        val pieces = pieces(order, stock.oneWay, cut) as? Drafted.Pieces ?: return refused
        val problem = stock.problems(pieces, reach).inner
        val kept = Um(stock.guard.value + reach.value)
        val guide = drafter.tapeGuide(
            order, problem, fit.copy(basis = fit.basis.copy(guard = kept)), cut.map { it.id }.toSet(),
        )
        if (guide !is TapeGuideResult.Ready) return guide
        return if (guide.markedCuts.values.all { stock.cloth.clearsMeasuredCloth(it, kept) }) guide else refused
    }

    /** Everything a cut must stay out of, already grown by every margin, in the squared frame. For drawing. */
    fun keptClear(stock: SquaredStock): List<PolygonUm> = stock.problems(Drafted.Pieces(emptyList())).inner.flaws

    private fun SquaredStock.problems(pieces: Drafted.Pieces, kept: Um = chalk?.reserve ?: Um(0)) =
        squaredProblems(cloth, pieces.pieces, guard, settings.pieceGap, settings.grid, chalk = kept)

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

    private suspend fun decide(
        stock: SquaredStock,
        order: Order,
        start: TimeMark,
        cut: List<CutPiece>,
    ): PlanOutcome {
        checkFlatCancellation()
        val problems = when (val prepared = pieces(order, stock.oneWay, cut)) {
            is Drafted.Refused -> return PlanOutcome.NotPlanned(prepared.reason)
            is Drafted.Pieces -> stock.problems(prepared)
        }
        val (inner, outer) = problems.inner to problems.outer
        outer.sizeShortfall()?.let {
            val basis = outer.basis(Proof.NONE_ANYWHERE, 0, start)
            return PlanOutcome.Decided(outer, Verdict.NoFit(basis, listOf(it)), PlanRoute.SIZE)
        }
        val budget = remaining(start)
        if (budget.millis <= 0) {
            val late = Verdict.Unresolved(inner.basis(Proof.INCOMPLETE, 0, start), "Board deadline elapsed")
            return PlanOutcome.Decided(inner, late, PlanRoute.GRID)
        }
        // A miss inside proves nothing by itself, so part of the time is kept for the proof.
        val whole = inner == outer
        val first = if (whole) budget else budget.copy(millis = budget.millis * INNER_PARTS / BUDGET_PARTS)
        val routed = decision.route(inner, first)
        if (whole || routed.verdict is Verdict.Fits) {
            return PlanOutcome.Decided(inner, squaredVerdict(problems, routed.verdict, null), routed.route)
        }
        val left = remaining(start)
        val proof = if (left.millis > 0) decision.decide(outer, left) else null
        checkFlatCancellation()
        val verdict = squaredVerdict(problems, routed.verdict, proof)
        return PlanOutcome.Decided(if (verdict is Verdict.NoFit) outer else inner, verdict, PlanRoute.GRID)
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

    private sealed interface Drafted {
        data class Pieces(val pieces: List<SolvePiece>) : Drafted
        data class Refused(val reason: String) : Drafted
    }

    private fun prepare(cloth: PlanCloth, order: Order): Prepared = when (val drafted = pieces(order, cloth.oneWay)) {
        is Drafted.Pieces -> Prepared.Ready(
            Problem(
                cloth.outline, cloth.holes, cloth.edgeGuard, cloth.flaws, emptyList(), PrintRepeat.None, drafted.pieces,
                settings.pieceGap, settings.grid, emptyList(),
            ),
        )
        is Drafted.Refused -> Prepared.Refused(drafted.reason)
    }

    private fun pieces(order: Order, oneWay: Boolean, cut: List<CutPiece> = emptyList()): Drafted {
        val options = order.options
        val refusal = when {
            // An envelope is larger than the garment piece, so a miss with it would prove nothing about the order.
            options.curveMode != CurveMode.DRAWN -> "Flat planning requires DRAWN curves"
            else -> flatOrderRefusal(order)
        }
        if (refusal != null) return Drafted.Refused(refusal)
        // Joins are searched as their own option. The plain order is drafted without them.
        val draft = drafter.draft(order.copy(options = options.copy(allowedJoins = emptySet())))
        if (draft !is DraftResult.Drafted) return Drafted.Refused("Could not draft every piece from the measurements")
        val pieces = wholeFlatPieces(draft.pieces, oneWay)
            ?: return Drafted.Refused("A drafted piece has no exact flat outline")
        val left = pieces.without(cut) ?: return Drafted.Refused("The cut pieces do not match this order")
        return if (left.isEmpty()) Drafted.Refused("Every piece is already cut") else Drafted.Pieces(left)
    }
}

internal fun Order.withSleeve(length: Mm) = copy(options = options.copy(sleeveLength = length))

internal fun Verdict.provesNoFit() = this is Verdict.NoFit && basis.proof == Proof.NONE_ANYWHERE

private const val PARALLEL_OPTIONS = 4
private const val INNER_PARTS = 3
private const val BUDGET_PARTS = 5
