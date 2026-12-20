package com.onelastcut.vision.reading

import com.onelastcut.core.model.CaptureId
import com.onelastcut.core.model.CaptureMode
import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.FileRef
import com.onelastcut.core.model.Flaw
import com.onelastcut.core.model.FlawId
import com.onelastcut.core.model.FlawSource
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PartialDeclaration
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.Polygon
import com.onelastcut.core.model.ReadEdit
import com.onelastcut.core.model.Refused
import com.onelastcut.core.model.SpokenText
import com.onelastcut.core.model.SurveyId
import com.onelastcut.core.model.TableSide
import com.onelastcut.core.model.fakes.Canned
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame

class ManualClothReaderTest {
    private val still = Canned.still.copy(imageRef = FileRef("source.jpg"), partial = null)
    private val coverage = ring(0, 0, 200, 140)
    private val plan = Canned.plan.copy(
        imageRef = FileRef("metric.jpg"), mmPerPx = 0.5, tagHull = coverage,
        baseGuard = Mm(10.0), accuracyMeasured = false, partial = false,
    )
    private val frame = ManualFrameId(still.meta.captureId, plan.surveyId)
    private val raster = AcceptedManualRaster(frame, still.imageRef, plan.imageRef, Mm(0.0), Mm(140.0), 400, 280)
    private val trace = ReadEdit.ReplaceOutline(ring(10, 10, 190, 130))
    private val scales = listOf(0.25, 1.5, 2.0, 0.5)

    @Test
    fun `hands off a full manual record with capture survey and uncertainty intact`() {
        val session = open()
        assertIs<ManualReadHandoff.Rejected>(session.confirm(frame, session.snapshot.stamp))
        assertIs<ClothRecord>(session.submit(trace, scales))
        assertIs<ClothRecord>(session.submit(ReadEdit.AddHole(ring(30, 30, 50, 50)), List(4) { 2.5 }))
        val edge = session.snapshot.edges.first().id
        assertIs<ClothRecord>(session.submit(ReadEdit.ConfirmBorder(edge, Mm(5.0))))
        val flaw = Flaw(FlawId("chalk"), ring(60, 60, 70, 70), null, FlawSource.TAILOR)
        val edited = assertIs<ClothRecord>(session.submit(ReadEdit.AddFlaw(flaw)))
        val handoff = assertIs<ManualReadHandoff.Confirmed>(session.confirm(frame, session.snapshot.stamp))
        assertEquals(frame, handoff.frame)
        assertEquals(plan.imageRef, handoff.imageRef)
        assertEquals(plan.baseGuard, handoff.baseGuard)
        assertEquals(plan.accuracyMeasured, handoff.accuracyMeasured)
        assertSame(edited, handoff.record)
        assertEquals(CaptureMode.MANUAL, handoff.record.captureMode)
        assertEquals(4, handoff.record.corrections)
        assertEquals(listOf(1.5, 2.0, 2.0, 1.0).map(::Mm), handoff.record.outline.uncertainty)
        assertEquals(List(4) { Mm(2.5) }, handoff.record.holes.single().uncertainty)
        assertEquals(edge, handoff.record.borders.single().edge)
        assertEquals(flaw, handoff.record.flaws.single())
    }

    @Test
    fun `keeps upstream refusal and rejects unmatched or unusable metric input`() {
        val refused = Refused(SpokenText("audit_failed"), SpokenText("retake"))
        assertSame(refused, assertIs<ManualReadOpen.Rejected>(reader.open(still, refused, null, repeat)).refusal)
        assertSame(refused, assertIs<ManualReadOpen.Rejected>(reader.open(refused, plan, raster, repeat)).refusal)
        assertIs<ManualReadOpen.Rejected>(reader.open(still, plan, null, repeat))
        assertIs<ManualReadOpen.Rejected>(reader.open(still, plan.copy(mmPerPx = 1.0), raster, repeat))
        assertIs<ManualReadOpen.Rejected>(reader.open(still, plan.copy(baseGuard = Mm(Double.NaN)), raster, repeat))
        assertIs<ManualReadOpen.Rejected>(reader.open(still, plan.copy(partial = true), raster, repeat))
        val invalid = listOf(
            raster.copy(frame = frame.copy(capture = CaptureId("another-capture"))),
            raster.copy(frame = frame.copy(survey = SurveyId("another-survey"))),
            raster.copy(sourceImageRef = FileRef("other-source.jpg")),
            raster.copy(imageRef = FileRef("other-raster.jpg")),
            raster.copy(left = Mm(1.0)),
            raster.copy(heightPx = 279),
            raster.copy(top = Mm(Double.NaN)),
        )
        for (candidate in invalid) {
            assertIs<ManualReadOpen.Rejected>(reader.open(still, plan, candidate, repeat))
        }
    }

