package com.onelastcut.app

import com.onelastcut.core.drafting.TemplateDrafter
import com.onelastcut.core.model.CurveMode
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.planning.AdviceBudget
import com.onelastcut.core.planning.KnownSleeve
import com.onelastcut.core.planning.OrderPlanner
import com.onelastcut.core.planning.PlanCloth
import com.onelastcut.core.planning.PlanOutcome
import com.onelastcut.core.planning.PlanRoute
import com.onelastcut.core.planning.PlanSettings
import com.onelastcut.core.planning.ShortfallDetection
import com.onelastcut.core.planning.SleeveAdvice
import com.onelastcut.core.planning.YardageAdvice
import com.onelastcut.core.planning.conflictingPieces
import com.onelastcut.core.planning.longestSleeveThatFits
import com.onelastcut.core.planning.replayFit
import com.onelastcut.core.planning.shortestLengthThatFits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
internal data class FlawBox(
    val left: String = "",
    val right: String = "",
    val top: String = "",
    val bottom: String = "",
) {
    fun buffered(length: String, width: String): PolygonUm? {
        val coordinates = listOf(left, right, top, bottom, length, width)
            .map { it.toIntOrNull()?.takeIf { n -> n in 0..5000 } ?: return null }
        val (x0, x1, y0, y1) = coordinates
        val along = coordinates[4]
        val across = coordinates[5]
        if (x0 >= x1 || y0 >= y1 || x1 > along || y1 > across) return null
        fun point(x: Int, y: Int) = PointUm(Um(x.coerceIn(0, along) * 1000L), Um(y.coerceIn(0, across) * 1000L))
        return PolygonUm(
            listOf(
                point(x0 - 10, y0 - 10), point(x1 + 10, y0 - 10),
                point(x1 + 10, y1 + 10), point(x0 - 10, y1 + 10),
            ),
        )
    }
}

@Serializable
internal data class TapeInput(
    val length: String = "",
    val width: String = "",
    val values: Map<OrderField, String> = emptyMap(),
    val alternate: String = "",
    val flaw: FlawBox? = null,
) {
    val measured get() = listOf(length, width).all { (it.toIntOrNull() ?: 0) in 1..5000 } &&
        (flaw == null || flaw.buffered(length, width) != null)
    val validSleeves get() = alternate.isBlank() || (
        quarterInput(alternate)?.um?.value ?: Long.MAX_VALUE
        ) in 1L until (quarterInput(values[OrderField.SLEEVE_LENGTH].orEmpty())?.um?.value ?: 0L)

    fun order(shorter: Boolean): Order? {
        if (!measured || !validSleeves || (shorter && alternate.isBlank())) return null
        val sizes = if (shorter) values + (OrderField.SLEEVE_LENGTH to alternate) else values
        val order = OrderEntryState(values = sizes, folds = setOf(FoldScheme.FLAT)).checked().order ?: return null
        return order.copy(
            options = order.options.copy(
                curveMode = CurveMode.DRAWN, borderEdges = emptySet(), acceptableSleeveLengths = emptyList(),
            ),
        )
    }
}

@Serializable
internal data class LiveOption(
    val shorter: Boolean,
    val sleeve: String,
    val fit: Verdict.Fits?,
    val message: String,
    val decision: LiveDecision = if (fit != null) LiveDecision.GRID else LiveDecision.UNKNOWN,
    val minimumMm: Long = 0,
    val remainingMm: Long = -1,
)

internal data class Outline(val id: String, val outline: PolygonUm)

/** The studio's words for the planner in `core:planning`. No solver problem is built here. */
internal object LivePlanning {
    private val guard = Um(10_000)
    private val planner by lazy {
        val shop = PlanSettings(grid = Um(10_000), pieceGap = Um(3_000))
        OrderPlanner(TemplateDrafter.bundledPlainDartedBlouse(), shop)
    }

    suspend fun solve(input: TapeInput): List<LiveOption> = withContext(Dispatchers.Default) {
        val order = input.order(false) ?: return@withContext emptyList()
        val shorter = listOfNotNull(quarterInput(input.alternate)?.mm)
        val asked = order.copy(options = order.options.copy(acceptableSleeveLengths = shorter))
        planner.plan(cloth(input), asked).last().options.mapIndexed { index, planned ->
            liveOption(input, index > 0, planned.outcome)
        }
    }

