package com.onelastcut.app

import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Um
import kotlin.test.assertEquals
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
}
