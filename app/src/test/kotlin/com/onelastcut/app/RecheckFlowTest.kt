package com.onelastcut.app

import com.onelastcut.core.model.CaptureMode
import com.onelastcut.core.model.ClothReader
import com.onelastcut.core.model.Flaw
import com.onelastcut.core.model.FlawId
import com.onelastcut.core.model.FlawSource
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.OptionBoard
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.Polygon
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.ReadHints
import com.onelastcut.core.model.RectifiedPlan
import com.onelastcut.core.model.Refused
import com.onelastcut.core.model.SpokenText
import com.onelastcut.core.model.StaleResult
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.model.fakes.Canned
import com.onelastcut.core.model.fakes.FakeClothReader
import com.onelastcut.core.model.fakes.FakeCutVerifier
import com.onelastcut.core.model.fakes.FakeOptionPlanner
import com.onelastcut.core.model.fakes.FakeReadSession
import com.onelastcut.core.model.fakes.FakeRectifier
import com.onelastcut.core.model.fakes.FakeStalePlanCheck
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class RecheckFlowTest {
    private val filesDir = createTempDirectory().toFile()

    @AfterTest
    fun deleteFiles() {
        filesDir.deleteRecursively()
    }

    private val chosen = Canned.board.variants.first { it.verdict is Verdict.Fits && it.variant.join == null }
    private val fit = chosen.verdict as Verdict.Fits
    private val plan = CuttingPlan(Canned.cloth, Canned.order, chosen.variant.id, fit.layout, emptySet())

    private fun flow(
        stale: StaleResult = StaleResult.Same(0.8),
        board: OptionBoard = Canned.board,
        rectifier: FakeRectifier = FakeRectifier(),
        readers: Map<CaptureMode, ClothReader> = CaptureMode.entries.associateWith(::FakeClothReader),
    ) = RecheckFlow(
        AppGraph(
            // The canned cloth and layout are fixtures with no cut lines, so the cut is canned too.
            filesDir, rectifier = rectifier, staleCheck = FakeStalePlanCheck(stale), cutVerifier = FakeCutVerifier(),
            planner = FakeOptionPlanner(board), readers = readers,
        ),
    )

    @Test
    fun `unchanged cloth keeps the plan and names the next piece without re-running the board`() = runTest {
        val run = flow().recheck(Canned.still, plan)
        val outcome = assertIs<RecheckOutcome.StillFits>(run.outcome)
        assertEquals(setOf(fit.layout.placements.first().pieceId), outcome.done)
        assertEquals(fit.layout.placements[1].pieceId, outcome.next)
        assertFalse(run.reran)
    }

    @Test
    fun `changed cloth re-runs the board from the photo inside the budget`() = runTest {
        val run = flow(stale = StaleResult.Changed(4.0, PointMm(Mm(10.0), Mm(10.0)))).recheck(Canned.still, plan)
        assertTrue(run.reran)
        assertTrue(run.withinBudget, "took ${run.elapsed}")
        assertTrue(run.outcome !is RecheckOutcome.CutNotFound)
    }

    @Test
    fun `a new flaw on the after-cut photo re-runs the board`() = runTest {
        val flaw = Flaw(FlawId("new-stain"), Polygon(Canned.cloth.outline.vertices), null, FlawSource.TAILOR)
        val reader = object : ClothReader {
            override suspend fun open(plan: RectifiedPlan, hints: ReadHints) =
                FakeReadSession(Canned.clothAfterCut.copy(flaws = Canned.clothAfterCut.flaws + flaw))
        }
        val run = flow(readers = CaptureMode.entries.associateWith { reader }).recheck(Canned.still, plan)
        assertTrue(run.reran)
    }

    @Test
    fun `a moved layout for the same option asks to continue with new steps`() = runTest {
        val moved = fit.copy(
            layout = fit.layout.copy(
                placements = fit.layout.placements.map {
                    it.copy(at = it.at.copy(x = com.onelastcut.core.model.Um(it.at.x.value + 1_000)))
                },
            ),
        )
        val board = Canned.board.copy(
            variants = Canned.board.variants.map { if (it == chosen) it.copy(verdict = moved) else it },
        )
        val run = flow(stale = changed, board = board).recheck(Canned.still, plan)
        assertIs<RecheckOutcome.PiecesMoved>(run.outcome)
    }

    @Test
    fun `losing the chosen option locks marking until the customer approves again`() = runTest {
        val unresolved = Verdict.Unresolved(fit.basis.copy(proof = Proof.INCOMPLETE), "timeout")
        val other = chosen.copy(variant = chosen.variant.copy(id = com.onelastcut.core.model.VariantId("other")))
        val board = Canned.board.copy(variants = listOf(chosen.copy(verdict = unresolved), other))
        assertIs<RecheckOutcome.PlanMustChange>(outcomeAfterChange(board))
    }

    @Test
    fun `nothing fits only when every variant is a proven no fit`() = runTest {
        val proven = Verdict.NoFit(fit.basis.copy(proof = Proof.NONE_ANYWHERE), emptyList())
        val onGrid = Verdict.Tight(fit.basis.copy(proof = Proof.NONE_ON_GRID), emptyList())
        val allProven = Canned.board.copy(variants = listOf(chosen.copy(verdict = proven)))
        val oneTight = Canned.board.copy(
            variants = listOf(chosen.copy(verdict = proven), chosen.copy(verdict = onGrid)),
        )
        assertIs<RecheckOutcome.NothingFits>(outcomeAfterChange(allProven))
        assertIs<RecheckOutcome.NotDecided>(outcomeAfterChange(oneTight))
    }

    @Test
    fun `a refused photo or no new cut asks for the photo again`() = runTest {
        val refused = Refused(SpokenText("refusal.markers"), SpokenText("action.retake"))
        assertIs<RecheckOutcome.CutNotFound>(refusedOutcome(refused))
        val alreadyCut = plan.copy(done = setOf(fit.layout.placements.first().pieceId))
        assertIs<RecheckOutcome.CutNotFound>(flow().recheck(Canned.still, alreadyCut).outcome)
    }

    @Test
    fun `the last piece cut finishes the order`() = runTest {
        val lastOnly = plan.copy(layout = fit.layout.copy(placements = fit.layout.placements.take(1)))
        assertIs<RecheckOutcome.AllCut>(flow().recheck(Canned.still, lastOnly).outcome)
    }

    private suspend fun outcomeAfterChange(board: OptionBoard) =
        flow(stale = changed, board = board).recheck(Canned.still, plan).outcome

    private suspend fun refusedOutcome(refused: Refused) =
        flow(rectifier = FakeRectifier(refused)).recheck(Canned.still, plan).outcome

    private val changed = StaleResult.Changed(4.0, PointMm(Mm(10.0), Mm(10.0)))
}
