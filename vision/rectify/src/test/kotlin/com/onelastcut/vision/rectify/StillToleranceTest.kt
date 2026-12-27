package com.onelastcut.vision.rectify

import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.TagId
import java.util.Random
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Decision 0028. SYNTHETIC: a seeded simulation of a head-on camera, with Gaussian survey error on each tag centre and
 * 0.15 px of corner noise. It compares refusal rules. It says nothing about any phone, print or table.
 */
class StillToleranceTest {
    private val truth = (0..5).map { id -> tag(id, id % 3 * 600.0, id / 3 * 1040.0) }

    private fun tag(id: Int, x: Double, y: Double) = SurveyedTagCorners(
        TagId(id), PointMm(Mm(x), Mm(y)),
        listOf(-60 to 60, -60 to -60, 60 to -60, 60 to 60).map { (dx, dy) -> PointMm(Mm(x + dx), Mm(y + dy)) },
    )

    private class Trial(val survey: List<SurveyedTagCorners>, val detected: List<DetectedTagCorners>)

    private fun trial(random: Random, surveyErrorMm: Double, mmPerPx: Double) = Trial(
        truth.map {
            tag(
                it.id.value, it.centre.x.value + surveyErrorMm * random.nextGaussian(),
                it.centre.y.value + surveyErrorMm * random.nextGaussian(),
            )
        },
        truth.map { tag ->
            DetectedTagCorners(
                tag.id,
                tag.corners.map {
                    StillPixel(
                        200 + it.x.value / mmPerPx + CORNER_NOISE_PX * random.nextGaussian(),
                        2700 - it.y.value / mmPerPx + CORNER_NOISE_PX * random.nextGaussian(),
                    )
                },
            )
        },
    )

    private fun refusedShare(surveyErrorMm: Double, mmPerPx: Double, refuses: (Trial) -> Boolean): Double {
        val random = Random(SEED)
        return (1..TRIALS).count { refuses(trial(random, surveyErrorMm, mmPerPx)) } / TRIALS.toDouble()
    }

    private fun refusedNow(trial: Trial) =
        auditStillCorners(trial.detected, trial.survey) is StillCornerAudit.Refused

    /**
     * The rule before decision 0028: every corner within 1.0 px and 0.7 px RMS, whatever a pixel covers, and with
     * [heldOut] each marker within 1.0 px of the other five. The audit of 27 Dec counted only the first part.
     */
    private fun refusedBefore(trial: Trial, heldOut: Boolean): Boolean {
        fun errors(used: List<Int>, tested: List<Int>): List<Double> {
            fun table(ids: List<Int>) =
                ids.flatMap { trial.survey[it].corners }.map { PlanePoint(it.x.value, it.y.value) }
            fun image(ids: List<Int>) = ids.flatMap { trial.detected[it].corners }.map { PlanePoint(it.x, it.y) }
            val fit = checkNotNull(fitTableToImage(table(used), image(used)))
            return table(tested).zip(image(tested)) { t, i -> (checkNotNull(fit.tableToImage.map(t)) - i).norm() }
        }
        val all = (0..5).toList()
        val full = errors(all, all)
        val outlier = heldOut && all.any { omitted ->
            val rest = all - omitted
            errors(rest, rest).all { it <= 1.0 } && errors(rest, listOf(omitted)).any { it > 1.0 }
        }
        return outlier || full.any { it > 1.0 } || sqrt(full.sumOf { it * it } / full.size) > 0.7
    }

    @Test
    fun `the all-marker pixel limits alone refuse a third to nine tenths of tables with small survey errors`() {
        // The audit reported 34, 89, 10 and 75 % for the last four, from its own layout and random draws.
        val expected = mapOf(
            (0.10 to 0.45) to 0.0, (0.10 to 0.60) to 0.0,
            (0.25 to 0.45) to 0.34, (0.50 to 0.45) to 0.89, (0.25 to 0.60) to 0.10, (0.50 to 0.60) to 0.67,
        )
        for ((case, share) in expected) {
            val actual = refusedShare(case.first, case.second) { refusedBefore(it, heldOut = false) }
            assertEquals(share, actual, 0.05, "$case")
        }
    }

    @Test
    fun `with the held-out check the pixel rule refused nearly every tape-surveyed table`() {
        fun before(error: Double) = refusedShare(error, 0.45) { refusedBefore(it, heldOut = true) }
        assertEquals(0.61, before(0.10), 0.08)
        assertTrue(before(0.25) > 0.9)
        assertTrue(before(0.50) > 0.9)
    }

    @Test
    fun `the table rule refuses far fewer and does not depend on the photo scale`() {
        val limits = mapOf(0.10 to 0.0..0.01, 0.25 to 0.0..0.05, 0.50 to 0.35..0.55, 1.0 to 0.85..1.0)
        for ((error, range) in limits) {
            for (scale in listOf(0.30, 0.45, 0.60)) {
                val share = refusedShare(error, scale, ::refusedNow)
                assertTrue(share in range, "$error mm at $scale mm/px: $share")
            }
        }
    }

    @Test
    fun `no accepted table point is out by more than half the smallest guard`() {
        val random = Random(SEED)
        var worst = 0.0
        var accepted = 0
        repeat(TRIALS * 10) {
            val trial = trial(random, listOf(0.25, 0.5, 1.0, 1.5)[it % 4], 0.45)
            val pass = auditStillCorners(trial.detected, trial.survey) as? StillCornerAudit.Consistent ?: return@repeat
            accepted++
            val h = pass.imageToTable.rowMajor
            for ((x, y) in listOf(60.0 to 60.0, 1140.0 to 60.0, 1140.0 to 980.0, 60.0 to 980.0, 600.0 to 520.0)) {
                val u = 200 + x / 0.45
                val v = 2700 - y / 0.45
                val w = h[6] * u + h[7] * v + h[8]
                worst = maxOf(worst, hypot((h[0] * u + h[1] * v + h[2]) / w - x, (h[3] * u + h[4] * v + h[5]) / w - y))
            }
        }
        assertTrue(accepted > TRIALS, "Only $accepted accepted")
        assertTrue(worst < SMALLEST_GUARD_MM / 2, "$worst mm")
    }

    @Test
    fun `a stricter setting refuses more and a nonsensical one cannot be built`() {
        val strict = StillTolerance(markerPosition = Mm(0.2), heldOutMarker = Mm(0.4))
        val share = refusedShare(0.25, 0.45) {
            auditStillCorners(it.detected, it.survey, strict) is StillCornerAudit.Refused
        }
        assertTrue(share > refusedShare(0.25, 0.45, ::refusedNow) + 0.3, "$share")
        for (bad in listOf(Double.NaN, 0.0, -1.0)) {
            assertFailsWith<IllegalArgumentException> { StillTolerance(markerPosition = Mm(bad)) }
        }
        assertFailsWith<IllegalArgumentException> { StillTolerance(heldOutMarker = Mm(0.5)) }
    }

    private companion object {
        // Decision 0007: the guard is twice the worst error and never below 5 mm.
        const val SMALLEST_GUARD_MM = 5.0
        const val SEED = 297L
        const val TRIALS = 400
        const val CORNER_NOISE_PX = 0.15
    }
}
