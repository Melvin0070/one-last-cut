package com.onelastcut.app

import com.onelastcut.core.drafting.TapeGuideResult
import com.onelastcut.core.drafting.TemplateDrafter
import com.onelastcut.core.model.CurveMode
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VecUm
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.planning.AdviceBudget
import com.onelastcut.core.planning.ChalkFrame
import com.onelastcut.core.planning.ChalkFraming
import com.onelastcut.core.planning.ClothSquaring
import com.onelastcut.core.planning.CutPiece
import com.onelastcut.core.planning.KnownSleeve
import com.onelastcut.core.planning.MeasuredCloth
import com.onelastcut.core.planning.OrderPlanner
import com.onelastcut.core.planning.PlanCloth
import com.onelastcut.core.planning.PlanOutcome
import com.onelastcut.core.planning.PlanRoute
import com.onelastcut.core.planning.PlanSettings
import com.onelastcut.core.planning.ShortfallDetection
import com.onelastcut.core.planning.SleeveAdvice
import com.onelastcut.core.planning.SquaredCloth
import com.onelastcut.core.planning.SquaredStock
import com.onelastcut.core.planning.YardageAdvice
import com.onelastcut.core.planning.chalkFrame
import com.onelastcut.core.planning.conflictingPieces
import com.onelastcut.core.planning.longestSleeveThatFits
import com.onelastcut.core.planning.replayFit
import com.onelastcut.core.planning.shortestLengthThatFits
import com.onelastcut.core.planning.squareCloth
import com.onelastcut.core.planning.without
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sin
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
    /** What the photo adds, set when the cloth is confirmed. Null plans the typed rectangle alone. */
    val photo: PhotoCloth? = null,
    /** What was cut from the cloth before this plan was made. Null plans the whole order. */
    val remnant: Remnant? = null,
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

/** True for the typed rectangle with nothing photographed on it and nothing cut from it. */
internal val TapeInput.plainTape get() = photo == null && remnant == null

private val TapeInput.cut get() = remnant?.cut.orEmpty().map { CutPiece(PieceId(it.id), it.turn) }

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

/** A miss that proves nothing about the real cloth. */
internal fun LiveOption.undecided(reason: LiveDecision) =
    copy(decision = reason, message = reason.name, minimumMm = 0)

/**
 * The size of an unaudited estimate is the inner limit of the edges, so a miss on it can be the estimate's fault. Only
 * the fit counts.
 */
internal fun LiveOption.onEstimate() = when (decision) {
    LiveDecision.SHORT, LiveDecision.NARROW, LiveDecision.AREA, LiveDecision.NO_FIT, LiveDecision.TIGHT ->
        undecided(LiveDecision.ESTIMATE)
    else -> this
}

internal data class Outline(val id: String, val outline: PolygonUm)

/**
 * What a plan is drawn on: the typed rectangle, or the one squared inside a photographed [cloth]. Everything is in the
 * plan's own frame. [margin] is kept from every edge.
 */
internal class PlanSheet(
    val length: Um,
    val width: Um,
    val margin: Um,
    val avoid: List<PolygonUm>,
    val cloth: PolygonUm?,
) {
    /** The first marks are two chalk lines, because the rectangle's own sides are nowhere on the cloth. */
    val chalked get() = cloth != null
}

/** The studio's words for the planner in `core:planning`. No solver problem is built here. */
internal object LivePlanning {
    private val guard = Um(10_000)
    private val drafter by lazy { TemplateDrafter.bundledPlainDartedBlouse() }
    internal val shop = PlanSettings(grid = Um(10_000), pieceGap = Um(3_000))
    private val planner by lazy { OrderPlanner(drafter, shop) }

    suspend fun solve(input: TapeInput): List<LiveOption> = solve(input, shop)

    /** [limits] says how long to search. A search they cut short is undecided, never a miss. */
    internal suspend fun solve(input: TapeInput, limits: PlanSettings): List<LiveOption> =
        withContext(Dispatchers.Default) {
            solve(
                input,
                if (limits ==
                    shop
                ) {
                    planner
                } else {
                    OrderPlanner(drafter, limits)
                },
            )
        }

    private suspend fun solve(input: TapeInput, planner: OrderPlanner): List<LiveOption> {
        val order = input.order(false) ?: return emptyList()
        val shorter = listOfNotNull(quarterInput(input.alternate)?.mm)
        val asked = order.copy(options = order.options.copy(acceptableSleeveLengths = shorter))
        val plan = if (input.plainTape) {
            planner.plan(cloth(input), asked)
        } else {
            planner.plan(checkNotNull(stock(input)) { "Confirmed a cloth that cannot be squared" }, asked, input.cut)
        }
        val sheet = checkNotNull(sheet(input))
        val options = plan.last().options.map { it.outcome }
        val boxed = input.plainTape && input.flaw != null && options.any { it.isNoFit() }
        // Cloth inside a hand-drawn box may be sound, so only a proof that ignores the box says no fit.
        val open = if (boxed) planner.plan(cloth(input.copy(flaw = null)), asked).last().options else null
        return options.mapIndexed { index, outcome ->
            val certain = open?.get(index)?.outcome
            when {
                certain == null || !outcome.isNoFit() -> liveOption(input, sheet, index > 0, outcome)
                certain.isNoFit() -> liveOption(input, sheet, index > 0, certain)
                else -> liveOption(input, sheet, index > 0, outcome).undecided(LiveDecision.BOXED)
            }
        }
    }

