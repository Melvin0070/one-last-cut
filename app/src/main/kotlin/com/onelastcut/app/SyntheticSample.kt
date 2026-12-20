package com.onelastcut.app

import com.onelastcut.core.drafting.TemplateDrafter
import com.onelastcut.core.model.AllowanceClass
import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.CurveMode
import com.onelastcut.core.model.DraftResult
import com.onelastcut.core.model.EdgeAllowances
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.LogEntry
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.OrderOptions
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.RunLog
import com.onelastcut.core.model.SearchBasis
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VariantId
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.model.VerdictKind
import com.onelastcut.core.planning.FoldInput
import com.onelastcut.core.planning.draftFoldHalf
import com.onelastcut.core.planning.draftFoldPair
import com.onelastcut.core.planning.planFlatFirstFold
import com.onelastcut.core.planning.unfoldFlatFoldPieces
import kotlin.coroutines.coroutineContext
import kotlin.time.Clock
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * One option board row: the bundled blouse drafted at [sleeveInches] on a SAMPLE cloth of [widthMm] x [heightMm].
 * [ordered] marks what the customer asked for. [remnant] is a deliberately small offcut that shows a proven refusal.
 */
internal enum class SyntheticFixture(
    val variantId: VariantId,
    val sleeveInches: Int,
    val widthMm: Int,
    val heightMm: Int,
    val ordered: Boolean,
    val remnant: Boolean,
) {
    ORDERED(VariantId("sample-sleeve-8in"), 8, 900, 1000, ordered = true, remnant = false),
    SLEEVE_6(VariantId("sample-sleeve-6in"), 6, 900, 1000, ordered = false, remnant = false),
    SLEEVE_5(VariantId("sample-sleeve-5in"), 5, 900, 1000, ordered = false, remnant = false),
    REMNANT(VariantId("sample-remnant-5in"), 5, 300, 500, ordered = false, remnant = true),
}

internal data class SyntheticResult(
    val fixture: SyntheticFixture,
    val verdict: Verdict,
    val millis: Long = 0,
    val preview: List<PolygonUm> = emptyList(),
) {
    val canRehearseApproval get() = verdict is Verdict.Fits && verdict.basis.proof == Proof.SAFE_LAYOUT
}

/**
 * The judge demo path. A labelled SAMPLE cloth and the architecture 05 §5.1 "M" blouse inputs (spec examples,
 * not a customer's measurements) go through the real bundled drafting template and the real flat planner.
 * Each row is solved independently so a slow row cannot hold up the board.
 */
internal object SyntheticSample {
    const val GUARD_MM = 10
    const val GAP_MM = 10
    private const val GRID_UM = 10_000L

    /** Per-row search budget. Rows run concurrently, so this bounds the board's wall time on a phone. */
    val DEFAULT_BUDGET = Budget(8_000, 1_000_000)

    private val drafter by lazy { TemplateDrafter.bundledPlainDartedBlouse() }

    suspend fun solve(
        log: RunLog,
        session: OrderId,
        budget: Budget = DEFAULT_BUDGET,
        clock: Clock = Clock.System,
    ): List<SyntheticResult> = coroutineScope {
        SyntheticFixture.entries.map { fixture ->
            async(Dispatchers.Default) { solveOne(fixture, budget) }
        }.awaitAll().also { results ->
            coroutineContext.ensureActive()
            // Recorded in board order after every row finishes, so the log never interleaves rows.
            for (result in results) log.record(entry(result, session, clock))
        }
    }

    private suspend fun solveOne(fixture: SyntheticFixture, budget: Budget): SyntheticResult {
        val started = TimeSource.Monotonic.markNow()
        val problem = withContext(Dispatchers.Default) { problem(fixture) }
        val verdict = when (problem) {
            null -> Verdict.Unresolved(emptyBasis(), "The bundled blouse could not be drafted for this sample")
            // Fold search is out of scope here; flat feasibility alone decides the row (decision 0009).
            else -> planFlatFirstFold(problem, setOf(FoldScheme.FLAT), Um(0), budget, Budget(0, 0)).flat
        }
        val preview = if (problem != null && verdict is Verdict.Fits && verdict.basis.proof == Proof.SAFE_LAYOUT) {
            withContext(Dispatchers.Default) { flatPreview(problem, verdict) }
        } else {
            emptyList()
        }
        return SyntheticResult(fixture, verdict, started.elapsedNow().inWholeMilliseconds, preview)
    }