    @Test
    fun `invalid edits preserve accepted snapshot while stale frame retires it`() {
        val session = open()
        val initial = session.snapshot.stamp
        val accepted = assertIs<ClothRecord>(session.submit(trace, scales))
        val current = session.snapshot.stamp
        assertIs<Refused>(session.submit(ReadEdit.ReplaceOutline(ring(-1, 0, 20, 20)), scales))
        assertIs<Refused>(session.apply(frame, current, ManualCoordinates.IMAGE_PIXELS, trace, scales))
        assertSame(accepted, session.snapshot.result)
        assertSame(current, session.snapshot.stamp)
        assertIs<ManualReadHandoff.Rejected>(session.confirm(frame, initial))
        assertIs<ManualReadHandoff.Rejected>(open().confirm(frame, current))
        assertIs<ManualReadHandoff.Rejected>(session.confirm(frame.copy(survey = SurveyId("changed")), current))
        assertIs<Refused>(session.snapshot.result)
        assertIs<ManualReadHandoff.Rejected>(session.confirm(frame, session.snapshot.stamp))
        assertIs<Refused>(session.submit(trace, scales))
    }

    @Test
    fun `another capture on the same survey retires the old edit session`() {
        val session = open()
        assertIs<ClothRecord>(session.submit(trace, scales))
        val nextFrame = frame.copy(capture = CaptureId("next-still"))
        val refusal = assertIs<Refused>(
            session.apply(nextFrame, session.snapshot.stamp, ManualCoordinates.TABLE_MILLIMETRES, trace, scales),
        )
        assertEquals(SpokenText("manual_read.stale_frame"), refusal.cause)
        val rejected = assertIs<ManualReadHandoff.Rejected>(session.confirm(frame, session.snapshot.stamp))
        assertSame(refusal, rejected.refusal)
    }

    @Test
    fun `partial coverage stays partial and cannot confirm an unclassified border edge`() {
        val partialStill = still.copy(partial = PartialDeclaration(setOf(TableSide.LEFT)))
        val partialCoverage = ring(20, 20, 180, 120)
        val partialPlan = plan.copy(partial = true)
        val started = reader.open(partialStill, partialPlan, raster.copy(partialCoverage = partialCoverage), repeat)
        val session = assertIs<ManualReadOpen.Opened>(started).session
        assertIs<ManualReadOpen.Rejected>(reader.open(partialStill, partialPlan, raster, repeat))
        assertIs<ManualReadOpen.Rejected>(
            reader.open(partialStill, partialPlan, raster.copy(partialCoverage = coverage), repeat),
        )
        assertIs<Refused>(session.submit(trace, scales))
        assertIs<ClothRecord>(session.submit(ReadEdit.ReplaceOutline(partialCoverage), scales))
        assertIs<Refused>(session.submit(ReadEdit.ConfirmBorder(session.snapshot.edges.first().id, Mm(5.0))))
        val confirmed = assertIs<ManualReadHandoff.Confirmed>(session.confirm(frame, session.snapshot.stamp))
        assertEquals(true, confirmed.record.partial)
        session.close()
        assertIs<ManualReadHandoff.Rejected>(session.confirm(frame, session.snapshot.stamp))
    }

    private val reader = ManualClothReader()
    private val repeat = ManualRepeatChoice.IRREGULAR

    private fun open() = assertIs<ManualReadOpen.Opened>(reader.open(still, plan, raster, repeat)).session

    private fun ManualReadSession.submit(edit: ReadEdit, scales: List<Double>? = null) =
        apply(frame, snapshot.stamp, ManualCoordinates.TABLE_MILLIMETRES, edit, scales)

    private fun ring(left: Int, bottom: Int, right: Int, top: Int) = Polygon(
        listOf(left to bottom, right to bottom, right to top, left to top).map { (x, y) ->
            PointMm(Mm(x.toDouble()), Mm(y.toDouble()))
        },
    )
}
