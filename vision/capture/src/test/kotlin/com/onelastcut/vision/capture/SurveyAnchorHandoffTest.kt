package com.onelastcut.vision.capture

import com.onelastcut.core.model.CaptureId
import com.onelastcut.core.model.CaptureMeta
import com.onelastcut.core.model.CaptureResult
import com.onelastcut.core.model.DistortionCorrection
import com.onelastcut.core.model.FileRef
import com.onelastcut.core.model.Gate
import com.onelastcut.core.model.GateReading
import com.onelastcut.core.model.GateState
import com.onelastcut.core.model.IntrinsicsSource
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Refused
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.SpokenText
import com.onelastcut.core.model.Still
import com.onelastcut.core.model.SurveyId
import com.onelastcut.core.model.TagId
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield

class SurveyAnchorHandoffTest {
    private val tags = (0..5).map(::TagId)
    private val input = SurveyInput(
        TagPair.entries.filterNot { it.optional }.associateWith { pair ->
            val a = pair.first.value
            val b = pair.second.value
            Mm(hypot((a % 3 - b % 3) * 600.0, (a / 3 - b / 3) * 800.0))
        },
        tags.associateWith { Mm(100.0) },
    )
    private val draft = assertIs<SurveyResult.Solved>(solveSurvey(input))
    private val ready = GateState(
        Gate.entries.map { GateReading(it, 1.0, 1.0, passed = it != Gate.TILT) }, tags.toSet(), ready = true,
    )
    private val refusal = Refused(SpokenText("test.cause"), SpokenText("test.action"))

    private fun hash(n: Int) = Sha256(n.toString().repeat(64))

    private fun still(n: Int) = Still(
        FileRef("stills/$n.jpg"), 90,
        CaptureMeta(
            CaptureId("exposure-$n"), "back", 4000, 3000, DistortionCorrection.OFF,
            IntrinsicsSource.FOCAL_LENGTH, null, null, null, null, null, ready,
        ),
        partial = null, manualShutter = false,
    )

    private fun report(n: Int) = AuditedAnchorStill(
        draft, "exposure-$n", still(n).imageRef, hash(n), tags.map { TagRotation(it, n * 0.1) },
    )

    private suspend fun acquire(
        capture: suspend (Int) -> Pair<CaptureResult, Sha256?> = { still(it) to hash(it) },
        audit: suspend (SurveyResult.Solved, Still, Sha256) -> AnchorAuditOutcome = { layout, original, digest ->
            assertSame(draft, layout)
            val n = original.meta.captureId.value.removePrefix("exposure-").toInt()
            assertEquals(hash(n), digest)
            AnchorAuditOutcome.Passed(report(n))
        },
    ) = acquireSurveyAnchor(draft, capture, audit)

    @Test
    fun `public handoff validates three originals and preserves draft identity for storage`() = runBlocking<Unit> {
        val slots = mutableListOf<Int>()
        val result = acquire(capture = {
            yield()
            slots += it
            still(it) to hash(it)
        })
        val anchor = assertIs<SurveyAnchorResult.Verified>(result).anchor
        assertEquals(listOf(1, 2, 3), slots)
        assertEquals(still(1), anchor.originalStill)
        assertEquals(hash(1), anchor.photoHash)
        assertEquals(tags.associateWith { 0.2 }, anchor.rotationsRad)
        assertIs<SurveySave.Saved>(
            saveVerifiedSurvey(SurveyId("table"), "Table", 0, draft, anchor) { SurveyWrite.Stored },
        )
        val other = assertIs<SurveyResult.Solved>(solveSurvey(input))
        assertEquals(
            SurveySave.InvalidAnchor,
            saveVerifiedSurvey(SurveyId("table"), "Table", 0, other, anchor) { error("Wrong draft saved") },
        )
    }

    @Test
    fun `capture and audit refusals keep their cause and action and stop immediately`() = runBlocking<Unit> {
        var captures = 0
        val capture = acquire(capture = {
            captures++
            refusal to null
        }, audit = { _, _, _ -> error("Audit ran") })
        assertEquals(SurveyAnchorResult.Refused(refusal.cause, refusal.action), capture)
        assertEquals(1, captures)
        captures = 0
        val audit = acquire(capture = {
            captures++
            still(it) to hash(it)
        }, audit = { _, _, _ ->
            AnchorAuditOutcome.Refused(refusal)
        })
        assertEquals(SurveyAnchorResult.Refused(refusal.cause, refusal.action), audit)
        assertEquals(1, captures)
    }

    @Test
    fun `cancellation during capture prevents audit`() = runBlocking<Unit> {
        val job = launch {
            acquire(capture = {
                currentCoroutineContext().cancel()
                still(it) to hash(it)
            }, audit = { _, _, _ -> error("Cancelled capture reached audit") })
            error("Cancelled acquisition returned a result")
        }
        job.join()
    }

