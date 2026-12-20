package com.onelastcut.app

import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.SolvePiece
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.model.VerdictKind
import com.onelastcut.core.solver.BitLayoutSolver
import com.onelastcut.vision.reading.ClassicMatPoint
import com.onelastcut.vision.reading.ClassicMatResult
import com.onelastcut.vision.reading.ClassicMatSegmenter
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.roundToLong
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test

/**
 * L6 replay on the JVM: rectified stills in testdata/replay go through the classic mat reader and the flat solver
 * to a verdict. Every row must reproduce both the verdict and its proof; a refusal or Unresolved is a failure.
 */
class ReplayHarnessTest {
    @Test
    fun `every recorded still replays to its recorded verdict and proof`() = runBlocking<Unit> {
        val rows = cases()
        assertTrue(rows.isNotEmpty(), "No replay cases found")
        val failures = rows.mapNotNull { case ->
            val actual = replay(case)
            val expected = "${case.verdict}/${case.proof}"
            "${case.still}: expected $expected, got $actual".takeIf { actual != expected }
        }
        assertEquals(emptyList(), failures)
    }

    @Test
    fun `a still with no cloth is refused, never read as a fit or a no fit`() = runBlocking<Unit> {
        val blank = IntArray(300 * 300) { 0x232323 }
        val result = ClassicMatSegmenter.segment(300, 300, blank, matPresent = true)
        assertTrue(result is ClassicMatResult.Refusal, "Got $result")
    }

    private data class Case(
        val still: String,
        val panels: Int,
        val panelMm: Long,
        val guardMm: Long,
        val gapMm: Long,
        val gridMm: Long,
        val verdict: VerdictKind,
        val proof: Proof,
    )

    private suspend fun replay(case: Case): String {
        val image = ImageIO.read(File(replayDir(), "stills/${case.still}.png"))
            ?: return "UNREADABLE_IMAGE"
        val rgb = image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
        val outline = when (val read = ClassicMatSegmenter.segment(image.width, image.height, rgb, matPresent = true)) {
            is ClassicMatResult.Outline -> read
            is ClassicMatResult.Refusal -> return "READ_REFUSED(${read::class.simpleName})"
        }
        val cloth = polygon(outline.outer)
        val holes = outline.holes.map(::polygon)
        val guard = Um(case.guardMm * UM_PER_MM)
        val side = case.panelMm * UM_PER_MM
        val square = PolygonUm(
            listOf(0L to 0L, side to 0L, side to side, 0L to side).map { (x, y) -> PointUm(Um(x), Um(y)) },
        )
        val problem = Problem(
            cloth = cloth,
            holes = holes,
            edgeGuard = List(cloth.vertices.size + holes.sumOf { it.vertices.size }) { guard },
            flaws = emptyList(),
            bands = emptyList(),
            repeat = PrintRepeat.None,
            pieces = List(case.panels) { i ->
                SolvePiece(PieceId("panel-$i"), square, setOf(Turn.DEG_0), emptyList(), null, null)
            },
            pieceGap = Um(case.gapMm * UM_PER_MM),
            grid = Um(case.gridMm * UM_PER_MM),
            links = emptyList(),
        )
        val verdict = BitLayoutSolver().decide(problem, Budget(10_000, 2_000_000))
        val kind = when (verdict) {
            is Verdict.Fits -> VerdictKind.FITS
            is Verdict.FitsWithJoin -> VerdictKind.FITS_WITH_JOIN
            is Verdict.Tight -> VerdictKind.TIGHT
            is Verdict.NoFit -> VerdictKind.NO_FIT
            is Verdict.Unresolved -> VerdictKind.UNRESOLVED
        }
        return "$kind/${verdict.basis.proof}"
    }

    private fun polygon(points: List<ClassicMatPoint>) = PolygonUm(
        points.map { PointUm(Um((it.x.value * UM_PER_MM).roundToLong()), Um((it.y.value * UM_PER_MM).roundToLong())) },
    )

    private fun cases(): List<Case> {
        val lines = File(replayDir(), "cases.csv").readLines().filter { it.isNotBlank() }
        val header = lines.first().split(',')
        return lines.drop(1).map { line ->
            val cell = header.zip(line.split(',').map(String::trim)).toMap()
            Case(
                still = cell.getValue("still"),
                panels = cell.getValue("panels").toInt(),
                panelMm = cell.getValue("panel_mm").toLong(),
                guardMm = cell.getValue("guard_mm").toLong(),
                gapMm = cell.getValue("gap_mm").toLong(),
                gridMm = cell.getValue("grid_mm").toLong(),
                verdict = VerdictKind.valueOf(cell.getValue("verdict")),
                proof = Proof.valueOf(cell.getValue("proof")),
            )
        }
    }

    private fun replayDir(): File = generateSequence(File(System.getProperty("user.dir")).absoluteFile) {
        it.parentFile
    }
        .map { File(it, "testdata/replay") }
        .first { it.isDirectory }

    private companion object {
        const val UM_PER_MM = 1_000L
    }
}
