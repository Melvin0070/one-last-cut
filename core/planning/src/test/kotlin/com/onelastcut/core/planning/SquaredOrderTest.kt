package com.onelastcut.core.planning

import com.onelastcut.core.drafting.TapeGuideResult
import com.onelastcut.core.drafting.TemplateDrafter
import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.coversWithClearance
import com.onelastcut.core.geometry.isSeparatedFrom
import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.LayoutSolver
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.SearchBasis
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking

class SquaredOrderTest {
    private val blouse = TemplateDrafter.bundledPlainDartedBlouse()
    private val planner = OrderPlanner(blouse, studioSettings)

    private fun stock(cloth: MeasuredCloth): SquaredStock {
        val squared = squared(cloth)
        return SquaredStock(squared, studioGuard, assertIs<ChalkFraming.Ready>(chalkFrame(squared)).frame)
    }

    private suspend fun OrderPlanner.first(stock: SquaredStock) =
        assertIs<PlanOutcome.Decided>(plan(stock, sizeM()).last().options.first().outcome)

    private fun box(left: Long, top: Long, right: Long, bottom: Long, doubt: Long) =
        MeasuredRing(boxRing(left * MM, top * MM, right * MM, bottom * MM), List(4) { Um(doubt * MM) })

    @Test
    fun `a blouse on a tilted ragged photographed cloth is safe on the real cloth even after chalking`() =
        runBlocking<Unit> {
            val random = Random(41)
            val real = raggedCloth(1_900 * MM, 1_250 * MM, 3 * MM, 8 * MM, random).lying(1.2, 30 * MM, 20 * MM)
            val slit = boxRing(900 * MM, 300 * MM, 904 * MM, 360 * MM).lying(1.2, 30 * MM, 20 * MM)
            val doubt = 3 * MM
            val cloth = measured(real.readWithin(doubt, random), doubt, grainAt(1.2))
                .copy(avoid = listOf(MeasuredRing(slit.readWithin(doubt, random), List(4) { Um(doubt) })))
            val stock = stock(cloth)
            val decided = planner.first(stock)
            val fit = assertIs<Verdict.Fits>(decided.verdict)
            assertEquals(planner.problems(stock, sizeM())?.inner, decided.problem)
            val placed = assertNotNull(planner.replayFit(stock, sizeM(), fit))
            assertEquals(4, placed.size)
            val frame = stock.cloth.frame
            fun onTable(ring: PolygonUm) =
                ringOf(*ring.vertices.map { it.x.value * frame.d to it.y.value * frame.d }.toTypedArray())
            val kept = Um((studioGuard.value + assertNotNull(stock.chalk).reserve.value) * frame.d)
            for (piece in placed) {
                val cut = PolygonRegionUm(frame.scaled(piece.cutLine))
                assertTrue(PolygonRegionUm(onTable(real)).coversWithClearance(cut, kept), "${piece.id}")
                assertTrue(PolygonRegionUm(onTable(slit)).isSeparatedFrom(cut, kept), "${piece.id} on the slit")
            }
        }

    @Test
    fun `cloth too small whatever its edges is no fit and names a size of the outer rectangle`() = runBlocking<Unit> {
        val stock = stock(measured(boxRing(0, 0, 950 * MM, 500 * MM), 3 * MM))
        val decided = planner.first(stock)
        assertEquals(Proof.NONE_ANYWHERE, assertIs<Verdict.NoFit>(decided.verdict).basis.proof)
        assertEquals(PlanRoute.SIZE, decided.route)
        assertEquals(planner.problems(stock, sizeM())?.outer, decided.problem)
    }

    @Test
    fun `a miss that only the squaring or the chalk explains is undecided`() = runBlocking<Unit> {
        // Proven too small inside, while the outer rectangle still has room for a layout.
        val asked = mutableListOf<Problem>()
        val search = object : LayoutSolver {
            override suspend fun decide(problem: Problem, budget: Budget): Verdict {
                asked += problem
                val inside = problem.cloth.vertices.first().x.value == 0L
                val basis = SearchBasis(
                    problem.grid, setOf(Turn.DEG_0), problem.edgeGuard.first(), problem.pieceGap,
                    if (inside) Proof.NONE_ANYWHERE else Proof.NONE_ON_GRID, 0, 1, 1,
                )
                return if (inside) Verdict.NoFit(basis, emptyList()) else Verdict.Tight(basis, emptyList())
            }
        }
        val stock = stock(measured(boxRing(0, 0, 1_000 * MM, 900 * MM), 3 * MM))
        val decided = OrderPlanner(blouse, studioSettings, FlatDecision(search, null)).first(stock)
        assertContains(assertIs<Verdict.Unresolved>(decided.verdict).reason, TOO_TIGHT_ON_SQUARED_CLOTH)
        assertEquals(planner.problems(stock, sizeM())?.let { listOf(it.inner, it.outer) }, asked)
    }

