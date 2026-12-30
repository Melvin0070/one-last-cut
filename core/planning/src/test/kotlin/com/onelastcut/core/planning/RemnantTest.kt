package com.onelastcut.core.planning

import com.onelastcut.core.drafting.TapeGuideResult
import com.onelastcut.core.drafting.TemplateDrafter
import com.onelastcut.core.geometry.OffsetResult
import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.coversWithClearance
import com.onelastcut.core.geometry.isSeparatedFrom
import com.onelastcut.core.geometry.offset
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import java.awt.geom.Area
import java.awt.geom.Path2D
import java.awt.geom.PathIterator
import kotlin.math.roundToLong
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking

/** Drawn cloths with a drawn cut taken out, read again with fresh noise. No photo and no real cloth. */
class RemnantTest {
    private val planner = OrderPlanner(TemplateDrafter.bundledPlainDartedBlouse(), studioSettings)
    private val random = Random(303)
    private val doubt = 3 * MM

    /** [real] is the cloth as it is; [stock] only what was read of it. Both lie in the table frame. */
    private inner class Job(val real: PolygonUm, val stock: SquaredStock, val fit: Verdict.Fits) {
        val marked = assertIs<TapeGuideResult.Ready>(planner.tapeGuide(stock, sizeM(), fit)).markedCuts
        val frame = stock.cloth.frame
        val turns = fit.layout.placements.associate { it.pieceId to it.turn }

        fun placed(id: PieceId) = listOf(PlacedPiece(id, marked.getValue(id)))
        fun waiting(cut: PieceId) =
            marked.filterKeys { it != cut }.map { (id, line) -> PlacedPiece(id, line) }

        fun read(holes: List<PolygonUm>, outline: PolygonUm = real) = measured(
            outline.readWithin(doubt, random), doubt, stock.cloth.measured.grain,
            holes.map {
                it.readWithin(doubt, random)
            },
        )

        fun onTable(ring: PolygonUm) = PolygonUm(ring.vertices.map(frame::toMeasured))
        fun cut(id: PieceId) = onTable(marked.getValue(id))
        fun check(piece: PieceId, now: MeasuredCloth) =
            checkRemnant(stock, emptyList(), emptyList(), placed(piece), waiting(piece), now)
    }

    private fun PolygonUm.shifted(dx: Long, dy: Long) =
        PolygonUm(vertices.map { um(it.x.value + dx * MM, it.y.value + dy * MM) })

    private fun PolygonUm.grown(by: Long) =
        assertIs<OffsetResult.Offset>(PolygonRegionUm(this).offset(Um(by * MM))).regions.single().outer

    /** Less than [doubt] from the real hole all round. Free noise on its close points would fold the ring over itself. */
    private fun PolygonUm.readClose(): PolygonUm {
        val (dx, dy) = List(2) { random.nextLong(-1_800, 1_801) }
        val traced = assertNotNull(simplifiedRing(this, Um(0), Um(300))).ring
        return PolygonUm(traced.vertices.map { um(it.x.value + dx, it.y.value + dy) }).readWithin(300, random)
    }

    private fun lessCloth(cloth: PolygonUm, parts: List<PolygonUm>): PolygonUm {
        val area = parts.fold(Area(cloth.path())) { left, part -> left.also { it.subtract(Area(part.path())) } }
        val rings = mutableListOf<MutableList<Pair<Long, Long>>>()
        val at = DoubleArray(6)
        val steps = area.getPathIterator(null)
        while (!steps.isDone) {
            when (steps.currentSegment(at)) {
                PathIterator.SEG_MOVETO -> rings += mutableListOf(at[0].roundToLong() to at[1].roundToLong())
                PathIterator.SEG_LINETO -> rings.last() += at[0].roundToLong() to at[1].roundToLong()
            }
            steps.next()
        }
        val points = rings.maxBy { it.size }.distinct()
        return ringOf(*points.toTypedArray())
    }