    @Test
    fun `cancellation during audit prevents another slot or a verified result`() = runBlocking<Unit> {
        for (cancelAt in listOf(1, 3)) {
            val slots = mutableListOf<Int>()
            val job = launch {
                acquire(capture = {
                    slots += it
                    still(it) to hash(it)
                }, audit = { _, _, _ ->
                    val slot = slots.last()
                    if (slot == cancelAt) currentCoroutineContext().cancel()
                    AnchorAuditOutcome.Passed(report(slot))
                })
                error("Cancelled acquisition returned a result")
            }
            job.join()
            assertEquals((1..cancelAt).toList(), slots)
        }
    }

    @Test
    fun `each capture validation failure returns actionable refusal before audit`() = runBlocking<Unit> {
        val invalid = listOf(
            (still(1) to null) to "invalid_still_identity",
            (still(1).copy(meta = still(1).meta.copy(widthPx = 0)) to hash(1)) to "invalid_still_raster",
            (still(1).copy(meta = still(1).meta.copy(gatesAtShutter = ready.copy(ready = false))) to hash(1)) to
                "invalid_shutter_gates",
        )
        for (key in listOf(
            "invalid_still_identity", "invalid_still_raster", "invalid_shutter_gates", "repeated_still",
            "audit_identity_mismatch", "rotations", "retake",
        )) {
            assertNotNull(captureTextResource("survey.anchor.$key"))
        }
        for ((captured, cause) in invalid) {
            val result = acquire(capture = { captured }, audit = { _, _, _ -> error("Invalid still audited") })
            assertEquals(
                SurveyAnchorResult.Refused(SpokenText("survey.anchor.$cause"), SpokenText("survey.anchor.retake")),
                result,
            )
        }
    }

    @Test
    fun `repeated exposure digest and reference each refuse instead of counting another slot`() = runBlocking<Unit> {
        val repeats = listOf(
            still(2).copy(meta = still(2).meta.copy(captureId = still(1).meta.captureId)) to hash(2),
            still(2) to hash(1),
            still(2).copy(imageRef = still(1).imageRef) to hash(2),
        )
        for (repeat in repeats) {
            var audits = 0
            val result = acquire(capture = { if (it == 1) still(it) to hash(it) else repeat }, audit = { _, _, _ ->
                audits++
                AnchorAuditOutcome.Passed(report(1))
            })
            assertEquals(1, audits)
            assertEquals(
                SurveyAnchorResult.Refused(
                    SpokenText("survey.anchor.repeated_still"), SpokenText("survey.anchor.retake"),
                ),
                result,
            )
        }
    }

    @Test
    fun `audit draft exposure reference and digest mismatches each refuse`() = runBlocking<Unit> {
        val other = assertIs<SurveyResult.Solved>(solveSurvey(input))
        val rotations = report(1).rotations
        val reports = listOf(
            AuditedAnchorStill(other, "exposure-1", still(1).imageRef, hash(1), rotations),
            AuditedAnchorStill(draft, "other", still(1).imageRef, hash(1), rotations),
            AuditedAnchorStill(draft, "exposure-1", still(2).imageRef, hash(1), rotations),
            AuditedAnchorStill(draft, "exposure-1", still(1).imageRef, hash(2), rotations),
        )
        for (bad in reports) {
            assertEquals(
                SurveyAnchorResult.Refused(
                    SpokenText("survey.anchor.audit_identity_mismatch"), SpokenText("survey.anchor.retake"),
                ),
                acquire(audit = { _, _, _ -> AnchorAuditOutcome.Passed(bad) }),
            )
        }
    }

    @Test
    fun `invalid nonfinite and ambiguous rotations each refuse`() = runBlocking<Unit> {
        val rotations = report(1).rotations
        val invalid = listOf(
            rotations.dropLast(1),
            rotations.dropLast(1) + rotations.first(),
            rotations.dropLast(1) + TagRotation(tags.last(), Double.NaN),
        )
        for (bad in invalid) {
            val result = acquire(audit = { _, _, _ ->
                AnchorAuditOutcome.Passed(AuditedAnchorStill(draft, "exposure-1", still(1).imageRef, hash(1), bad))
            })
            assertEquals(
                SurveyAnchorResult.Refused(SpokenText("survey.anchor.rotations"), SpokenText("survey.anchor.retake")),
                result,
            )
        }
        var n = 0
        val ambiguous = acquire(audit = { _, original, digest ->
            n++
            val angle = if (n == 2) Math.PI else 0.0
            AnchorAuditOutcome.Passed(
                AuditedAnchorStill(
                    draft, original.meta.captureId.value, original.imageRef, digest,
                    tags.map { TagRotation(it, angle) },
                ),
            )
        })
        assertEquals(3, n)
        assertEquals(
            SurveyAnchorResult.Refused(SpokenText("survey.anchor.rotations"), SpokenText("survey.anchor.retake")),
            ambiguous,
        )
    }
}
