package com.onelastcut.vision.capture

import com.onelastcut.core.model.CaptureId
import com.onelastcut.core.model.CaptureMeta
import com.onelastcut.core.model.DistortionCorrection
import com.onelastcut.core.model.FileRef
import com.onelastcut.core.model.Gate
import com.onelastcut.core.model.GateReading
import com.onelastcut.core.model.GateState
import com.onelastcut.core.model.IntrinsicsSource
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PartialDeclaration
import com.onelastcut.core.model.Refused
import com.onelastcut.core.model.Sha256
import com.onelastcut.core.model.SpokenArg
import com.onelastcut.core.model.SpokenText
import com.onelastcut.core.model.Still
import com.onelastcut.core.model.SurveyId
import com.onelastcut.core.model.TableSide
import com.onelastcut.core.model.TagId
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SurveyAnchorAcquisitionTest {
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
    private val refusal = Refused(SpokenText("test.cause"), SpokenText("test.action"))
    private val gates = Gate.entries.map { GateReading(it, 1.0, 1.0, passed = it != Gate.TILT) }
    private val ready = GateState(gates, tags.toSet(), ready = true)

    private fun hash(n: Int) = Sha256(n.toString().repeat(64))

    private fun still(n: Int, state: GateState = ready) = Still(
        FileRef("stills/$n.jpg"), 90,
        CaptureMeta(
            CaptureId("exposure-$n"), "back", 4000, 3000, DistortionCorrection.OFF,
            IntrinsicsSource.FOCAL_LENGTH, null, null, null, null, null, state,
        ),
        partial = null, manualShutter = false,
    )

    private fun report(
        n: Int,
        layout: SurveyResult.Solved = draft,
        id: String = "exposure-$n",
        digest: Sha256 = hash(n),
        angle: Double = n * 0.1,
        imageRef: FileRef = still(n).imageRef,
    ) = AnchorAuditOutcome.Passed(AuditedAnchorStill(layout, id, imageRef, digest, tags.map { TagRotation(it, angle) }))

    private fun SurveyAnchorAcquisition.capture() = assertIs<AnchorAcquisitionPhase.AwaitingCapture>(phase)

    private fun SurveyAnchorAcquisition.deliver(n: Int): AnchorAcquisitionPhase.AwaitingAudit {
        val original = still(n)
        assertTrue(onCapture(capture(), original, hash(n)))
        return assertIs<AnchorAcquisitionPhase.AwaitingAudit>(phase).also {
            assertEquals(original, it.still)
            assertSame(draft, it.draft)
            assertEquals(hash(n), it.photoHash)
        }
    }

    @Test
    fun `every slot must pass before retaining the first exposure with median rotations`() {
        val session = SurveyAnchorAcquisition(draft)
        for (n in 1..3) {
            val capture = session.capture()
            assertEquals(n, capture.stillNumber)
            val audit = session.deliver(n)
            assertEquals(n, audit.stillNumber)
            assertFalse(session.onCapture(capture, still(n), hash(n)))
            assertSame(audit, session.phase)
            assertTrue(session.onAudit(audit, report(n)))
            assertFalse(session.onAudit(audit, report(n)))
        }
        val anchor = assertIs<AnchorAcquisitionPhase.Accepted>(session.phase).anchor
        assertSame(draft, anchor.surveyedLayout)
        assertEquals(still(1), anchor.originalStill)
        assertEquals(hash(1), anchor.photoHash)
        assertEquals(tags.associateWith { 0.2 }, anchor.rotationsRad)
        val equivalentDraft = assertIs<SurveyResult.Solved>(solveSurvey(input))
        val id = SurveyId("table")
        assertEquals(
            SurveySave.InvalidAnchor,
            saveVerifiedSurvey(id, "Table", 0L, equivalentDraft, anchor) {
                error("A different draft must never reach the store")
            },
        )
        var writes = 0
        val saved = assertIs<SurveySave.Saved>(
            saveVerifiedSurvey(id, "Table", 0L, draft, anchor) {
                writes++
                assertSame(anchor, it.anchor)
                assertSame(draft, it.solution)
                SurveyWrite.Stored
            },
        )
        assertEquals(1, writes)
        assertSame(anchor, saved.record.anchor)
    }

    @Test
    fun `late and foreign callbacks cannot advance after cancel retry or replacing a draft`() {
        val old = SurveyAnchorAcquisition(draft)
        val oldCapture = old.capture()
        val oldAudit = old.deliver(1)
        old.cancel()
        for (layout in listOf(draft, assertIs<SurveyResult.Solved>(solveSurvey(input)))) {
            val replacement = SurveyAnchorAcquisition(layout)
            val capture = replacement.capture()
            assertFalse(old.onAudit(oldAudit, report(1)))
            assertFalse(replacement.onCapture(oldCapture, still(1), hash(1)))
            assertSame(capture, replacement.phase)
            assertTrue(replacement.onCapture(capture, still(1), hash(1)))
            val audit = assertIs<AnchorAcquisitionPhase.AwaitingAudit>(replacement.phase)
            assertFalse(replacement.onAudit(oldAudit, report(1, layout)))
            assertSame(audit, replacement.phase)
            assertTrue(replacement.onAudit(audit, report(1, layout)))
        }
        assertSame(AnchorAcquisitionPhase.Cancelled, old.phase)
    }

    @Test
    fun `an active audit for a different draft exposure ID original file reference or digest is refused`() {
        val other = assertIs<SurveyResult.Solved>(solveSurvey(input))
        val mismatches = listOf(
            report(1, layout = other), report(1, id = "other"), report(1, digest = hash(2)),
            report(1, imageRef = still(2).imageRef), report(1, imageRef = FileRef("")),
        )
        for (bad in mismatches) {
            val session = SurveyAnchorAcquisition(draft)
            assertTrue(session.onAudit(session.deliver(1), bad))
            assertEquals(AnchorAcquisitionPhase.Refused(AnchorAcquisitionRefusal.AuditIdentityMismatch), session.phase)
        }
    }

    @Test
    fun `reused exposure ID digest or file reference cannot count as a new still`() {
        val repeats = listOf(
            still(1).copy(imageRef = still(2).imageRef) to hash(2),
            still(2) to hash(1),
            still(2).copy(imageRef = still(1).imageRef) to hash(2),
        )
        for ((replay, digest) in repeats) {
            val session = SurveyAnchorAcquisition(draft)
            assertTrue(session.onAudit(session.deliver(1), report(1)))
            assertTrue(session.onCapture(session.capture(), replay, digest))
            assertEquals(AnchorAcquisitionPhase.Refused(AnchorAcquisitionRefusal.RepeatedStill), session.phase)
        }
    }

    @Test
    fun `ready cannot substitute for complete passing shutter gate evidence`() {
        val c8 = gates.last()
        val invalid = listOf(
            ready.copy(ready = false),
            ready.copy(readings = emptyList()),
            ready.copy(readings = gates.dropLast(1) + gates.first()),
            ready.copy(readings = gates + c8),
            ready.copy(readings = gates.dropLast(1) + c8.copy(passed = false)),
            ready.copy(readings = gates.dropLast(1) + c8.copy(refusal = refusal)),
            ready.copy(readings = gates.dropLast(1) + c8.copy(value = Double.NaN)),
        )
        for (state in invalid) {
            val session = SurveyAnchorAcquisition(draft)
            assertTrue(session.onCapture(session.capture(), still(1, state), hash(1)))
            assertEquals(AnchorAcquisitionPhase.Refused(AnchorAcquisitionRefusal.InvalidShutterGates), session.phase)
        }
    }

    @Test
    fun `malformed still raster metadata never reaches the audit even after an earlier pass`() {
        val original = still(2)
        val invalid = listOf(
            original.copy(meta = original.meta.copy(widthPx = 0)),
            original.copy(meta = original.meta.copy(heightPx = -1)),
            original.copy(rotationDegrees = 45),
            original.copy(rotationDegrees = -90),
            original.copy(rotationDegrees = 360),
        )
        for (bad in invalid) {
            val session = SurveyAnchorAcquisition(draft)
            assertTrue(session.onAudit(session.deliver(1), report(1)))
            val request = session.capture()
            assertTrue(session.onCapture(request, bad, hash(2)))
            assertEquals(AnchorAcquisitionPhase.Refused(AnchorAcquisitionRefusal.InvalidStillRaster), session.phase)
            assertFalse(session.onCapture(request, original, hash(2)))
        }
    }

    @Test
    fun `valid extent and CameraX quarter-turn metadata survive the audit handoff unchanged`() {
        for (rotation in listOf(0, 90, 180, 270)) {
            val original = still(1).copy(rotationDegrees = rotation)
            val session = SurveyAnchorAcquisition(draft)
            assertTrue(session.onCapture(session.capture(), original, hash(1)))
            val audit = assertIs<AnchorAcquisitionPhase.AwaitingAudit>(session.phase)
            assertEquals(original, audit.still)
        }
    }

    @Test
    fun `partial capture cannot use relaxed coverage for an anchor`() {
        val session = SurveyAnchorAcquisition(draft)
        val partial = still(1).copy(partial = PartialDeclaration(setOf(TableSide.LEFT)))
        assertTrue(session.onCapture(session.capture(), partial, hash(1)))
        assertEquals(AnchorAcquisitionPhase.Refused(AnchorAcquisitionRefusal.InvalidShutterGates), session.phase)
    }

    @Test
    fun `audit receives a frozen shutter snapshot and tilt may be absent`() {
        val readings = gates.filterNot { it.gate == Gate.TILT }.toMutableList()
        val found = tags.toMutableSet()
        val original = still(1, GateState(readings, found, ready = true))
        val session = SurveyAnchorAcquisition(draft)
        assertTrue(session.onCapture(session.capture(), original, hash(1)))
        val audit = assertIs<AnchorAcquisitionPhase.AwaitingAudit>(session.phase)
        readings.clear()
        found.clear()
        assertEquals(gates.filterNot { it.gate == Gate.TILT }, audit.still.meta.gatesAtShutter.readings)
        assertEquals(tags.toSet(), audit.still.meta.gatesAtShutter.tagsFound)
        assertTrue(session.onAudit(audit, report(1)))
    }

    @Test
    fun `failing tilt is advisory and its retained refusal text cannot be mutated`() {
        val causeArgs = mutableMapOf<String, SpokenArg>("angle" to SpokenArg.Decimal(30.0))
        val actionArgs = mutableMapOf<String, SpokenArg>("steps" to SpokenArg.Count(1))
        val tilt = Refused(SpokenText("tilt.cause", causeArgs), SpokenText("tilt.action", actionArgs))
        val readings = gates.map { if (it.gate == Gate.TILT) it.copy(refusal = tilt) else it }
        val original = still(1, ready.copy(readings = readings))
        val session = SurveyAnchorAcquisition(draft)
        assertTrue(session.onCapture(session.capture(), original, hash(1)))
        val first = assertIs<AnchorAcquisitionPhase.AwaitingAudit>(session.phase)
        causeArgs.clear()
        assertTrue(session.onAudit(first, report(1)))
        for (n in 2..3) assertTrue(session.onAudit(session.deliver(n), report(n)))
        actionArgs["steps"] = SpokenArg.Count(2)
        val retained = assertIs<AnchorAcquisitionPhase.Accepted>(session.phase).anchor.originalStill
        val reading = retained.meta.gatesAtShutter.readings.single { it.gate == Gate.TILT }
        assertFalse(reading.passed)
        val advice = requireNotNull(reading.refusal)
        assertEquals(mapOf("angle" to SpokenArg.Decimal(30.0)), advice.cause.args)
        assertEquals(mapOf("steps" to SpokenArg.Count(1)), advice.action.args)
        for (args in listOf(advice.cause.args, advice.action.args)) {
            assertFailsWith<UnsupportedOperationException> { (args as MutableMap).clear() }
        }
    }

    @Test
    fun `cancel while awaiting a still invalidates that request`() {
        val session = SurveyAnchorAcquisition(draft)
        val request = session.capture()
        session.cancel()
        assertFalse(session.onCapture(request, still(1), hash(1)))
        assertSame(AnchorAcquisitionPhase.Cancelled, session.phase)
    }

    @Test
    fun `capture and audit refusals terminate without masking their cause`() {
        val capture = SurveyAnchorAcquisition(draft)
        assertTrue(capture.onCapture(capture.capture(), refusal))
        assertEquals(AnchorAcquisitionPhase.Refused(AnchorAcquisitionRefusal.Capture(refusal)), capture.phase)
        val audit = SurveyAnchorAcquisition(draft)
        assertTrue(audit.onAudit(audit.deliver(1), AnchorAuditOutcome.Refused(refusal)))
        assertEquals(AnchorAcquisitionPhase.Refused(AnchorAcquisitionRefusal.Audit(refusal)), audit.phase)
    }

    @Test
    fun `missing or noncanonical original digest will not be sent to audit`() {
        for (digest in listOf(null, Sha256("1"), Sha256("A".repeat(64)))) {
            val session = SurveyAnchorAcquisition(draft)
            assertTrue(session.onCapture(session.capture(), still(1), digest))
            assertEquals(AnchorAcquisitionPhase.Refused(AnchorAcquisitionRefusal.InvalidStillIdentity), session.phase)
        }
    }

    @Test
    fun `malformed audit reports terminate their slot before requesting another still`() {
        val rotations = tags.map { TagRotation(it, 0.0) }
        val invalid = listOf(
            rotations.dropLast(1) to AnchorRotationRefusal.InvalidTags,
            rotations.dropLast(1) + TagRotation(tags.last(), Double.NaN) to
                AnchorRotationRefusal.NonFinite(tags.last()),
        )
        for ((measurements, cause) in invalid) {
            val session = SurveyAnchorAcquisition(draft)
            val audit = session.deliver(1)
            val malformed = AuditedAnchorStill(draft, "exposure-1", still(1).imageRef, hash(1), measurements)
            assertTrue(session.onAudit(audit, AnchorAuditOutcome.Passed(malformed)))
            assertEquals(AnchorAcquisitionPhase.Refused(AnchorAcquisitionRefusal.Rotations(cause)), session.phase)
        }
    }

    @Test
    fun `two matching audits never authorize save when the final file reference differs`() {
        val session = SurveyAnchorAcquisition(draft)
        for (n in 1..2) assertTrue(session.onAudit(session.deliver(n), report(n)))
        val last = session.deliver(3)
        assertTrue(session.onAudit(last, report(3, imageRef = still(1).imageRef)))
        assertEquals(AnchorAcquisitionPhase.Refused(AnchorAcquisitionRefusal.AuditIdentityMismatch), session.phase)
        assertFalse(session.onAudit(last, report(3)))
    }

    @Test
    fun `verified identity does not bypass the rotated footprint check`() {
        val x = listOf(0.0, 140.0, 740.0)
        val close = input.copy(
            distances = input.distances.mapValues { (pair, _) ->
                val a = pair.first.value
                val b = pair.second.value
                Mm(hypot(x[a % 3] - x[b % 3], (a / 3 - b / 3) * 800.0))
            },
        )
        val closeDraft = assertIs<SurveyResult.Solved>(solveSurvey(close))
        val session = SurveyAnchorAcquisition(closeDraft)
        for (n in 1..3) {
            assertTrue(session.onCapture(session.capture(), still(n), hash(n)))
            val audit = assertIs<AnchorAcquisitionPhase.AwaitingAudit>(session.phase)
            val measures = tags.map { TagRotation(it, if (it == TagId(1)) Math.PI / 4 else 0.0) }
            val report = AuditedAnchorStill(closeDraft, "exposure-$n", still(n).imageRef, hash(n), measures)
            assertTrue(session.onAudit(audit, AnchorAuditOutcome.Passed(report)))
        }
        val anchor = assertIs<AnchorAcquisitionPhase.Accepted>(session.phase).anchor
        assertEquals(
            SurveySave.InvalidAnchor,
            saveVerifiedSurvey(SurveyId("table"), "Table", 0L, closeDraft, anchor) {
                error("Overlapping footprints must never reach the store")
            },
        )
    }

    @Test
    fun `ambiguous rotations refuse the completed set instead of publishing an estimate`() {
        val session = SurveyAnchorAcquisition(draft)
        for ((index, angle) in listOf(0.0, Math.PI, 0.0).withIndex()) {
            val n = index + 1
            assertTrue(session.onAudit(session.deliver(n), report(n, angle = angle)))
        }
        val ambiguous = AnchorRotationRefusal.Ambiguous(tags.first())
        assertEquals(AnchorAcquisitionPhase.Refused(AnchorAcquisitionRefusal.Rotations(ambiguous)), session.phase)
    }
}
