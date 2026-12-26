package com.onelastcut.app

import com.onelastcut.core.drafting.TemplateDrafter
import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.DraftResult
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.solver.BitLayoutSolver
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test

class LivePlanningTest {
    private val input = TapeInput("1800", "1300", sampleSizeM, "6")

    @Test
    fun `real measurements produce four whole pieces and replay rejects a shifted placement`() = runBlocking<Unit> {
        val options = LivePlanning.solve(input)
        assertEquals(2, options.size)
        for (option in options) {
            val fit = assertNotNull(option.fit, option.message)
            val shapes = assertNotNull(LivePlanning.replay(input, option))
            assertEquals(setOf("front", "back", "sleeve", "sleeve_r"), shapes.map { it.id }.toSet())
            assertTrue(shapes.all { it.outline.vertices.size >= 3 })
            val poses = fit.layout.placements.toMutableList()
            poses[0] = poses[0].copy(at = PointUm(Um(0), Um(0)))
            val moved = fit.copy(layout = fit.layout.copy(placements = poses))
            assertNull(LivePlanning.replay(input, option.copy(fit = moved)))
            assertNull(LivePlanning.replay(input.copy(length = "20"), option))
        }
    }

    @Test
    fun `invalid input never creates an approvable option`() = runBlocking<Unit> {
        assertTrue(LivePlanning.solve(input.copy(width = "0")).isEmpty())
        assertTrue(LivePlanning.solve(input.copy(values = emptyMap())).isEmpty())
        assertTrue(LivePlanning.solve(input.copy(alternate = "9")).isEmpty())
    }

    /** The stain at the left end leaves room for the two sleeves only with their hems towards it. */
    private fun stained(length: String, width: String, blouse: String, flaw: FlawBox) = TapeInput(
        length, width,
        sampleSizeM + mapOf(
            OrderField.BLOUSE_LENGTH to blouse, OrderField.SLEEVE_LENGTH to "24", OrderField.SLEEVE_ROUND to "8",
            OrderField.BACK_NECK to "5",
        ),
        flaw = flaw,
    )

    private suspend fun withSleevesUnturned(input: TapeInput): Verdict {
        val problem = assertNotNull(LivePlanning.problem(input, false))
        val unturned = problem.copy(
            pieces = problem.pieces.map {
                if (it.pairOf == null) it else it.copy(turns = setOf(Turn.DEG_0), pairOf = null)
            },
        )
        return BitLayoutSolver().decide(unturned, Budget(60_000, 2_000_000))
    }

    private suspend fun assertTurnedFit(input: TapeInput) {
        val option = LivePlanning.solve(input).single()
        assertEquals(LiveDecision.GRID, option.decision)
        val turns = assertNotNull(option.fit).layout.placements.associate { it.pieceId.value to it.turn }
        assertEquals(Turn.DEG_180, turns["sleeve"])
        assertEquals(Turn.DEG_180, turns["sleeve_r"])
        assertNotNull(LivePlanning.replay(input, option))
    }

    @Test
    fun `sleeves that fit only when turned half round are a verified fit and never no fit`() = runBlocking<Unit> {
        val input = stained("1180", "1100", "13", FlawBox("0", "260", "410", "660"))
        // Without this proof the cloth would not show that the sleeve turn matters.
        assertIs<Verdict.NoFit>(withSleevesUnturned(input))
        assertTurnedFit(input)
    }

    @Test
    fun `a cloth that is too tight only for unturned sleeves is a verified fit and never too tight`() =
        runBlocking<Unit> {
            val input = stained("1240", "1110", "14", FlawBox("0", "290", "410", "680"))
            assertIs<Verdict.Tight>(withSleevesUnturned(input))
            assertTurnedFit(input)
        }

    @Test
    fun `no fit is reported only after searching every turn the template allows for every piece`() = runBlocking<Unit> {
        val small = TapeInput("950", "800", sampleSizeM)
        assertEquals(LiveDecision.NO_FIT, LivePlanning.solve(small).single().decision)

        val order = assertNotNull(small.order(false))
        val draft = assertIs<DraftResult.Drafted>(TemplateDrafter.bundledPlainDartedBlouse().draft(order))
        val problem = assertNotNull(LivePlanning.problem(small, false))
        assertEquals(
            draft.pieces.associate { it.id to it.turns },
            problem.pieces.associate { it.id to it.turns },
        )
        // The only rule left between turns is the drafted one: the two sleeves share theirs.
        val pairs = problem.pieces.filter { it.pairOf != null }.associate { it.id.value to it.pairOf?.value }
        assertEquals(mapOf("sleeve" to "sleeve_r", "sleeve_r" to "sleeve"), pairs)
        assertTrue(problem.links.isEmpty())
    }

    @Test
    fun `replay rejects a pair of sleeves on different turns`() = runBlocking<Unit> {
        // Plenty of cloth, so turning one sleeve on the spot breaks nothing but the pair rule.
        val roomy = TapeInput("5000", "5000", sampleSizeM)
        val option = LivePlanning.solve(roomy).single()
        val fit = assertNotNull(option.fit)
        fun moved(turned: Set<String>) = option.copy(
            fit = fit.copy(
                layout = fit.layout.copy(
                    placements = fit.layout.placements.map {
                        when (it.pieceId.value) {
                            in turned -> it.copy(turn = Turn.DEG_180, at = far(it.pieceId.value))
                            else -> it
                        }
                    },
                ),
            ),
        )
        assertNotNull(LivePlanning.replay(roomy, moved(setOf("sleeve", "sleeve_r"))))
        assertNull(LivePlanning.replay(roomy, moved(setOf("sleeve"))))
    }

    private fun far(piece: String) = PointUm(Um(4_000_000), Um(if (piece == "sleeve") 3_000_000 else 4_000_000))
}
