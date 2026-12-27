package com.onelastcut.vision.reading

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
import com.onelastcut.core.model.ReadHints
import com.onelastcut.core.model.Refused
import com.onelastcut.core.model.SpokenText
import com.onelastcut.core.model.fakes.Canned
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class ClassicClothReaderTest {
    private val hints = ReadHints(CaptureMode.CLASSIC, previous = null, matPresent = true, plannedLayout = null)

    @Test
    fun outlineAndCutoutMoveIntoTheTableFrameWithUncertaintyOnEverySegment() {
        val record = assertIs<ClothRecord>(read())
        // Crop-local bounds 40..170 x 40..130 mm; the crop's upper-left edge is at table (1000, 800), y up.
        assertBounds(record.outline.vertices, 1040.0, 670.0, 1170.0, 760.0)
        val hole = record.holes.single()
        assertBounds(hole.vertices, 1090.0, 700.0, 1115.0, 725.0)
        for (ring in listOf(record.outline) + record.holes) {
            assertEquals(ring.vertices.size, ring.uncertainty.size)
            assertTrue(ring.uncertainty.all { it == Mm(2.5) })
        }
        assertEquals(CaptureMode.CLASSIC, record.captureMode)
        assertEquals(PrintRepeat.Irregular, record.repeat)
        assertEquals(null, record.tableToCloth)
        assertEquals(0, record.corrections)
        assertEquals(Canned.plan.partial, record.partial)
        // Flipping y reverses winding; the area must survive.
        assertEquals(11_700.0, kotlin.math.abs(area(record.outline.vertices)))
    }

    @Test
    fun theTailorMustConfirmTheMatBeforeAnyPixelIsRead() {
        var loaded = false
        val result = ClassicClothReader {
            loaded = true
            crop()
        }.read(Canned.plan, hints.copy(matPresent = false))
        assertEquals(SpokenText("classic_read.needs_mat"), assertIs<Refused>(result).cause)
        assertEquals(false, loaded)
    }

    @Test
    fun refusalsAreNamedAndNeverAFabricatedRecord() {
        val wrongMode = ClassicClothReader { crop() }.read(Canned.plan, hints.copy(mode = CaptureMode.AI))
        assertEquals(SpokenText("classic_read.wrong_mode"), assertIs<Refused>(wrongMode).cause)
        val missing = ClassicClothReader { null }.read(Canned.plan, hints)
        assertEquals(SpokenText("classic_read.raster_missing"), assertIs<Refused>(missing).cause)
        val coarse = ClassicClothReader { crop() }.read(Canned.plan.copy(mmPerPx = 1.0), hints)
        assertEquals(SpokenText("classic_read.invalid_crop"), assertIs<Refused>(coarse).cause)
        val blank = ClassicClothReader { crop { _, _ -> MAT } }.read(Canned.plan, hints)
        assertIs<Refused>(blank)
        val clipped = ClassicClothReader {
            crop { x, y ->
                if ((x in 120 until 300 && y in 70 until 270) || (x in 200 until 220 && y < 70)) CLOTH else MAT
            }
        }.read(Canned.plan, hints)
        assertEquals(SpokenText("classic_read.unsafe_shape"), assertIs<Refused>(clipped).cause)
    }

    // ClothRecord has no field for a region that awaits the tailor, so a record here would hide the slit.
    @Test
    fun aClosedSlitRefusesInsteadOfReadingAsCloth() {
        val slit = ClassicClothReader {
            crop { x, y -> if (x in 260 until 266 && y in 120 until 200) MAT else scene(x, y) }
        }.read(Canned.plan, hints)
        assertEquals(SpokenText("classic_read.unconfirmed_gaps"), assertIs<Refused>(slit).cause)
    }

    @Test
    fun sessionAppliesNonGeometricEditsAndRefusesGeometryKeepingTheRecord() = runBlocking {
        val session = ClassicClothReader { crop() }.open(Canned.plan, hints)
        val start = assertIs<ClothRecord>(session.result.value)
        val flaw = Flaw(FlawId("f"), Polygon(listOf(PointMm(Mm(1050.0), Mm(700.0)))), null, FlawSource.TAILOR)
        val flawed = assertIs<ClothRecord>(session.apply(ReadEdit.AddFlaw(flaw)))
        assertEquals(1, flawed.corrections)
        assertEquals(listOf(flaw), flawed.flaws)
        val refusedHole = session.apply(ReadEdit.RemoveHole(0))
        assertEquals(SpokenText("classic_read.edit_unsupported"), assertIs<Refused>(refusedHole).cause)
        val after = assertIs<ClothRecord>(session.result.value)
        assertSame(flawed, after)
        assertEquals(start.holes, after.holes)
        session.close()
    }

    private fun read() = ClassicClothReader { crop() }.read(Canned.plan, hints)

    private fun crop(rgb: (Int, Int) -> Int = ::scene) =
        ClassicRasterCrop(Mm(1000.0), Mm(800.0), W, H, IntArray(W * H) { rgb(it % W, it / W) })

    private fun scene(x: Int, y: Int) = when {
        x in 180 until 230 && y in 150 until 200 -> MAT
        x in 80 until 340 && y in 80 until 260 -> CLOTH
        else -> MAT
    }

    private fun area(points: List<PointMm>) = points.indices.sumOf { i ->
        val a = points[i]
        val b = points[(i + 1) % points.size]
        a.x.value * b.y.value - b.x.value * a.y.value
    } / 2

    private fun assertBounds(points: List<PointMm>, l: Double, b: Double, r: Double, t: Double) {
        assertEquals(l, points.minOf { it.x.value }, 0.0)
        assertEquals(r, points.maxOf { it.x.value }, 0.0)
        assertEquals(b, points.minOf { it.y.value }, 0.0)
        assertEquals(t, points.maxOf { it.y.value }, 0.0)
    }

    private companion object {
        const val W = 420
        const val H = 340
        const val MAT = 0x232323
        const val CLOTH = 0xa55425
    }
}