    private fun flatPreview(problem: Problem, verdict: Verdict.Fits): List<PolygonUm> {
        val layout = verdict.layout
        if (layout.foldLines.isNotEmpty() || layout.stripDepth != null) return emptyList()
        // As in flat projection, pair partners retain their own cut rings and fold halves are unfolded.
        val flat = unfoldFlatFoldPieces(problem.copy(pieces = problem.pieces.map { it.copy(pairOf = null) }))
            as? FoldInput.Ready ?: return emptyList()
        val byId = flat.value.pieces.associateBy { it.id }
        if (layout.placements.map { it.pieceId }.toSet() != byId.keys) return emptyList()
        return layout.placements.map { placement ->
            if (placement.mirrored || placement.layers != 1) return emptyList()
            val piece = byId[placement.pieceId] ?: return emptyList()
            PolygonUm(
                piece.cutLine.vertices.map { point ->
                    val x = point.x.value
                    val y = point.y.value
                    val (rx, ry) = when (placement.turn) {
                        Turn.DEG_0 -> x to y
                        Turn.DEG_90 -> -y to x
                        Turn.DEG_180 -> -x to -y
                        Turn.DEG_270 -> y to -x
                    }
                    PointUm(Um(rx + placement.at.x.value), Um(ry + placement.at.y.value))
                },
            )
        }
    }

    fun order(fixture: SyntheticFixture): Order = Order(
        "blouse.plain_darted",
        mapOf(
            "B" to 36.0, "W" to 30.0, "SH" to 14.0, "BL" to 14.0,
            "SL" to fixture.sleeveInches.toDouble(), "SG" to 11.0, "FND" to 7.0, "BND" to 5.5,
        ).mapValues { inch(it.value) },
        OrderOptions(
            inch(fixture.sleeveInches.toDouble()), emptyList(), emptySet(), emptySet(),
            setOf(FoldScheme.LENGTHWISE), false, CurveMode.ENVELOPE, emptySet(), emptyList(),
        ),
        EdgeAllowances(
            mapOf(
                AllowanceClass.SIDE to inch(1.5), AllowanceClass.HEM to inch(1.5),
                AllowanceClass.SHOULDER to inch(0.5), AllowanceClass.ARMHOLE to inch(0.5),
                AllowanceClass.NECK to inch(0.25),
            ),
        ),
        emptySet(),
    )

    /** Null when drafting or fold preparation refuses; the caller shows that as not decided, never as a fit. */
    fun problem(fixture: SyntheticFixture): Problem? {
        val drafted = drafter.draft(order(fixture)) as? DraftResult.Drafted ?: return null
        val pieces = drafted.pieces.associateBy { it.id.value }
        val turns = setOf(Turn.DEG_0, Turn.DEG_180)
        val halves = listOf("front", "back").map { id ->
            val piece = pieces[id] ?: return null
            (draftFoldHalf(piece, emptyList(), turns, emptyList()) as? FoldInput.Ready)?.value ?: return null
        }
        val sleeve = pieces["sleeve"] ?: return null
        val twin = pieces["sleeve_r"] ?: return null
        val sleeves = (draftFoldPair(twin, sleeve, turns, turns, emptyList(), emptyList()) as? FoldInput.Ready)
            ?.value ?: return null
        return Problem(
            cloth = rectangle(fixture.widthMm, fixture.heightMm),
            holes = emptyList(),
            edgeGuard = List(4) { Um(GUARD_MM * 1_000L) },
            flaws = emptyList(),
            bands = emptyList(),
            repeat = PrintRepeat.None,
            pieces = halves + sleeves,
            pieceGap = Um(GAP_MM * 1_000L),
            grid = Um(GRID_UM),
            links = emptyList(),
        )
    }

    private fun entry(result: SyntheticResult, session: OrderId, clock: Clock) = LogEntry.Solve(
        time = clock.now(),
        orderId = session,
        captureId = null,
        variantId = result.fixture.variantId,
        solverVersion = "planFlatFirstFold + BoundedGridCascade (unversioned)",
        basis = result.verdict.basis,
        scheme = FoldScheme.FLAT,
        threads = 1,
        verdict = when (result.verdict) {
            is Verdict.Fits -> VerdictKind.FITS
            is Verdict.FitsWithJoin -> VerdictKind.UNRESOLVED
            is Verdict.Tight -> VerdictKind.TIGHT
            is Verdict.NoFit -> VerdictKind.NO_FIT
            is Verdict.Unresolved -> VerdictKind.UNRESOLVED
        },
        minClearance = (result.verdict as? Verdict.Fits)?.minClearance,
        join = null,
        cancelled = false,
    )

    private fun emptyBasis() = SearchBasis(Um(GRID_UM), emptySet(), Um(0), Um(0), Proof.INCOMPLETE, 0, 0, 0)

    private fun inch(value: Double) = Mm(value * 25.4)

    private fun rectangle(widthMm: Int, heightMm: Int) = PolygonUm(
        listOf(0 to 0, widthMm to 0, widthMm to heightMm, 0 to heightMm).map { (x, y) ->
            PointUm(Um(x * 1_000L), Um(y * 1_000L))
        },
    )
}
