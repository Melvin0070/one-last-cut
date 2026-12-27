package com.onelastcut.core.planning

import com.onelastcut.core.drafting.TemplateDrafter
import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.LayoutSolver
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.SearchBasis
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking

class OrderAdviceTest {
    private val planner = OrderPlanner(TemplateDrafter.bundledPlainDartedBlouse(), studioSettings)
    private val patient = AdviceBudget(240_000, Budget(120_000, 2_000_000))

    private suspend fun verdict(cloth: PlanCloth, sleeve: Double) =
        assertIs<PlanOutcome.Decided>(planner.plan(cloth, sizeM(sleeve)).last().options.single().outcome).verdict

    @Test
    fun `shortest length fits and one step less does not`() = runBlocking<Unit> {
        val advice = assertIs<YardageAdvice.Shortest>(
            planner.shortestLengthThatFits(cloth(600, 1_120), sizeM(), budget = patient),
        )
        val length = advice.length.value / 1_000
        assertEquals(0, length % 10)
        assertIs<Verdict.Fits>(verdict(cloth(length, 1_120), 8.0))
        val less = verdict(cloth(length - 10, 1_120), 8.0)
        assertTrue(less is Verdict.NoFit || less is Verdict.Tight, less.toString())
        assertEquals(less.provesNoFit(), advice.shorterRuledOut)
    }

    @Test
    fun `cloth too narrow for one piece fits at no length`() = runBlocking<Unit> {
        assertIs<YardageAdvice.NoneUpTo>(planner.shortestLengthThatFits(cloth(600, 300), sizeM(), budget = patient))
    }

    @Test
    fun `the longest shorter sleeve fits and the next step up does not`() = runBlocking<Unit> {
        val stock = cloth(720, 1_200)
        val advice = planner.longestSleeveThatFits(stock, sizeM(24.0), budget = patient).let {
            assertIs<SleeveAdvice.Fits>(it, it.toString())
        }
        val inches = advice.order.options.sleeveLength.value / 25.4
        assertEquals(0.0, inches * 2 % 1, 1e-9)
        assertNotNull(replayFit(assertNotNull(planner.problem(stock, advice.order)), advice.fit))
        val longer = verdict(stock, inches + 0.5)
        assertTrue(longer is Verdict.NoFit || longer is Verdict.Tight, longer.toString())
        assertEquals(longer.provesNoFit(), advice.nextStepRuledOut)
    }

    @Test
    fun `no sleeve is offered when the bodice itself cannot fit`() = runBlocking<Unit> {
        val advice = planner.longestSleeveThatFits(cloth(1_800, 300), sizeM(), budget = patient)
        assertIs<SleeveAdvice.EvenShortestMisses>(advice)
    }

    @Test
    fun `a spent budget is unresolved and never a proof`() = runBlocking<Unit> {
        val spent = AdviceBudget(0, Budget(1, 1))
        assertIs<SleeveAdvice.Unresolved>(planner.longestSleeveThatFits(cloth(720, 1_200), sizeM(24.0), budget = spent))
        assertIs<YardageAdvice.Unresolved>(planner.shortestLengthThatFits(cloth(600, 1_120), sizeM(), budget = spent))
        assertNull(planner.conflictingPieces(cloth(950, 800), sizeM(), spent))
    }

    @Test
    fun `a proven miss names the pieces that clash and nothing is named without a proof`() = runBlocking<Unit> {
        val single = planner.conflictingPieces(cloth(1_800, 300), sizeM(), patient)
        assertIs<ShortfallDetection.SinglePiece>(single)
        val clash = planner.conflictingPieces(cloth(500, 700), sizeM(), patient)
        val pieces = assertIs<ShortfallDetection.IrreducibleConflict>(clash).pieces
        assertTrue(pieces.size in 2..4, pieces.toString())
        assertTrue(PieceId("front") in pieces || PieceId("back") in pieces)
        assertNull(planner.conflictingPieces(cloth(1_800, 1_300), sizeM(), patient))
    }

    private val stock = cloth(720, 1_200)
    private val spent = AdviceBudget(0, Budget(1, 1))

    private suspend fun known(sleeve: Double, on: PlanCloth = stock) =
        KnownSleeve(sizeM(sleeve).options.sleeveLength, assertIs<Verdict.Fits>(verdict(on, sleeve)))

    private fun SleeveAdvice.inches() =
        assertIs<SleeveAdvice.Fits>(this, toString()).order.options.sleeveLength.value / 25.4

    @Test
    fun `a verified shorter sleeve is offered even when no time is left`() = runBlocking<Unit> {
        val fits = listOf(known(5.5), known(6.0), known(5.0))
        val advice = planner.longestSleeveThatFits(stock, sizeM(24.0), budget = spent, known = fits)
        assertEquals(6.0, advice.inches(), 1e-9)
        assertEquals(false, assertIs<SleeveAdvice.Fits>(advice).nextStepRuledOut)
        assertNotNull(replayFit(assertNotNull(planner.problem(stock, advice.order)), advice.fit))
    }

    @Test
    fun `a supplied sleeve that fails the exact check or is not shorter is ignored`() = runBlocking<Unit> {
        val six = known(6.0)
        val roomy = known(8.0, cloth(1_800, 1_300))
        val refused = listOf(
            sizeM(24.0) to six.copy(length = sizeM(23.0).options.sleeveLength),
            sizeM(24.0) to roomy,
            sizeM(6.0) to six,
        )
        for ((order, claim) in refused) {
            assertIs<SleeveAdvice.Unresolved>(
                planner.longestSleeveThatFits(stock, order, budget = spent, known = listOf(claim)),
            )
        }
    }

    @Test
    fun `the search improves on a verified sleeve`() = runBlocking<Unit> {
        val seeded = planner.longestSleeveThatFits(stock, sizeM(24.0), budget = patient, known = listOf(known(5.0)))
        assertTrue(seeded.inches() > 5.0, seeded.toString())
    }

    @Test
    fun `an undecided length does not hide a shorter one that fits`() = runBlocking<Unit> {
        val undecided = object : LayoutSolver {
            override suspend fun decide(problem: Problem, budget: Budget) = Verdict.Unresolved(
                SearchBasis(problem.grid, setOf(Turn.DEG_0), Um(10_000), problem.pieceGap, Proof.INCOMPLETE, 0, 0, 0),
                "Slow device",
            )
        }
        val slow =
            OrderPlanner(TemplateDrafter.bundledPlainDartedBlouse(), studioSettings, FlatDecision(undecided, null))
        val advice = slow.longestSleeveThatFits(stock, sizeM(24.0), budget = patient)
        assertTrue(advice.inches() > 0)
        assertEquals(false, assertIs<SleeveAdvice.Fits>(advice).nextStepRuledOut)
        assertIs<SleeveAdvice.Unresolved>(slow.longestSleeveThatFits(cloth(650, 1_200), sizeM(24.0), budget = patient))
    }
}
