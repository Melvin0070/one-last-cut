package com.onelastcut.core.planning

import com.onelastcut.core.drafting.TemplateDrafter
import com.onelastcut.core.drafting.TemplateLoadResult
import com.onelastcut.core.drafting.TemplateLoader
import com.onelastcut.core.model.AllowanceClass
import com.onelastcut.core.model.BorderChoice
import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.CurveMode
import com.onelastcut.core.model.DraftResult
import com.onelastcut.core.model.EdgeAllowances
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.JoinId
import com.onelastcut.core.model.Layout
import com.onelastcut.core.model.LayoutSolver
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.SearchBasis
import com.onelastcut.core.model.Shortfall
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.solver.ApprovedUnderarmPiecing
import com.onelastcut.core.solver.BitLayoutSolver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class OrderPlannerTest {
    private val blouse = TemplateDrafter.bundledPlainDartedBlouse()
    private val planner = OrderPlanner(blouse, studioSettings)

    private fun with(search: LayoutSolver, settings: PlanSettings = studioSettings) =
        OrderPlanner(blouse, settings, FlatDecision(search, null))

    private fun answering(answer: (Problem) -> Verdict) = object : LayoutSolver {
        override suspend fun decide(problem: Problem, budget: Budget) = answer(problem)
    }

    private fun basis(proof: Proof) =
        SearchBasis(studioSettings.grid, setOf(Turn.DEG_0), studioGuard, studioSettings.pieceGap, proof, 0, 0, 0)

    private suspend fun OrderPlanner.only(cloth: PlanCloth, order: Order = sizeM()) =
        assertIs<PlanOutcome.Decided>(plan(cloth, order).last().options.first().outcome)

    @Test
    fun `every option starts pending and settles to a fit that replays on its own problem`() = runBlocking<Unit> {
        val stock = cloth(1_800, 1_300)
        val plans = planner.plan(stock, sizeM(others = listOf(6.0))).toList()
        assertEquals(3, plans.size)
        assertTrue(plans.first().options.all { it.outcome == PlanOutcome.Pending && !it.joined })
        assertEquals(1, plans[1].options.count { it.outcome == PlanOutcome.Pending })
        assertEquals(listOf(inches(8.0), inches(6.0)), plans.last().options.map { it.order.options.sleeveLength })
        for (option in plans.last().options) {
            val decided = assertIs<PlanOutcome.Decided>(option.outcome)
            assertEquals(PlanRoute.ROWS, decided.route)
            assertEquals(planner.problem(stock, option.order), decided.problem)
            val fit = assertIs<Verdict.Fits>(decided.verdict)
            val placed = assertNotNull(replayFit(decided.problem, fit))
            assertEquals(setOf("front", "back", "sleeve", "sleeve_r"), placed.map { it.id.value }.toSet())
        }
    }

    @Test
    fun `each piece keeps every turn its template allows and sleeves stay a pair`() {
        val order = sizeM()
        val draft = assertIs<DraftResult.Drafted>(blouse.draft(order))
        val problem = assertNotNull(planner.problem(cloth(950, 800), order))
        assertEquals(draft.pieces.associate { it.id to it.turns }, problem.pieces.associate { it.id to it.turns })
        val pairs = problem.pieces.filter { it.pairOf != null }.associate { it.id.value to it.pairOf?.value }
        assertEquals(mapOf("sleeve" to "sleeve_r", "sleeve_r" to "sleeve"), pairs)
    }

    // The stain at the left end leaves room for the two sleeves only with their hems towards it.
    private val turnedOnly = sizeM(24.0, changes = mapOf("BL" to 13.0, "SG" to 8.0, "BND" to 5.0))
    private val stained = cloth(1_180, 1_100, mmBox(0, 400, 270, 670))

    @Test
    fun `a layout that needs both sleeves turned is found and one way cloth proves it needs them`() =
        runBlocking<Unit> {
            val turned = planner.only(stained, turnedOnly)
            assertEquals(PlanRoute.GRID, turned.route)
            val poses = assertIs<Verdict.Fits>(turned.verdict).layout.placements.associate {
                it.pieceId.value to it.turn
            }
            assertEquals(Turn.DEG_180, poses["sleeve"])
            assertEquals(Turn.DEG_180, poses["sleeve_r"])

            val oneWay = planner.only(stained.copy(oneWay = true), turnedOnly)
            assertEquals(setOf(Turn.DEG_0), oneWay.verdict.basis.turns)
            assertTrue(oneWay.verdict.provesNoFit(), oneWay.verdict.toString())
        }

    @Test
    fun `size alone refuses with the measure that is short`() = runBlocking<Unit> {
        val narrow = planner.only(cloth(1_800, 100))
        assertEquals(PlanRoute.SIZE, narrow.route)
        assertTrue(narrow.verdict.provesNoFit())
        val wide = assertIs<Shortfall.PieceTooLarge>(assertIs<Verdict.NoFit>(narrow.verdict).diagnostics.single())
        assertTrue(wide.needs.height.value > wide.largestClear.height.value)
        assertEquals(Um(80_000), wide.largestClear.height)

        val short = assertIs<Verdict.NoFit>(planner.only(cloth(100, 1_300)).verdict)
        val long = assertIs<Shortfall.PieceTooLarge>(short.diagnostics.single())
        assertTrue(long.needs.width.value > long.largestClear.width.value)

        val area = assertIs<Verdict.NoFit>(planner.only(cloth(500, 1_120)).verdict)
        assertTrue(assertIs<Shortfall.Area>(area.diagnostics.single()).shortLength.value > 0)
    }

    @Test
    fun `an unfinished failed or unproven search is never no fit`() = runBlocking<Unit> {
        // Only a finished search can settle this cloth: size, rows and a node or two cannot.
        val hard = cloth(950, 800)
        val cases = mapOf(
            "nodes" to with(BitLayoutSolver(), studioSettings.copy(perOption = Budget(120_000, 1))),
            "time" to with(BitLayoutSolver(), studioSettings.copy(perOption = Budget(1, 200_000))),
            "board" to with(BitLayoutSolver(), studioSettings.copy(boardMillis = 0)),
            "crash" to with(answering { throw IllegalStateException("boom") }),
            "grid proof" to with(answering { Verdict.NoFit(basis(Proof.NONE_ON_GRID), emptyList()) }),
            "no proof" to with(answering { Verdict.Tight(basis(Proof.INCOMPLETE), emptyList()) }),
            "bad witness" to with(
                answering {
                    val nowhere = Layout(emptyList(), emptyList(), null)
                    Verdict.Fits(nowhere, FoldScheme.FLAT, Um(0), null, basis(Proof.SAFE_LAYOUT))
                },
            ),
        )
        for ((name, broken) in cases) {
            val verdict = broken.only(hard).verdict
            assertEquals(Proof.INCOMPLETE, assertIs<Verdict.Unresolved>(verdict, name).basis.proof, name)
        }
        assertTrue(planner.only(hard).verdict.provesNoFit())
    }

    @Test
    fun `orders this planner cannot represent are not planned and say nothing about the cloth`() = runBlocking<Unit> {
        val order = sizeM()
        val options = order.options
        val cases = listOf(
            order.copy(options = options.copy(foldSchemes = setOf(FoldScheme.FLAT, FoldScheme.LENGTHWISE))),
            order.copy(options = options.copy(boxMode = true)),
            order.copy(options = options.copy(curveMode = CurveMode.ENVELOPE)),
            order.copy(options = options.copy(borderEdges = setOf(BorderChoice("sleeve_hem")))),
            order.copy(done = setOf(PieceId("front"))),
            order.copy(templateId = "unknown"),
            order.copy(measurements = order.measurements - "B"),
        )
        for (case in cases) {
            val outcome = planner.plan(cloth(1_800, 1_300), case).last().options.single().outcome
            assertIs<PlanOutcome.NotPlanned>(outcome, case.toString())
            assertNull(planner.problem(cloth(1_800, 1_300), case))
        }
    }

    @Test
    fun `cancelling the collector stops the search`() = runBlocking<Unit> {
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val slow = with(
            object : LayoutSolver {
                override suspend fun decide(problem: Problem, budget: Budget): Verdict = try {
                    started.complete(Unit)
                    awaitCancellation()
                } finally {
                    stopped.complete(Unit)
                }
            },
        )
        val job = launch { slow.plan(cloth(950, 800), sizeM()).collect {} }
        withTimeout(10_000) {
            started.await()
            job.cancelAndJoin()
            stopped.await()
        }
    }

    private fun panel(): Pair<OrderPlanner, JoinCandidates> {
        val source = """
            {
              "template": "panel", "version": 1, "units": "inch",
              "measurements": {"SL": {"label": "sleeve_length", "range": [2, 8], "step": 0.5, "required": true}},
              "pieces": {"back": {"name": "back", "grain": "warp", "turns": [0, 180],
                "points": {"a": [0, 0], "b": [4, 0], "c": [4, "SL"], "d": [0, "SL"]},
                "edges": [
                  {"id": "top", "from": "a", "to": "b", "class": "HEM", "shape": "line"},
                  {"id": "side_r", "from": "b", "to": "c", "class": "SIDE", "shape": "line"},
                  {"id": "bottom", "from": "c", "to": "d", "class": "HEM", "shape": "line"},
                  {"id": "side_l", "from": "d", "to": "a", "class": "SIDE", "shape": "line"}
                ]}},
              "variants": {"sleeve_length": "from_order", "fold_schemes": ["flat"]}
            }
        """.trimIndent()
        val drafter = TemplateDrafter(assertIs<TemplateLoadResult.Loaded>(TemplateLoader.load(source)).template)
        val parent = assertIs<DraftResult.Drafted>(drafter.draft(panelOrder)).pieces.single()
        val piecing = ApprovedUnderarmPiecing(
            parent, "side_l", Um(10_000), Um(20_000), Um(5_000), PieceId("strip"), PieceId("main"),
        )
        return OrderPlanner(drafter, PlanSettings(Um(5_000), Um(3_000))) to JoinCandidates(underarm = piecing)
    }

    private val underarm = JoinId("underarm_piecing")

    // The drafter bevels a corner between two allowances, and the join solver takes only four-cornered cut lines.
    private val panelOrder = sizeM(4.0).let {
        it.copy(
            templateId = "panel", measurements = emptyMap(),
            allowances = EdgeAllowances(mapOf(AllowanceClass.SIDE to inches(1.5), AllowanceClass.HEM to inches(0.0))),
        )
    }

    @Test
    fun `an approved join is its own option and only after the plain order is proven not to fit`() = runBlocking<Unit> {
        val (panels, joins) = panel()
        val allowed = panelOrder.copy(options = panelOrder.options.copy(allowedJoins = setOf(underarm)))
        // The 177.8 mm panel needs 197.8 mm of width. The pieces it splits into need 174.7 mm.
        val (plain, joined) = panels.plan(cloth(500, 180), allowed, joins).last().options
        assertTrue(assertIs<PlanOutcome.Decided>(plain.outcome).verdict.provesNoFit())
        assertTrue(joined.joined)
        val decided = assertIs<PlanOutcome.Decided>(joined.outcome)
        assertEquals(PlanRoute.JOIN, decided.route)
        val fit = assertIs<Verdict.FitsWithJoin>(decided.verdict, decided.verdict.toString())
        assertEquals(underarm, fit.join.join)

        assertEquals(1, panels.plan(cloth(500, 260), allowed, joins).last().options.size)

        val refused = panels.plan(cloth(500, 180), panelOrder, joins).last().options.last()
        assertIs<Verdict.Unresolved>(assertIs<PlanOutcome.Decided>(refused.outcome).verdict)
    }
}
