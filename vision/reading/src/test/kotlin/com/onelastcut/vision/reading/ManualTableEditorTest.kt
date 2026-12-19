package com.onelastcut.vision.reading

import com.onelastcut.core.model.CaptureId
import com.onelastcut.core.model.CaptureMode
import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.Flaw
import com.onelastcut.core.model.FlawId
import com.onelastcut.core.model.FlawSource
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.Polygon
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.ReadEdit
import com.onelastcut.core.model.Refused
import com.onelastcut.core.model.SurveyId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ManualTableEditorTest {
    private val frame = ManualFrameId(CaptureId("capture-a"), SurveyId("survey-a"))
    private val hull = ring(-50 to -40, 250 to -40, 250 to 160, -50 to 160)
    private val outline = ring(-20 to -10, 180 to -10, 180 to 120, -20 to 120)
    private val hole = ring(5 to 30, 25 to 30, 25 to 50, 5 to 50)
    private val flaw = Flaw(FlawId("chalk"), ring(50 to 70, 60 to 70, 55 to 85), "snag", FlawSource.TAILOR)

    @Test
    fun `accepted edits preserve table millimetres and derive independent widths and uncertainty`() {
        val editor = editor(partial = true)
        assertIs<Refused>(editor.snapshot.result)
        val traced = assertIs<ClothRecord>(editor.submit(ReadEdit.ReplaceOutline(outline), listOf(0.25, 1.5, 2.0, 0.5)))
        assertEquals(outline.vertices, traced.outline.vertices)
        assertEquals(listOf(1.5, 2.0, 2.0, 1.0).map(::Mm), traced.outline.uncertainty)
        assertIs<ClothRecord>(editor.submit(ReadEdit.AddHole(hole), List(4) { 0.5 }))
        assertIs<ClothRecord>(editor.submit(ReadEdit.ConfirmBorder(editor.snapshot.edges.first().id, Mm(12.0))))
        val record = assertIs<ClothRecord>(editor.submit(ReadEdit.AddFlaw(flaw)))
        assertEquals(hole.vertices, record.holes.single().vertices)
        assertEquals(List(4) { Mm(1.0) }, record.holes.single().uncertainty)
        assertEquals(ring(-20 to -10, 180 to -10, 180 to 2, -20 to 2), record.borders.single().band)
        assertEquals(Mm(12.0), record.borders.single().width)
        assertTrue(record.borders.single().confirmed)
        assertEquals(flaw, record.flaws.single())
        assertEquals(4, record.corrections)
        assertEquals(CaptureMode.MANUAL, record.captureMode)
        assertEquals(PrintRepeat.Irregular, record.repeat)
        assertNull(record.tableToCloth)
        assertTrue(record.partial)
    }

    @Test
    fun `bad units topology and obstacle conflicts refuse without mutating accepted data`() {
        val editor = editor()
        val replace = ReadEdit.ReplaceOutline(outline)
        assertIs<Refused>(editor.submit(replace, scales(), coordinates = ManualCoordinates.IMAGE_PIXELS))
        assertIs<Refused>(editor.submit(replace, scales(), coordinates = ManualCoordinates.TABLE_MICROMETRES))
        assertIs<Refused>(editor.submit(replace, listOf(1.0)))
        assertIs<Refused>(editor.submit(replace, listOf(1.0, Double.NaN, 2.0, 2.0)))
        val invalidRings = listOf(
            ring(0 to 0, 100 to 70, 0 to 70, 60 to 0),
            ring(0 to 0, 50 to 0, 20 to 0, 50 to 50, 0 to 50),
            ring(0 to 0, 50 to 0, 100 to 0),
            ring(0 to 0, 100 to 0, 100 to 50, 0 to 0),
            ring(0 to 0, 251 to 0, 100 to 50),
            Polygon(listOf(PointMm(Mm(Double.POSITIVE_INFINITY), Mm(0.0)), p(2, 2), p(2, 5))),
        )
        for (invalid in invalidRings) {
            assertIs<Refused>(editor.submit(ReadEdit.ReplaceOutline(invalid), List(invalid.vertices.size) { 1.0 }))
        }
        assertIs<ClothRecord>(editor.submit(replace, scales()))
        assertIs<Refused>(editor.submit(ReadEdit.AddHole(ring(-20 to 5, 0 to 5, 0 to 25, -20 to 25)), scales()))
        assertIs<ClothRecord>(editor.submit(ReadEdit.AddHole(hole), scales()))
        assertIs<Refused>(editor.submit(ReadEdit.AddHole(ring(10 to 35, 15 to 35, 15 to 40, 10 to 40)), scales()))
        assertIs<Refused>(editor.submit(ReadEdit.AddFlaw(flaw.copy(source = FlawSource.MODEL))))
        assertIs<Refused>(editor.submit(ReadEdit.ConfirmBorder(editor.snapshot.edges.first().id, Mm(141.0))))
        val good = assertIs<ClothRecord>(editor.submit(ReadEdit.AddFlaw(flaw)))
        assertEquals(3, good.corrections)
        assertEquals(listOf(hole.vertices), good.holes.map { it.vertices })
        assertEquals(emptyList(), good.borders)
    }

    @Test
    fun `a ring cannot bridge a concave notch even when all its vertices are inside`() {
        val editor = editor()
        val concave = ring(0 to 0, 140 to 0, 140 to 100, 80 to 100, 80 to 30, 40 to 30, 40 to 100, 0 to 100)
        assertIs<ClothRecord>(editor.submit(ReadEdit.ReplaceOutline(concave), List(8) { 1.0 }))
        assertIs<Refused>(editor.submit(ReadEdit.AddHole(ring(20 to 60, 100 to 60, 100 to 80, 20 to 80)), scales()))
    }

    @Test
    fun `old stamps and edge ids never retarget new geometry`() {
        val editor = editor()
        editor.submit(ReadEdit.ReplaceOutline(outline), scales())
        val old = editor.snapshot
        editor.submit(ReadEdit.ReplaceOutline(ring(0 to 0, 180 to 0, 180 to 120, 0 to 120)), scales())
        assertIs<Refused>(editor.submit(ReadEdit.AddHole(hole), scales(), stamp = old.stamp))
        assertIs<Refused>(editor.submit(ReadEdit.ConfirmBorder(old.edges.first().id, Mm(7.0))))
        val otherFrame = frame.copy(capture = CaptureId("capture-b"))
        assertIs<Refused>(editor.submit(ReadEdit.SetOneWay(true), currentFrame = otherFrame))
        assertIs<Refused>(editor.submit(ReadEdit.SetOneWay(true)))
        val other = editor()
        assertIs<Refused>(other.submit(ReadEdit.ReplaceOutline(outline), scales(), stamp = old.stamp))
        other.close()
        assertIs<Refused>(other.submit(ReadEdit.ReplaceOutline(outline), scales()))
    }

    @Test
    fun `clockwise border offsets inward and must be removed before reshaping`() {
        val editor = editor()
        val clockwise = Polygon(outline.vertices.reversed())
        assertIs<ClothRecord>(editor.submit(ReadEdit.ReplaceOutline(clockwise), scales()))
        val edge = editor.snapshot.edges.first().id
        val record = assertIs<ClothRecord>(editor.submit(ReadEdit.ConfirmBorder(edge, Mm(10.0))))
        assertEquals(ring(-20 to 120, 180 to 120, 180 to 110, -20 to 110), record.borders.single().band)
        assertIs<Refused>(editor.submit(ReadEdit.ReplaceOutline(outline), scales()))
        assertIs<ClothRecord>(editor.submit(ReadEdit.RejectBorder(edge)))
        assertIs<ClothRecord>(editor.submit(ReadEdit.ReplaceOutline(outline), scales()))
        assertIs<Refused>(editor.submit(ReadEdit.ConfirmBorder(edge, Mm(10.0))))
    }

    @Test
    fun `rejects an invalid coverage ring and preserves obstacles across outline changes`() {
        val invalidFrame = PrecertifiedManualFrame(frame, ring(0 to 0, 20 to 20, 0 to 20, 20 to 0), false)
        val unusable = ManualTableEditor(invalidFrame, ManualRepeatChoice.PLAIN)
        assertIs<Refused>(unusable.submit(ReadEdit.ReplaceOutline(outline), scales()))
        val editor = editor()
        assertIs<ClothRecord>(editor.submit(ReadEdit.ReplaceOutline(outline), scales()))
        assertIs<ClothRecord>(editor.submit(ReadEdit.AddHole(hole), scales()))
        assertIs<ClothRecord>(editor.submit(ReadEdit.AddFlaw(flaw)))
        val smaller = ring(30 to 0, 80 to 0, 80 to 90, 30 to 90)
        assertIs<Refused>(editor.submit(ReadEdit.ReplaceOutline(smaller), scales()))
        assertIs<ClothRecord>(editor.submit(ReadEdit.RemoveHole(0)))
        assertIs<Refused>(editor.submit(ReadEdit.RemoveHole(0)))
        val changed = assertIs<ClothRecord>(editor.submit(ReadEdit.ReplaceOutline(smaller), scales()))
        assertEquals(listOf(flaw), changed.flaws)
        val cleared = assertIs<ClothRecord>(editor.submit(ReadEdit.RemoveFlaw(flaw.id)))
        assertTrue(cleared.flaws.isEmpty())
    }

    private fun editor(partial: Boolean = false) = ManualTableEditor(
        PrecertifiedManualFrame(frame, hull, partial),
        ManualRepeatChoice.IRREGULAR,
    )

    private fun ManualTableEditor.submit(
        edit: ReadEdit,
        scales: List<Double>? = null,
        coordinates: ManualCoordinates = ManualCoordinates.TABLE_MILLIMETRES,
        stamp: ManualEditStamp = snapshot.stamp,
        currentFrame: ManualFrameId = frame,
    ) = apply(currentFrame, stamp, coordinates, edit, scales)

    private fun scales() = List(4) { 1.0 }
    private fun p(x: Int, y: Int) = PointMm(Mm(x.toDouble()), Mm(y.toDouble()))
    private fun ring(vararg points: Pair<Int, Int>) = Polygon(points.map { (x, y) -> p(x, y) })
}