    private fun PolygonUm.path() = Path2D.Double().also { path ->
        vertices.forEachIndexed { i, p ->
            val (x, y) = p.x.value.toDouble() to p.y.value.toDouble()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.closePath()
    }

    private suspend fun job(width: Long = 1_900, height: Long = 1_250): Job {
        val real = raggedCloth(width * MM, height * MM, 2 * MM, 5 * MM, random).lying(0.7, 0, 0)
        val cloth = squared(measured(real.readWithin(doubt, random), doubt, grainAt(0.7)))
        val stock = SquaredStock(cloth, studioGuard, assertIs<ChalkFraming.Ready>(chalkFrame(cloth)).frame)
        val outcome = planner.plan(stock, sizeM()).last().options.first().outcome
        return Job(real, stock, assertIs(assertIs<PlanOutcome.Decided>(outcome).verdict))
    }

    @Test
    fun `a cut on its line is recognised and the rest keeps its place`() = runBlocking<Unit> {
        val job = job()
        for (id in job.marked.keys) {
            val result = job.check(id, job.read(listOf(job.cut(id))))
            val finding = assertIs<CutFinding.OnLine>(result.findings.getValue(id), "$id")
            assertTrue(maxOf(finding.outward.value, finding.inward.value) <= doubt, "$id $finding")
            assertTrue(result.room.values.none { it == PieceRoom.LOST }, "$id ${result.room}")
            assertTrue(result.explained)
            assertEquals(1, result.gone.size)
        }
    }

    @Test
    fun `a piece still in the cloth is not taken as cut`() = runBlocking<Unit> {
        val job = job()
        for (id in job.marked.keys) {
            val uncut = job.check(id, job.read(emptyList()))
            assertEquals(CutFinding.NotFound, uncut.findings.getValue(id))
            assertTrue(uncut.gone.isEmpty() && uncut.explained)
        }
    }

    @Test
    fun `a cut that opens to the edge is reported and its cloth kept clear`() = runBlocking<Unit> {
        val job = job()
        // The piece nearest the start, with a 40 mm wide way in from the short edge.
        val id = job.marked.minBy { (_, line) -> line.vertices.minOf { it.x.value } }.key
        val line = job.marked.getValue(id)
        val nearest = line.vertices.minBy { it.x.value }
        val notch = boxRing(
            -60 * MM, nearest.y.value - 20 * MM, nearest.x.value + 60 * MM, nearest.y.value + 20 * MM,
        )
        val open = lessCloth(job.real, listOf(job.onTable(notch), job.cut(id)))
        val result = job.check(id, job.read(emptyList(), open))
        assertIs<CutFinding.OffLine>(result.findings.getValue(id))
        assertTrue(result.explained)
        val left = assertIs<ClothSquaring.Squared>(job.stock.cloth.without(result.gone)).cloth
        val kept = PolygonRegionUm(open)
        val stock = SquaredStock(left, studioGuard, job.stock.chalk)
        val cut = listOf(CutPiece(id, job.turns.getValue(id)))
        val outcome = assertIs<PlanOutcome.Decided>(planner.plan(stock, sizeM(), cut).last().options.single().outcome)
        (outcome.verdict as? Verdict.Fits)?.let { fit ->
            for (piece in assertNotNull(planner.replayFit(stock, sizeM(), fit, cut))) {
                val region = PolygonRegionUm(job.onTable(piece.cutLine))
                assertTrue(kept.coversWithClearance(region, studioGuard), "${piece.id}")
            }
        }
    }

    @Test
    fun `an oversized, undersized or misplaced cut is reported, never passed`() = runBlocking<Unit> {
        val job = job()
        for (id in job.marked.keys) {
            val line = job.cut(id)
            val wide = job.check(id, job.read(listOf(line.grown(14)))).findings.getValue(id)
            assertTrue(assertIs<CutFinding.OffLine>(wide, "$id").outward.value in 10 * MM..18 * MM, "$id $wide")
            val moved = job.check(id, job.read(listOf(line.shifted(25, 0)))).findings.getValue(id)
            assertIs<CutFinding.OffLine>(moved, "$id")
            assertTrue(moved.outward.value >= 20 * MM && moved.inward.value >= 20 * MM, "$id $moved")
        }
    }

    @Test
    fun `a waiting piece whose cloth is gone is lost`() = runBlocking<Unit> {
        val job = job()
        val (first, second) = job.marked.keys.toList()
        val middle = PolygonRegionUm(job.cut(second)).outer.boundingBox().let {
            um((it.x0 + it.x1) / 2, (it.y0 + it.y1) / 2)
        }
        val (x, y) = middle.x.value to middle.y.value
        val hurt = boxRing(x - 20 * MM, y - 20 * MM, x + 20 * MM, y + 20 * MM)
        val result = job.check(first, job.read(listOf(job.cut(first), hurt)))
        assertIs<CutFinding.OnLine>(result.findings.getValue(first))
        assertEquals(PieceRoom.LOST, result.room.getValue(second))
        assertEquals(setOf(second), result.room.filterValues { it == PieceRoom.LOST }.keys)
        assertEquals(2, result.gone.size)
    }

    @Test
    fun `an earlier cut that now shows off its line takes its neighbours' places`() = runBlocking<Unit> {
        val job = job()
        var hurt = 0
        for (earlier in job.marked.keys) {
            val claimed = job.marked.keys.first { it != earlier }
            // Accepted by tape on the tailor's word, and cut 9 mm wide all round.
            val wide = job.cut(earlier).grown(9)
            val before = GoneArea(job.marked.getValue(earlier), CUTTING_ALLOWANCE, certain = true)
            val waiting = job.waiting(claimed).filter { it.id != earlier }
            val result = checkRemnant(
                job.stock, listOf(before), job.placed(earlier), job.placed(claimed), waiting,
                job.read(listOf(wide, job.cut(claimed))),
            )
            for (piece in waiting) {
                if (PolygonRegionUm(job.onTable(piece.cutLine)).isSeparatedFrom(PolygonRegionUm(wide), Um(0))) continue
                hurt++
                assertEquals(PieceRoom.LOST, result.room.getValue(piece.id), "$earlier cut into ${piece.id}")
            }
        }
        assertTrue(hurt > 0, "No neighbour was near enough")
    }

    @Test
    fun `an earlier cut off its line does not count against pieces far from it`() = runBlocking<Unit> {
        val job = job()
        var spared = 0
        for (earlier in job.marked.keys) {
            for (claimed in job.marked.keys - earlier) {
                val (from, to) = job.cut(claimed).boundingBox() to job.cut(earlier).boundingBox()
                // Off its line on the side away from the good cut, so that the two holes stay apart.
                val wide = job.cut(earlier).shifted(
                    7L * (to.x0 + to.x1).compareTo(from.x0 + from.x1),
                    7L * (to.y0 + to.y1).compareTo(from.y0 + from.y1),
                )
                val before = GoneArea(job.marked.getValue(earlier), CUTTING_ALLOWANCE, certain = true)
                val result = checkRemnant(
                    job.stock, listOf(before), job.placed(earlier), job.placed(claimed),
                    job.waiting(claimed).filter { it.id != earlier }, job.read(listOf(wide, job.cut(claimed))),
                )
                for ((id, room) in result.room) {
                    val piece = PolygonRegionUm(job.cut(id))
                    if (!piece.isSeparatedFrom(PolygonRegionUm(job.cut(earlier)), Um(60 * MM))) continue
                    if (piece.isSeparatedFrom(PolygonRegionUm(job.cut(claimed)), Um(5 * MM))) continue
                    spared++
                    assertTrue(room != PieceRoom.LOST, "$id beside $claimed, far from $earlier")
                }
            }
        }
        assertTrue(spared > 0, "No layout had a far piece beside a good cut")
    }

    @Test
    fun `a place taken as cut on the tailor's word proves nothing once the hole shows elsewhere`() = runBlocking<Unit> {
        val job = job()
        for (earlier in job.marked.keys) {
            val claimed = job.marked.keys.first { it != earlier }
            val real = job.cut(earlier).shifted(12, 12)
            val word = GoneArea(job.marked.getValue(earlier), CUTTING_ALLOWANCE, certain = true)
            val hole = real.readClose()
            val now = job.read(emptyList())
                .copy(holes = listOf(MeasuredRing(hole, List(hole.vertices.size) { Um(doubt) })))
            for (settled in listOf(false, true)) {
                val result = checkRemnant(
                    job.stock, if (settled) emptyList() else listOf(word), job.placed(earlier), job.placed(claimed),
                    emptyList(), now, if (settled) listOf(word) else emptyList(),
                )
                val proof = result.earlier.filter { it.certain }
                assertTrue(proof.isNotEmpty(), "The hole that is there still counts")
                for (area in proof) {
                    val ring = PolygonRegionUm(job.onTable(area.ring))
                    assertTrue(PolygonRegionUm(real.grown(5)).coversWithClearance(ring, Um(0)), "$earlier")
                }
            }
        }
    }

    @Test
    fun `an opening the reading skipped counts as missing under a waiting piece`() = runBlocking<Unit> {
        val job = job()
        val (first, second) = job.marked.keys.toList()
        val box = job.cut(second).boundingBox()
        val (x, y) = (box.x0 + box.x1) / 2 to (box.y0 + box.y1) / 2
        val slit = MeasuredRing(boxRing(x, y, x + 3 * MM, y + 80 * MM), List(4) { Um(doubt) })
        val now = job.read(listOf(job.cut(first))).copy(avoid = listOf(slit))
        assertEquals(PieceRoom.LOST, job.check(first, now).room.getValue(second))
    }

    @Test
    fun `what is left is planned with the cut piece out and every new cut lies on real cloth`() = runBlocking<Unit> {
        val job = job()
        var planned = 0
        for (id in job.marked.keys) {
            // Cut 17 mm out of place, so the hole and not the plan says where cloth is missing.
            val real = job.cut(id).shifted(12, -12)
            val result = job.check(id, job.read(listOf(real)))
            assertTrue(result.explained, "$id")
            val left = assertIs<ClothSquaring.Squared>(job.stock.cloth.without(result.gone)).cloth
            assertEquals(job.stock.cloth.inner, left.inner)
            val stock = SquaredStock(left, studioGuard, job.stock.chalk)
            val cut = listOf(CutPiece(id, job.turns.getValue(id)))
            val outcome = planner.plan(stock, sizeM(), cut).last().options.single().outcome
            val fit = assertIs<PlanOutcome.Decided>(outcome).verdict as? Verdict.Fits ?: continue
            planned++
            val placed = assertNotNull(planner.replayFit(stock, sizeM(), fit, cut))
            assertEquals(job.marked.keys - id, placed.map { it.id }.toSet())
            val guide = assertIs<TapeGuideResult.Ready>(planner.tapeGuide(stock, sizeM(), fit, cut))
            for (line in guide.markedCuts.values) {
                val region = PolygonRegionUm(job.onTable(line))
                assertTrue(PolygonRegionUm(job.real).coversWithClearance(region, studioGuard), "$id")
                assertTrue(PolygonRegionUm(real).isSeparatedFrom(region, studioGuard), "$id")
            }
        }
        assertTrue(planned >= 2, "$planned")
    }

    @Test
    fun `a taped cloth is planned again round the cut piece, and a pair keeps its turn`() = runBlocking<Unit> {
        val edges = measured(boxRing(0, 0, 1_800 * MM, 1_300 * MM))
        val stock = SquaredStock(squared(edges), studioGuard, null)
        val fit = assertIs<Verdict.Fits>(
            assertIs<PlanOutcome.Decided>(planner.plan(stock, sizeM()).last().options.first().outcome).verdict,
        )
        val placed = assertNotNull(planner.replayFit(stock, sizeM(), fit)).associate { it.id to it.cutLine }
        for (pose in fit.layout.placements) {
            val gone = GoneArea(placed.getValue(pose.pieceId), CUTTING_ALLOWANCE, certain = true)
            val left = assertIs<ClothSquaring.Squared>(stock.cloth.without(listOf(gone))).cloth
            assertEquals(1, left.measured.holes.size)
            val after = SquaredStock(left, studioGuard, null)
            val cut = listOf(CutPiece(pose.pieceId, pose.turn))
            val problems = assertNotNull(planner.problems(after, sizeM(), cut))
            assertEquals(3, problems.inner.pieces.size)
            if (pose.pieceId.value.startsWith("sleeve")) {
                val twin = problems.inner.pieces.single { it.id.value.startsWith("sleeve") }
                assertEquals(setOf(pose.turn), twin.turns)
                assertNull(twin.pairOf)
            }
            val verdict = assertIs<PlanOutcome.Decided>(
                planner.plan(after, sizeM(), cut).last().options.first().outcome,
            ).verdict
            if (verdict is Verdict.Fits) {
                val hole = PolygonRegionUm(gone.ring)
                for (piece in assertNotNull(planner.replayFit(after, sizeM(), verdict, cut))) {
                    val kept = Um(studioGuard.value + CUTTING_ALLOWANCE.value)
                    assertTrue(hole.isSeparatedFrom(PolygonRegionUm(piece.cutLine), kept), "${pose.pieceId}")
                }
            }
        }
    }

    @Test
    fun `no fit needs cloth that is certainly gone`() = runBlocking<Unit> {
        // The only room for a sleeve is in the middle. A cut there proves a miss; an area to avoid does not.
        val stock = SquaredStock(squared(measured(boxRing(0, 0, 800 * MM, 620 * MM))), studioGuard, null)
        val cut = listOf("front", "back", "sleeve").map { CutPiece(PieceId(it), Turn.DEG_0) }
        val hole = boxRing(20 * MM, 20 * MM, 780 * MM, 600 * MM)
        suspend fun verdict(certain: Boolean): Verdict {
            val left = assertIs<ClothSquaring.Squared>(
                stock.cloth.without(listOf(GoneArea(hole, CUTTING_ALLOWANCE, certain))),
            ).cloth
            val stock = SquaredStock(left, studioGuard, null)
            val outcome = planner.plan(stock, sizeM(), cut).last().options.first().outcome
            return assertIs<PlanOutcome.Decided>(outcome).verdict
        }
        assertEquals(Proof.NONE_ANYWHERE, assertIs<Verdict.NoFit>(verdict(true)).basis.proof)
        assertIs<Verdict.Unresolved>(verdict(false))
    }

    @Test
    fun `cut pieces that are not in the order, or all of them, are not planned`() = runBlocking<Unit> {
        val stock = SquaredStock(squared(measured(boxRing(0, 0, 1_800 * MM, 1_300 * MM))), studioGuard, null)
        val turn = Turn.DEG_0
        val all = listOf("front", "back", "sleeve", "sleeve_r").map { CutPiece(PieceId(it), turn) }
        for (cut in listOf(all, listOf(CutPiece(PieceId("collar"), turn)), listOf(all[0], all[0]))) {
            assertIs<PlanOutcome.NotPlanned>(planner.plan(stock, sizeM(), cut).last().options.first().outcome)
        }
    }
}