    private fun PlanOutcome.isNoFit() = this is PlanOutcome.Decided && gridDecision(verdict) == LiveDecision.NO_FIT

    private fun liveOption(input: TapeInput, sheet: PlanSheet, shorter: Boolean, outcome: PlanOutcome): LiveOption {
        val size = if (shorter) input.alternate else input.values.getValue(OrderField.SLEEVE_LENGTH)
        val sleeve = checkNotNull(quarterInput(size)).text
        val decided = outcome as? PlanOutcome.Decided
        val fit = decided?.verdict as? Verdict.Fits
        if (fit == null) {
            val (reason, minimum) = if (decided == null) LiveDecision.DRAFT to 0L else missDecision(decided)
            // No single length or width describes what a cloth with cut-out holes would need.
            if (input.remnant != null && reason in SIZE_MISSES) {
                return LiveOption(shorter, sleeve, null, LiveDecision.NO_FIT.name, LiveDecision.NO_FIT)
            }
            return LiveOption(shorter, sleeve, null, reason.name, reason, minimum)
        }
        val route = if (decided.route == PlanRoute.ROWS) LiveDecision.ROWS else LiveDecision.GRID
        // The holes of the pieces already cut may lie beyond the last one still to cut, so no length is known to be left.
        if (input.remnant != null) return LiveOption(shorter, sleeve, fit, "Fits", route)
        val right = checkNotNull(replayFit(decided.problem, fit)) { "The planner returned an unchecked fit" }
            .maxOf { piece -> piece.cutLine.vertices.maxOf { it.x.value } }
        val remaining = (sheet.length.value - right - sheet.margin.value) / 1000
        return LiveOption(shorter, sleeve, fit, "Fits", route, remainingMm = remaining)
    }

    fun replay(input: TapeInput, option: LiveOption): List<Outline>? {
        val order = input.order(option.shorter) ?: return null
        val size = if (option.shorter) input.alternate else input.values[OrderField.SLEEVE_LENGTH] ?: return null
        if (quarterInput(size)?.text != option.sleeve) return null
        val fit = option.fit ?: return null
        val placed = if (input.plainTape) {
            replayFit(planner.problem(cloth(input), order) ?: return null, fit)
        } else {
            planner.replayFit(stock(input) ?: return null, order, fit, input.cut)
        }
        return placed?.map { Outline(it.id.value, it.cutLine) }
    }

    /** Marking steps for a stored fit. On a photographed outline they are measured from the lines of [chalk]. */
    fun guide(input: TapeInput, option: LiveOption): TapeGuideResult? {
        val fit = option.fit ?: return null
        val order = input.order(option.shorter) ?: return null
        if (!input.plainTape) return planner.tapeGuide(stock(input) ?: return null, order, fit, input.cut)
        return drafter.tapeGuide(order, planner.problem(cloth(input), order) ?: return null, fit)
    }

    fun chalk(input: TapeInput): ChalkFrame? = stock(input)?.chalk

    /** Null when the sizes are missing, or the photographed cloth cannot be squared and chalked. */
    fun sheet(input: TapeInput): PlanSheet? {
        if (!input.measured) return null
        if (input.plainTape) {
            val tape = cloth(input)
            return PlanSheet(tape.outline.vertices[2].x, tape.outline.vertices[2].y, guard, tape.flaws, null)
        }
        val stock = stock(input) ?: return null
        val outline = if (input.photo?.outline == null) null else stock.cloth.outlineInPlan()
        val margin = Um(stock.guard.value + (stock.chalk?.reserve?.value ?: 0))
        val inner = stock.cloth.inner
        return PlanSheet(inner.width, inner.height, margin, planner.keptClear(stock), outline)
    }

    private fun SquaredCloth.outlineInPlan(): PolygonUm {
        val from = planArea()
        return PolygonUm(
            measured.outline.ring.vertices.map {
                PointUm(Um(it.x.value - from.left.value), Um(it.y.value - from.top.value))
            },
        )
    }

    /**
     * The photographed cloth, squared. An outline gives the cloth itself. Without one the typed rectangle is the cloth
     * and its sides are edges to touch, so there is nothing to chalk.
     */
    fun stock(input: TapeInput): SquaredStock? {
        if (input.plainTape || !input.measured) return null
        val whole = wholeStock(input) ?: return null
        val lost = input.remnant?.lost.orEmpty().map { it.area() }
        if (lost.isEmpty()) return whole
        val left = (whole.cloth.without(lost) as? ClothSquaring.Squared)?.cloth ?: return null
        return SquaredStock(left, whole.guard, whole.chalk)
    }

