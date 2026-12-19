package com.onelastcut.vision.rectify

import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.TagId
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class StillCornerAuditTest {
    private val centres = listOf(0 to 0, 600 to 0, 1240 to 45, -25 to 830, 625 to 780, 1260 to 820)
    private val offsets = listOf(-60 to -60, 60 to -60, 60 to 60, -60 to 60)
    private val world = centres.mapIndexed { i, (x, y) ->
        val corners = offsets.map { (dx, dy) ->
            // T4 is physically turned 90°, so matching corner indices cannot be inferred from screen order.
            val (u, v) = if (i == 4) -dy to dx else dx to dy
            mm((x + u).toDouble(), (y + v).toDouble())
        }
        SurveyedTagCorners(TagId(i), mm(x.toDouble(), y.toDouble()), corners)
    }

    private fun mm(x: Double, y: Double) = PointMm(Mm(x), Mm(y))

    private fun camera(x: Double, y: Double): StillPixel {
        val depth = 1 + x / 4800 - y / 6200
        return StillPixel((480 + 2.1 * x + 0.3 * y) / depth, (2600 + 0.16 * x - 2.3 * y) / depth)
    }

    private fun pixels(
        model: List<SurveyedTagCorners> = world,
        project: (Double, Double) -> StillPixel = ::camera,
    ) = model.map { tag -> DetectedTagCorners(tag.id, tag.corners.map { project(it.x.value, it.y.value) }) }

    private fun List<DetectedTagCorners>.change(id: Int, transform: (StillPixel) -> StillPixel) = map {
        if (it.id == TagId(id)) it.copy(corners = it.corners.map(transform)) else it
    }

    @Test
    fun `recovers independent table points under perspective and keeps canonical marker identities`() {
        val detected = pixels().reversed() + DetectedTagCorners(TagId(20), emptyList())
        val shuffledWorld = world.shuffled(kotlin.random.Random(3))
        val pass = assertIs<StillCornerAudit.Consistent>(auditStillCorners(detected, shuffledWorld))
        assertTrue(pass.rmsPx < 1e-6)
        assertEquals(FitRefinement.CONVERGED, pass.refinement)
        assertEquals((0..5).map(::TagId), pass.perTag.map { it.id })
        for (tag in pass.perTag) {
            assertEquals(4, tag.edgeErrors.size)
            assertTrue(tag.edgeErrors.all { kotlin.math.abs(it.value) < 1e-6 })
            assertTrue(tag.centreError.value < 1e-6)
            assertEquals(1.0, tag.printScale, 1e-8)
        }
        for ((x, y) in listOf(50.0 to 100.0, 650.0 to 420.0, 1120.0 to 702.0)) {
            val (u, v) = camera(x, y)
            val h = pass.imageToTable.rowMajor
            val w = h[6] * u + h[7] * v + h[8]
            val dx = (h[0] * u + h[1] * v + h[2]) / w - x
            val dy = (h[3] * u + h[4] * v + h[5]) / w - y
            assertTrue(hypot(dx, dy) < 0.5, "error at ($x, $y): ($dx, $dy)")
        }
    }

    @Test
    fun `sensor quarter turn does not imply mirror`() {
        val detections = pixels { x, y -> camera(x, y).let { StillPixel(it.y, 3500 - it.x) } }
        assertIs<StillCornerAudit.Consistent>(auditStillCorners(detections, world))
    }

    @Test
    fun `subpixel corner noise does not require exact projective data`() {
        val observed = pixels().map { tag ->
            tag.copy(
                corners = tag.corners.mapIndexed { i, p ->
                    p.copy(x = p.x + if (i % 2 == 0) 0.15 else -0.15)
                },
            )
        }
        val pass = assertIs<StillCornerAudit.Consistent>(auditStillCorners(observed, world))
        assertEquals(0.15, pass.rmsPx, 0.01)
        assertEquals(FitRefinement.CONVERGED, pass.refinement)
        assertEquals(6, pass.perTag.size)
    }

    @Test
    fun `uniform enlargement and shrink are checked against centre-only scale`() {
        for (scale in listOf(0.993, 1.007)) {
            val printed = world.map { tag ->
                val (cx, cy) = tag.centre
                val scaledCorners = tag.corners.map {
                    mm(cx.value + scale * (it.x.value - cx.value), cy.value + scale * (it.y.value - cy.value))
                }
                tag.copy(corners = scaledCorners)
            }
            val refused = assertIs<StillCornerAudit.Refused>(auditStillCorners(pixels(printed), world))
            val reason = assertIs<CornerRefusal.PrintScale>(refused.reason)
            assertEquals((0..5).map(::TagId), reason.byTag.keys.toList())
            reason.byTag.values.forEach { assertEquals(scale, it, 1e-8) }
        }
    }

    @Test
    fun `lifted tag from a pinhole scene is refused and named`() {
        // Camera at (640, 410, 1300) over the table. Only T5 is 8 mm high.
        fun pinhole(x: Double, y: Double, height: Double) = StillPixel(
            1600 + 2600 * (x - 640) / (1300 - height),
            1200 - 2600 * (y - 410) / (1300 - height),
        )
        val lifted = world.map { tag ->
            val height = if (tag.id == TagId(5)) 8.0 else 0.0
            DetectedTagCorners(tag.id, tag.corners.map { pinhole(it.x.value, it.y.value, height) })
        }
        val result = assertIs<StillCornerAudit.Refused>(auditStillCorners(lifted, world))
        assertEquals(TagId(5), assertIs<CornerRefusal.TagOutlier>(result.reason).id)
    }

    @Test
    fun `single gross corner is not averaged into the 24-corner RMS`() {
        val observations = pixels().map { tag ->
            if (tag.id == TagId(1)) {
                tag.copy(
                    corners = tag.corners.mapIndexed { i, p ->
                        if (i == 1) p.copy(x = p.x + 2.2) else p
                    },
                )
            } else {
                tag
            }
        }
        val result = assertIs<StillCornerAudit.Refused>(auditStillCorners(observations, world))
        assertEquals(TagId(1), assertIs<CornerRefusal.TagOutlier>(result.reason).id)
    }

    @Test
    fun `one undersized tag fails edge audit without a pixel outlier or common print bias`() {
        val small = world.map { tag ->
            val (cx, cy) = tag.centre
            if (tag.id != TagId(4)) {
                tag
            } else {
                tag.copy(
                    corners = tag.corners.map {
                        mm(cx.value + 0.99 * (it.x.value - cx.value), cy.value + 0.99 * (it.y.value - cy.value))
                    },
                )
            }
        }
        val detected = pixels(small) { x, y -> StillPixel(70 + 0.5 * x, 470 - 0.5 * y) }
        val result = assertIs<StillCornerAudit.Refused>(auditStillCorners(detected, world))
        val cause = assertIs<CornerRefusal.TagSize>(result.reason)
        assertEquals(TagId(4), cause.id)
        assertTrue(cause.error.value < -0.6)
    }

    @Test
    fun `one translated tag fails position audit even when movement is less than a pixel`() {
        // At 0.20 px/mm this 0.45 px shift is 2.25 mm, clear of the 1.0 mm position threshold.
        val detected = pixels { x, y -> StillPixel(70 + 0.20 * x, 400 - 0.20 * y) }
            .change(1) { it.copy(x = it.x + 0.45) }
        val result = assertIs<StillCornerAudit.Refused>(auditStillCorners(detected, world))
        val cause = assertIs<CornerRefusal.TagPosition>(result.reason)
        assertEquals(TagId(1), cause.id)
        assertTrue(cause.error.value > 1.0)
    }

    @Test
    fun `all-corner RMS gate catches distributed error below the per-corner gate`() {
        // Checkerboard perturbation preserves each affine-projected diagonal centre. At 10 px/mm
        // these perturbations are far below the table edge/position gates, but not the RMS gate.
        val detected = pixels { x, y -> StillPixel(900 + 10 * x, 10000 - 10 * y) }.map { tag ->
            tag.copy(corners = tag.corners.mapIndexed { i, p -> p.copy(x = p.x + if (i % 2 == 0) 0.78 else -0.78) })
        }
        val result = assertIs<StillCornerAudit.Refused>(auditStillCorners(detected, world))
        val cause = assertIs<CornerRefusal.Reprojection>(result.reason)
        assertEquals(0.78, cause.rmsPx, 0.02)
    }

    @Test
    fun `missing ids and duplicate ids never count as a complete set`() {
        val all = pixels()
        for (invalid in listOf(all.dropLast(1), all + all.first(), all.dropLast(1) + all.first())) {
            val refused = assertIs<StillCornerAudit.Refused>(auditStillCorners(invalid, world))
            assertIs<CornerRefusal.MarkerSet>(refused.reason)
        }
        val badWorld = assertIs<StillCornerAudit.Refused>(auditStillCorners(all, world.dropLast(1) + world.first()))
        assertIs<CornerRefusal.MarkerSet>(badWorld.reason)
    }

    @Test
    fun `mirrored views and degenerate or nonfinite corners are refused`() {
        val all = pixels()
        val mirrored = pixels { x, y -> camera(x, y).let { StillPixel(3500 - it.x, it.y) } }
        val invalidCases = listOf(
            mirrored, all.change(3) { it.copy(y = 200.0) }, all.change(0) { it.copy(x = Double.NaN) },
        )
        for (invalid in invalidCases) {
            assertIs<StillCornerAudit.Refused>(auditStillCorners(invalid, world))
        }
        val crossed = all.first().corners.let { listOf(it[0], it[2], it[1], it[3]) }
        val crossedDetection = listOf(all.first().copy(corners = crossed)) + all.drop(1)
        assertIs<StillCornerAudit.Refused>(auditStillCorners(crossedDetection, world))
    }

    @Test
    fun `coincident surveyed centres are invalid despite distinct IDs and valid quads`() {
        val invalid = world.map { if (it.id == TagId(5)) world[4].copy(id = it.id) else it }
        val result = assertIs<StillCornerAudit.Refused>(auditStillCorners(pixels(invalid), invalid))
        assertEquals(CornerRefusal.InvalidSurveyLayout, result.reason)
    }
}