    private fun liveOption(input: TapeInput, shorter: Boolean, outcome: PlanOutcome): LiveOption {
        val size = if (shorter) input.alternate else input.values.getValue(OrderField.SLEEVE_LENGTH)
        val sleeve = checkNotNull(quarterInput(size)).text
        val decided = outcome as? PlanOutcome.Decided
        val fit = decided?.verdict as? Verdict.Fits
        if (fit == null) {
            val (reason, minimum) = if (decided == null) LiveDecision.DRAFT to 0L else missDecision(decided)
            return LiveOption(shorter, sleeve, null, reason.name, reason, minimum)
        }
        val route = if (decided.route == PlanRoute.ROWS) LiveDecision.ROWS else LiveDecision.GRID
        val right = checkNotNull(replayFit(decided.problem, fit)) { "The planner returned an unchecked fit" }
            .maxOf { piece -> piece.cutLine.vertices.maxOf { it.x.value } }
        val remaining = (input.length.toLong() * 1000 - right - guard.value) / 1000
        return LiveOption(shorter, sleeve, fit, "Fits", route, remainingMm = remaining)
    }

    fun replay(input: TapeInput, option: LiveOption): List<Outline>? {
        val problem = problem(input, option.shorter) ?: return null
        val size = if (option.shorter) input.alternate else input.values[OrderField.SLEEVE_LENGTH] ?: return null
        if (quarterInput(size)?.text != option.sleeve) return null
        return replayFit(problem, option.fit ?: return null)?.map { Outline(it.id.value, it.cutLine) }
    }

    internal fun problem(input: TapeInput, shorter: Boolean): Problem? =
        input.order(shorter)?.let { planner.problem(cloth(input), it) }

    /** What would make a refused row fit. Slow, so it runs only when asked and stops when its collector is cancelled. */
    fun hints(
        input: TapeInput,
        shorter: Boolean,
        budget: AdviceBudget = AdviceBudget(),
        board: List<LiveOption> = emptyList(),
    ): Flow<LiveHint> = flow {
        val order = input.order(shorter) ?: return@flow
        val stock = cloth(input)
        val known = board.mapNotNull { option ->
            val fit = option.fit ?: return@mapNotNull null
            quarterInput(option.sleeve)?.let { KnownSleeve(it.mm, fit) }
        }
        emit(
            when (val sleeve = planner.longestSleeveThatFits(stock, order, budget = budget, known = known)) {
                is SleeveAdvice.Fits -> LiveHint.Sleeve(sleeve.order.sleeveText(), sleeve.nextStepRuledOut)
                is SleeveAdvice.EvenShortestMisses -> LiveHint.NoSleeve(sleeve.order.sleeveText())
                is SleeveAdvice.Unresolved -> LiveHint.SleeveUndecided
            },
        )
        emit(
            when (val yardage = planner.shortestLengthThatFits(stock, order, budget = budget)) {
                is YardageAdvice.Shortest -> LiveHint.Length(yardage.length.value / 1000, yardage.shorterRuledOut)
                is YardageAdvice.NoneUpTo -> LiveHint.NoLength(yardage.longest.value / 1000)
                is YardageAdvice.Unresolved ->
                    yardage.fitsAt?.let { LiveHint.Length(it.value / 1000, false) } ?: LiveHint.LengthUndecided
            },
        )
        when (val clash = planner.conflictingPieces(stock, order, budget)) {
            is ShortfallDetection.SinglePiece -> emit(LiveHint.Clash(listOf(clash.piece.value)))
            is ShortfallDetection.IrreducibleConflict -> emit(LiveHint.Clash(clash.pieces.map { it.value }.sorted()))
            else -> Unit
        }
    }.flowOn(Dispatchers.Default)

    private fun Order.sleeveText() = checkNotNull(quarterInput((options.sleeveLength.value / 25.4).toString())).text

    private fun cloth(input: TapeInput) = PlanCloth.rectangle(
        Um(input.length.toLong() * 1000), Um(input.width.toLong() * 1000), guard,
        listOfNotNull(input.flaw?.buffered(input.length, input.width)),
    )
}