    /** The plain typed rectangle as a stock, to check what a cut left of it. */
    fun tapeStock(input: TapeInput): SquaredStock? = if (input.measured) wholeStock(input) else null

    /**
     * What a tape finds at the longest and widest, which on a photographed cloth is more than the planned rectangle. The
     * tape follows the cloth's own sides, so they are taken from the smallest rectangle around it, a little turned.
     */
    fun tapeSize(input: TapeInput): Pair<Um, Um>? {
        if (input.photo?.outline == null) return Um(input.length.toLong() * 1000) to Um(input.width.toLong() * 1000)
        val edge = wholeStock(input)?.cloth?.outlineInPlan()?.vertices ?: return null
        val (length, width) = (-MAX_TAPE_TURNS..MAX_TAPE_TURNS).map { turn ->
            val angle = Math.toRadians(turn * TAPE_TURN_DEG)
            val (c, s) = cos(angle) to sin(angle)
            fun span(at: (PointUm) -> Double) = edge.maxOf(at) - edge.minOf(at)
            span { it.x.value * c + it.y.value * s } to span { it.y.value * c - it.x.value * s }
        }.minBy { it.first * it.second }
        return Um(length.roundToLong()) to Um(width.roundToLong())
    }

    private val SIZE_MISSES = setOf(LiveDecision.SHORT, LiveDecision.NARROW, LiveDecision.AREA)
    private const val TAPE_TURN_DEG = 0.1
    private const val MAX_TAPE_TURNS = 50

    private fun wholeStock(input: TapeInput): SquaredStock? {
        val photo = input.photo ?: PhotoCloth(null, emptyList())
        val outline = photo.outline
        val boxes = (listOfNotNull(input.flaw) + input.remnant?.boxes.orEmpty()).map { it.area() }
        if (outline == null) {
            val zero = Um(0)
            val edges = PhotoArea(zero, zero, Um(input.length.toLong() * 1000), Um(input.width.toLong() * 1000)).known()
            val avoid = (photo.avoid + boxes).map { it.known() }
            val exact = MeasuredCloth(
                edges, emptyList(), emptyList(), VecUm(Um(1), zero), avoid,
            )
            return (squareCloth(exact) as? ClothSquaring.Squared)?.let { SquaredStock(it.cloth, guard, null) }
        }
        val plain = (squareCloth(outline.measured(photo.avoid)) as? ClothSquaring.Squared)?.cloth ?: return null
        val cloth = if (boxes.isEmpty()) {
            plain
        } else {
            // The tailor measured from the cloth's own edges, which lie up to this far outside the rectangle.
            val from = plain.planArea()
            val (alongSlant, acrossSlant) = plain.slant()
            val placed = boxes.map { box ->
                PhotoArea(
                    Um(from.left.value + plain.outer.x.value + box.left.value),
                    Um(from.top.value + plain.outer.y.value + box.top.value),
                    Um(from.left.value + box.right.value + alongSlant),
                    Um(from.top.value + box.bottom.value + acrossSlant),
                )
            }
            (squareCloth(outline.measured(photo.avoid + placed)) as? ClothSquaring.Squared)?.cloth ?: return null
        }
        val chalk = (chalkFrame(cloth) as? ChalkFraming.Ready)?.frame ?: return null
        return SquaredStock(cloth, Um(maxOf(guard.value, outline.guard.value)), chalk)
    }

    /**
     * A distance taken square to a slanted edge covers a little more along the grain. The slant is at most what the
     * edge gives up over its length, and 1/cos t - 1 is at most tan² t there.
     */
    private fun SquaredCloth.slant(): Pair<Long, Long> {
        fun extra(lost: Um, edge: Um, reach: Um) =
            ceil(reach.value * (lost.value.toDouble() / edge.value).pow(2)).toLong()
        return extra(givenUp.startX, inner.height, inner.width) to extra(givenUp.startY, inner.width, inner.height)
    }

    private fun FlawBox.area(): PhotoArea {
        val (x0, y0, x1, y1) = listOf(left, top, right, bottom).map { Um(it.toLong() * 1000) }
        return PhotoArea(x0, y0, x1, y1)
    }

    internal fun problem(input: TapeInput, shorter: Boolean): Problem? =
        if (!input.plainTape) null else input.order(shorter)?.let { planner.problem(cloth(input), it) }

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

    private fun cloth(input: TapeInput): PlanCloth {
        check(input.plainTape) { "A photographed or cut cloth is not its typed rectangle" }
        return PlanCloth.rectangle(
            Um(input.length.toLong() * 1000), Um(input.width.toLong() * 1000), guard,
            listOfNotNull(input.flaw?.buffered(input.length, input.width)),
        )
    }
}
