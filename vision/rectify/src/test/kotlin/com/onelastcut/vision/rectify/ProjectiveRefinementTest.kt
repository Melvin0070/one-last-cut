package com.onelastcut.vision.rectify

import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ProjectiveRefinementTest {
    private val table = (0..5).flatMap { id ->
        listOf(-60 to -60, 60 to -60, 60 to 60, -60 to 60).map { (dx, dy) ->
            PlanePoint((id % 3 * 600 + dx).toDouble(), (id / 3 * 800 + dy).toDouble())
        }
    }

    private fun camera(p: PlanePoint): PlanePoint {
        val depth = 1 + p.x / 2400 - p.y / 2200
        return PlanePoint((480 + 2.1 * p.x + 0.3 * p.y) / depth, (2600 + 0.16 * p.x - 2.3 * p.y) / depth)
    }

    private val image = table.mapIndexed { i, p ->
        val projected = camera(p)
        PlanePoint(projected.x + (i % 5 - 2) * 0.08, projected.y + (i % 7 - 3) * 0.06)
    }

    private fun error(fit: Projective.ProjectivePair, observations: List<PlanePoint> = image) =
        table.zip(observations).sumOf { (p, observed) ->
            val residual = assertNotNull(fit.tableToImage.map(p)) - observed
            residual.x * residual.x + residual.y * residual.y
        }

    @Test
    fun `geometric refinement reduces pixel residual and recovers independent points within half a millimetre`() {
        val linear = assertNotNull(fitTableToImage(table, image))
        val refined = refineTableToImage(table, image, linear)
        assertEquals(FitRefinement.CONVERGED, refined.path)
        assertTrue(error(refined.fit) < error(linear) - 1e-5, "Refinement must improve the linear pixel objective")
        for (p in listOf(PlanePoint(50.0, 100.0), PlanePoint(650.0, 420.0), PlanePoint(1120.0, 702.0))) {
            val recovered = assertNotNull(refined.fit.imageToTable.map(camera(p)))
            assertTrue(hypot(recovered.x - p.x, recovered.y - p.y) < 0.5)
        }
    }

    @Test
    fun `exact scene converges without increasing residual`() {
        val exact = table.map(::camera)
        val linear = assertNotNull(fitTableToImage(table, exact))
        val refined = refineTableToImage(table, exact, linear)
        assertEquals(FitRefinement.CONVERGED, refined.path)
        assertTrue(error(refined.fit, exact) <= error(linear, exact) + 1e-18)
    }

    @Test
    fun `exhausted refinement retains linear transform and records fallback`() {
        val linear = assertNotNull(fitTableToImage(table, image))
        val refined = refineTableToImage(table, image, linear, maxIterations = 0)
        assertEquals(FitRefinement.LINEAR_FALLBACK, refined.path)
        assertEquals(linear.tableToImage.rowMajor(), refined.fit.tableToImage.rowMajor())
        assertEquals(linear.imageToTable.rowMajor(), refined.fit.imageToTable.rowMajor())
    }
}
