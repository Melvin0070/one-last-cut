package com.onelastcut.app

import com.onelastcut.core.model.Budget
import com.onelastcut.core.planning.AdviceBudget
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Test

class LiveHintsTest {
    private val refused = TapeInput("720", "1200", sampleSizeM + (OrderField.SLEEVE_LENGTH to "24"))

    // Long limits: these tests check answers, not speed, on a shared machine.
    private val patient = AdviceBudget(240_000, Budget(120_000, 2_000_000))

    @Test
    fun `an offered sleeve and length each give a fit when entered in the order`() = runBlocking<Unit> {
        val hints = LivePlanning.hints(refused, false, patient).toList()
        val sleeve = assertIs<LiveHint.Sleeve>(hints[0])
        val offered = refused.copy(alternate = sleeve.inches)
        val (long, short) = LivePlanning.solve(offered)
        assertEquals(LiveDecision.AREA, long.decision)
        assertNotNull(LivePlanning.replay(offered, short))

        val length = assertIs<LiveHint.Length>(hints[1])
        val bought = refused.copy(length = length.mm.toString())
        assertNotNull(LivePlanning.solve(bought).single().fit)
        val less = LivePlanning.solve(refused.copy(length = (length.mm - 10).toString())).single()
        if (length.shorterFails) assertEquals(LiveDecision.NO_FIT, less.decision)
    }

    @Test
    fun `a verified option on the board is offered even when the search has no time`() = runBlocking<Unit> {
        val input = refused.copy(alternate = "6")
        val board = LivePlanning.solve(input)
        assertNotNull(LivePlanning.replay(input, board.last()))
        val spent = AdviceBudget(0, Budget(1, 1))
        val hints = LivePlanning.hints(input, false, spent, board).toList()
        assertEquals(LiveHint.Sleeve(board.last().sleeve, false), hints.first())
        assertEquals(LiveHint.SleeveUndecided, LivePlanning.hints(input, false, spent).first())

        val smaller = input.copy(length = "500")
        assertEquals(LiveHint.SleeveUndecided, LivePlanning.hints(smaller, false, spent, board).first())
    }

    @Test
    fun `cloth too narrow for one piece names it and offers no sleeve or length`() = runBlocking<Unit> {
        val hints = LivePlanning.hints(refused.copy(width = "300"), false, patient).toList()
        assertIs<LiveHint.NoSleeve>(hints[0])
        assertEquals(LiveHint.NoLength(5_000), hints[1])
        assertEquals(1, assertIs<LiveHint.Clash>(hints[2]).pieces.size)
    }

    @Test
    fun `the first answer can be taken without waiting for the rest`() = runBlocking<Unit> {
        assertIs<LiveHint.Sleeve>(LivePlanning.hints(refused, false, patient).first())
        assertTrue(LivePlanning.hints(refused.copy(width = "0"), false, patient).toList().isEmpty())
    }
}