    @Test
    fun `an area to avoid blocks a fit but never proves that none exists`() = runBlocking<Unit> {
        val plain = squared(measured(boxRing(0, 0, 1_800 * MM, 1_300 * MM)))
        // The whole cloth lies in the box, though the damage in it may be a hairline.
        val boxed = measured(boxRing(0, 0, 1_800 * MM, 1_300 * MM))
            .copy(avoid = listOf(box(10, 10, 1_790, 1_290, 3)))
        assertIs<Verdict.Fits>(planner.first(SquaredStock(plain, studioGuard, null)).verdict)
        assertIs<Verdict.Unresolved>(planner.first(SquaredStock(squared(boxed), studioGuard, null)).verdict)
    }

    @Test
    fun `an exact rectangle with touchable edges answers as the tape rectangle does`() = runBlocking<Unit> {
        for ((length, width) in listOf(1_800L to 1_300L, 950L to 800L)) {
            val stock = SquaredStock(
                squared(measured(boxRing(0, 0, length * MM, width * MM))), studioGuard, null,
            )
            val taped = assertIs<PlanOutcome.Decided>(
                planner.plan(cloth(length, width), sizeM()).last().options.first().outcome,
            )
            val photographed = planner.first(stock)
            assertEquals(taped.problem, photographed.problem)
            assertEquals(taped.verdict::class, photographed.verdict::class)
            assertEquals((taped.verdict as? Verdict.Fits)?.layout, (photographed.verdict as? Verdict.Fits)?.layout)
        }
    }

    @Test
    fun `a stored fit is refused on another cloth, another order or a moved piece`() = runBlocking<Unit> {
        val stock = stock(measured(boxRing(0, 0, 1_800 * MM, 1_300 * MM), 3 * MM))
        val fit = assertIs<Verdict.Fits>(planner.first(stock).verdict)
        assertNotNull(planner.replayFit(stock, sizeM(), fit))
        assertNull(planner.replayFit(stock(measured(boxRing(0, 0, 900 * MM, 800 * MM), 3 * MM)), sizeM(), fit))
        assertNull(planner.replayFit(stock, sizeM(sleeve = 12.0, changes = mapOf("B" to 44.0)), fit))
        val poses = fit.layout.placements
        val moved = poses.drop(1) + poses.first().copy(at = um(0, 0))
        assertNull(planner.replayFit(stock, sizeM(), fit.copy(layout = fit.layout.copy(placements = moved))))
    }

    @Test
    fun `marks from the chalk lines keep the guard on the measured outline after rounding and chalking`() =
        runBlocking<Unit> {
            val random = Random(77)
            val real = raggedCloth(1_850 * MM, 1_280 * MM, 2 * MM, 6 * MM, random).lying(-0.8, 0, 0)
            val stock = stock(measured(real.readWithin(3 * MM, random), 3 * MM, grainAt(-0.8)))
            val fit = assertIs<Verdict.Fits>(planner.first(stock).verdict)
            val guide = assertIs<TapeGuideResult.Ready>(planner.tapeGuide(stock, sizeM(), fit))
            val kept = Um(studioGuard.value + assertNotNull(stock.chalk).reach.value)
            assertEquals(4, guide.markedCuts.size)
            for ((piece, cut) in guide.markedCuts) assertTrue(stock.cloth.clearsMeasuredCloth(cut, kept), "$piece")
            val poses = fit.layout.placements
            val moved = poses.drop(1) + poses.first().copy(at = um(0, 0))
            val wrong = fit.copy(layout = fit.layout.copy(placements = moved))
            assertIs<TapeGuideResult.Refused>(planner.tapeGuide(stock, sizeM(), wrong))
        }

    @Test
    fun `planned fits on many photographed cloths can all be marked`() = runBlocking<Unit> {
        val random = Random(5)
        repeat(20) { index ->
            val degrees = random.nextDouble(-1.2, 1.2)
            val real = raggedCloth(
                random.nextLong(1_300, 2_000) * MM, random.nextLong(1_050, 1_400) * MM, 2 * MM, 6 * MM, random,
            ).lying(degrees, 0, 0)
            val stock = stock(measured(real.readWithin(3 * MM, random), 3 * MM, grainAt(degrees)))
            val fit = assertIs<Verdict.Fits>(planner.first(stock).verdict, "case $index")
            assertIs<TapeGuideResult.Ready>(planner.tapeGuide(stock, sizeM(), fit), "case $index")
        }
    }
}
