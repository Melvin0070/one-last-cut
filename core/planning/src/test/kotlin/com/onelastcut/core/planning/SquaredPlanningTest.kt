package com.onelastcut.core.planning

import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.coversWithClearance
import com.onelastcut.core.geometry.isSeparatedFrom
import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.FoldMark
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.LineUm
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.SolvePiece
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.solver.BitLayoutSolver
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class SquaredPlanningTest {
    private val solver = BitLayoutSolver()
    private val budget = Budget(60_000, 200_000)
    private val guard = Um(5 * MM)
    private val gap = Um(3 * MM)
    private val grid = Um(5 * MM)

    private fun prepare(cloth: MeasuredCloth, vararg pieces: SolvePiece) =
        squaredProblems(squared(cloth), pieces.toList(), guard, gap, grid)

    private suspend fun solve(problems: SquaredProblems): Verdict {
        val inner = solver.decide(problems.inner, budget)
        val outer = if (inner is Verdict.Fits) null else solver.decide(problems.outer, budget)
        return squaredVerdict(problems, inner, outer)
    }

    @Test
    fun `a tilted ragged photographed cloth fits and every cut is safe on the real cloth`() = runBlocking<Unit> {
        val random = Random(16)
        var holed = 0
        repeat(12) { index ->
            val degrees = random.nextDouble(-180.0, 180.0)
            val dx = random.nextLong(-500, 500) * MM
            val real = raggedCloth(620 * MM, 430 * MM, 3 * MM, 6 * MM, random).lying(degrees, dx, dx / 3)
            // A slanted slit, so neither its box nor its sides line up with the grain.
            val slit = ringOf(290 * MM to 150 * MM, 320 * MM to 170 * MM, 300 * MM to 230 * MM, 270 * MM to 210 * MM)
                .lying(degrees, dx, dx / 3)
            val stain = boxRing(400 * MM, 20 * MM, 410 * MM, 30 * MM).lying(degrees, dx, dx / 3)
            val doubt = 2 * MM
            val cloth = measured(
                real.readWithin(doubt, random), doubt, grainAt(degrees + random.nextDouble(-0.2, 0.2)),
                holes = listOf(slit.readWithin(doubt, random)), flaws = listOf(stain),
            )
            val problems = prepare(cloth, panel("back", 230 * MM, 300 * MM), panel("sleeve", 200 * MM, 280 * MM))
            val fit = assertIs<Verdict.Fits>(solve(problems), "case $index")
            assertEquals(Proof.SAFE_LAYOUT, fit.basis.proof)
            val frame = problems.cloth.frame
            fun PolygonUm.onTable() = PolygonUm(vertices.map { um(it.x.value * frame.d, it.y.value * frame.d) })
            val realCloth = PolygonRegionUm(real.onTable(), listOf(slit.onTable()))
            val apart = Um(guard.value * frame.d)
            for (placement in fit.layout.placements) {
                val piece = problems.inner.pieces.single { it.id == placement.pieceId }
                val at = placement.at
                val cut = PolygonRegionUm(
                    frame.scaled(
                        PolygonUm(piece.cutLine.vertices.map { um(it.x.value + at.x.value, it.y.value + at.y.value) }),
                    ),
                )
                assertTrue(realCloth.coversWithClearance(cut, apart), "case $index: ${piece.id} breaks the guard")
                assertTrue(PolygonRegionUm(stain.onTable()).isSeparatedFrom(cut, apart), "case $index: on the stain")
                holed++
            }
        }
        assertEquals(24, holed)
    }

    /** 200 mm of cloth at every x, but sliding 20 mm across over its length. Mirrored in tools/oracle/test_oracle.py. */
    private val sliding = measured(
        ringOf(0L to 0L, 600 * MM to 20 * MM, 600 * MM to 220 * MM, 0L to 200 * MM),
        uncertainty = MM,
    )

    @Test
    fun `a miss on the inner rectangle is never no fit`() = runBlocking<Unit> {
        // The oracle finds this layout on the measured cloth, one panel lower than the other. No rectangle holds it.
        val problems = prepare(sliding, panel("left", 100 * MM, 178 * MM), panel("right", 100 * MM, 178 * MM))
        val inner = assertIs<Verdict.NoFit>(solver.decide(problems.inner, budget))
        val outer = solver.decide(problems.outer, budget)
        assertTrue(outer is Verdict.Fits || outer is Verdict.Tight, "$outer")
        for (generous in listOf(outer, null)) {
            val verdict = assertIs<Verdict.Unresolved>(squaredVerdict(problems, inner, generous))
            assertEquals(Proof.INCOMPLETE, verdict.basis.proof)
            assertContains(verdict.reason, TOO_TIGHT_ON_SQUARED_CLOTH)
        }
    }

    @Test
    fun `the outer rectangle proves no fit and its own layouts prove nothing`() = runBlocking<Unit> {
        val tooTall = prepare(sliding, panel("tall", 100 * MM, 230 * MM))
        assertEquals(Proof.NONE_ANYWHERE, assertIs<Verdict.NoFit>(solve(tooTall)).basis.proof)

        val between = prepare(sliding, panel("wide", 500 * MM, 190 * MM))
        assertIs<Verdict.Unresolved>(solve(between))
        val timedOut = solver.decide(between.inner, Budget(0, 0))
        assertIs<Verdict.Unresolved>(squaredVerdict(between, timedOut, solver.decide(between.outer, budget)))
    }

    @Test
    fun `a squared fit lands where the oracle accepts it on the measured cloth`() = runBlocking<Unit> {
        val problems = prepare(sliding, panel("panel", 400 * MM, 150 * MM))
        val fit = assertIs<Verdict.Fits>(solve(problems))
        assertEquals(um(LATTICE, LATTICE), fit.layout.placements.single().at)
        assertEquals(um(MM, 21 * MM), problems.cloth.frame.toMeasured(um(0, 0)))
    }

    @Test
    fun `a layout that is not safe on the measured cloth is not decided`() = runBlocking<Unit> {
        val problems = prepare(sliding, panel("panel", 400 * MM, 150 * MM))
        val fit = assertIs<Verdict.Fits>(solve(problems))
        val placement = fit.layout.placements.single()
        for (tampered in listOf(
            placement.copy(at = um(0, LATTICE)),
            placement.copy(at = um(-900 * MM, LATTICE)),
            placement.copy(turn = Turn.DEG_180),
            placement.copy(mirrored = true),
            placement.copy(pieceId = PieceId("other")),
        )) {
            val wrong = fit.copy(layout = fit.layout.copy(placements = listOf(tampered)))
            assertIs<Verdict.Unresolved>(squaredVerdict(problems, wrong, null))
        }
        val twice = fit.copy(layout = fit.layout.copy(placements = listOf(placement, placement)))
        assertIs<Verdict.Unresolved>(squaredVerdict(problems, twice, null))
    }

    @Test
    fun `a hole proves no fit only by the part that is certainly missing`() = runBlocking<Unit> {
        val outline = boxRing(0, 0, 400 * MM, 400 * MM)
        val hole = boxRing(160 * MM, 160 * MM, 240 * MM, 240 * MM)
        val large = panel("large", 300 * MM, 300 * MM)
        assertIs<Verdict.Fits>(solve(prepare(measured(outline), large)))
        assertIs<Verdict.NoFit>(solve(prepare(measured(outline, MM, holes = listOf(hole)), large)))
        // Forty millimetres of doubt leaves nothing of the hole that is certain.
        val doubtful = measured(outline).copy(holes = listOf(MeasuredRing(hole, List(4) { Um(40 * MM) })))
        assertIs<Verdict.Unresolved>(solve(prepare(doubtful, large)))
    }

    @Test
    fun `an exact rectangle keeps the ordinary verdicts`() = runBlocking<Unit> {
        val cloth = measured(boxRing(0, 0, 400 * MM, 400 * MM))
        val tight = prepare(cloth, panel("p", 388 * MM, 388 * MM))
        assertIs<Verdict.Tight>(squaredVerdict(tight, solver.decide(tight.inner, budget), null))
        val miss = prepare(cloth, panel("p", 420 * MM, 100 * MM))
        assertIs<Verdict.NoFit>(squaredVerdict(miss, solver.decide(miss.inner, budget), null))
    }

    @Test
    fun `flaws at the ten millimetre guard of an unmeasured phone are planned around`() = runBlocking<Unit> {
        val stain = ringOf(200 * MM to 190 * MM, 210 * MM to 200 * MM, 200 * MM to 210 * MM, 190 * MM to 200 * MM)
        val cloth = squared(measured(boxRing(0, 0, 400 * MM, 400 * MM), flaws = listOf(stain)))
        val problems = squaredProblems(cloth, listOf(panel("p", 130 * MM, 300 * MM)), Um(10 * MM), gap, grid)
        assertTrue(problems.inner.flaws.single().vertices.size in 3..128)
        assertIs<Verdict.Fits>(solve(problems))
    }

    @Test
    fun `grown obstacles cover the true offset and certain ones stay within it`() {
        val random = Random(9)
        repeat(60) {
            val distance = random.nextLong(1, 12 * MM)
            val source = boxRing(0, 0, random.nextLong(1, 40) * MM, random.nextLong(1, 40) * MM)
                .lying(random.nextDouble(0.0, 90.0), 0, 0)
            val grown = PolygonRegionUm(source.grownAtLeast(distance))
            assertTrue(grown.coversWithClearance(PolygonRegionUm(source), Um(distance)))
            val box = Box(0, 0, random.nextLong(1, 40) * MM, random.nextLong(1, 40) * MM)
            val part = box.grownAtMost(distance)
            assertTrue(PolygonRegionUm(box.ring().grownAtLeast(distance)).coversWithClearance(PolygonRegionUm(part)))
        }
    }

    @Test
    fun `a tilted cloth folds down its squared centre and both layers are safe on the measured cloth`() =
        runBlocking<Unit> {
            val random = Random(5)
            val real = raggedCloth(500 * MM, 400 * MM, 2 * MM, 4 * MM, random).lying(23.0, 90 * MM, 40 * MM)
            // Not square to the grain: the fold search alone refuses such a flaw.
            val stain = ringOf(440 * MM to 20 * MM, 450 * MM to 25 * MM, 445 * MM to 35 * MM).lying(
                23.0, 90 * MM,
                40 * MM,
            )
            val cloth = squared(measured(real.readWithin(MM, random), MM, grainAt(23.0), flaws = listOf(stain)))
            val crease = LineUm(um(0, 0), um(300 * MM, 0))
            val half = SolvePiece(
                PieceId("back"), boxRing(0, -150 * MM, 300 * MM, 0), setOf(Turn.DEG_0), emptyList(),
                FoldMark(crease, listOf(cloth.centreCrease)), null,
            )
            val problems = squaredProblems(cloth, listOf(half), guard, gap, grid)
            val found = assertIs<PhysicalFoldSearch.Verified>(
                searchPhysicalFold(problems, FoldScheme.LENGTHWISE, Um(3 * MM), budget),
            )
            val cut = found.zones.single().placements.single().cut.unfoldedCutLine
            assertTrue(cloth.clearsMeasuredCloth(cut, guard))
            assertEquals(cloth.centreCrease.from.y, found.zones.single().crease.from.y)

            val tooDeep = half.copy(cutLine = boxRing(0, -195 * MM, 300 * MM, 0))
            assertEquals(
                PhysicalFoldSearch.Warning(LengthwiseFoldLayout.Reason.NO_WITNESS),
                searchPhysicalFold(
                    squaredProblems(cloth, listOf(tooDeep), guard, gap, grid),
                    FoldScheme.LENGTHWISE, Um(3 * MM), budget,
                ),
            )
        }

    private companion object {
        const val LATTICE = 10 * MM
    }
}
