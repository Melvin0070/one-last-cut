package com.onelastcut.core.solver

import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.TransformResult
import com.onelastcut.core.geometry.TransformUm
import com.onelastcut.core.geometry.coversWithClearance
import com.onelastcut.core.geometry.isSeparatedFrom
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VecUm
import com.onelastcut.core.model.Verdict
import java.io.File
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class DifferentialTest {
    @Test
    fun `seeded problems agree with coordinate enumeration and live Shapely when configured`() = runBlocking<Unit> {
        val run = differentialRun(System.getenv("OLC_SOLVER_ORACLE_CASES"), System.getenv("OLC_SOLVER_ORACLE_PYTHON"))
        val cases = generated(run.sampleCount)
        val refinements = listOf(exactOnlyFixture(), exactOnlyFixture(shift = 1))
        val oracleCases = cases + refinements.map { it.copy(grid = Um(2_500)) }
        val oracle = run.python?.let { python ->
            val root = generateSequence(File(".").canonicalFile) { it.parentFile }
                .first { File(it, "tools/oracle/oracle.py").isFile }
            val input = File.createTempFile("solver-cases", ".jsonl")
            try {
                input.writeText(oracleCases.joinToString("\n", transform = ::oracleJson) + "\n")
                val script = File("src/test/resources/grid_oracle.py").canonicalPath
                val process = ProcessBuilder(python, script, input.path)
                    .directory(root).redirectError(ProcessBuilder.Redirect.INHERIT).start()
                val results = process.inputStream.bufferedReader().use { it.readLines() }
                assertEquals(0, process.waitFor(), "Live oracle exited unsuccessfully; see its stderr")
                assertEquals(oracleCases.size, results.size)
                results
            } finally {
                input.delete()
            }
        }
        var fits = 0
        var misses = 0
        var compared = 0
        var live = 0
        var cautiousMisses = 0
        var maxSolverMillis = 0L
        var maxSolverNodes = 0L
        for ((i, p) in cases.withIndex()) {
            val label = "seed $SEED case $i"
            val plain = plainGrid(p)
            val expected = if (plain) GridOutcome.Found else GridOutcome.Exhausted
            assertEquals(expected, exactGrid(p, budget, push = false), "ordinary DFS $label")
            assertEquals(expected, exactGrid(p, budget, push = true), "pushed DFS $label")
            oracle?.let {
                assertEquals(if (plain) "fits_intact" else "no_fit_on_grid", it[i], "Shapely $label")
                live++
            }
            val verdict = BitLayoutSolver().decide(p, budget)
            val ordinary = BitLayoutSolver(push = false).decide(p, budget)
            assertEquals(verdict::class, ordinary::class, "C/O push $label")
            assertTrue(verdict !is Verdict.Unresolved, "$label: $verdict")
            assertTrue(verdict !is Verdict.FitsWithJoin, "unexpected join on $label")
            if (plain) {
                fits++
                assertTrue(verdict !is Verdict.NoFit, "optimistic false miss on $label")
                if (verdict is Verdict.Tight) cautiousMisses++
            } else {
                misses++
                assertTrue(verdict !is Verdict.Fits, "cautious false fit on $label")
            }
            maxSolverMillis = maxOf(maxSolverMillis, verdict.basis.millis, ordinary.basis.millis)
            maxSolverNodes = maxOf(maxSolverNodes, verdict.basis.nodes, ordinary.basis.nodes)
            compared++
        }
        oracle?.let { answers ->
            for ((index, problem) in refinements.withIndex()) {
                val result = BoundedGridCascade().decideWithBackgroundRefinement(problem, budget) {}
                assertIs<Verdict.Tight>(result.foreground.verdict)
                val actual = when (val refinement = result.refinement) {
                    is Verdict.Fits -> "fits_intact"
                    is Verdict.Tight -> "no_fit_on_grid"
                    else -> error("Unexpected background verdict: $refinement")
                }
                assertEquals(answers[cases.size + index], actual, "Live Shapely background case $index")
            }
            println("liveBackground=${refinements.size} gridUm=2500")
        }
        run.assertComplete(compared, live)
        assertTrue(fits > 100 && misses > 100, "$fits fits, $misses misses")
        println(
            "seed=$SEED compared=$compared live=$live gridFits=$fits gridMisses=$misses " +
                "cautiousMisses=$cautiousMisses unsafe=0 unresolved=0 " +
                "maxSolverMillis=$maxSolverMillis maxSolverNodes=$maxSolverNodes",
        )
    }
}

private const val SEED = 202

private fun generated(sampleCount: Int): List<Problem> {
    val rng = Random(SEED)
    return List(sampleCount) { i ->
        val x = rng.nextLong(-8, 3)
        val y = rng.nextLong(-8, 3)
        val w = rng.nextLong(12, 48)
        val h = rng.nextLong(12, 43)
        val cloth = if (i % 7 == 0) notch(x, y, w, h) else rect(x, y, x + w, y + h)
        val pieces = List(rng.nextInt(1, 4)) {
            val px = rng.nextLong(-6, 4)
            val py = rng.nextLong(-6, 4)
            val pw = rng.nextLong(3, 25)
            val ph = rng.nextLong(3, 24)
            if (i % 3 == 0) notch(px, py, pw, ph) else rect(px, py, px + pw, py + ph)
        }.let { if (i % 5 == 0) List(it.size) { _ -> it.first() } else it }
        val guard = if (i % 13 == 0) 0L else rng.nextLong(0, 3)
        val base = problem(cloth, pieces, rng.nextLong(6, 12), rng.nextLong(0, 4), guard)
        val blocker = rect(x + 2, y + 2, x + 6, y + 6)
        val holes = if (i % 11 == 0) listOf(blocker) else emptyList()
        base.copy(
            holes = holes,
            edgeGuard = base.edgeGuard + List(holes.size * 4) { base.edgeGuard.first() },
            flaws = if (i % 13 == 0) listOf(blocker) else emptyList(),
            pieces = base.pieces.mapIndexed { j, p ->
                p.copy(
                    turns = when {
                        i % 5 == 0 -> setOf(Turn.DEG_0, Turn.DEG_90)
                        (i + j) % 4 == 0 -> Turn.entries.toSet()
                        else -> setOf(Turn.entries[(i + j) % 4])
                    },
                )
            },
        )
    }
}

private fun notch(x: Long, y: Long, w: Long, h: Long) = PolygonUm(
    listOf(
        point(x, y), point(x + w, y), point(x + w, y + h / 2), point(x + w / 2, y + h / 2),
        point(x + w / 2, y + h), point(x, y + h),
    ),
)

// Fixed coordinates contain all generated placements, independent of the kernel's bounding logic.
private fun plainGrid(p: Problem): Boolean {
    val cloth = PolygonRegionUm(p.cloth, p.holes)
    val flaws = p.flaws.map { PolygonRegionUm(it) }
    val anchors = p.pieces.map { piece ->
        buildList {
            for (turn in piece.turns) {
                for (y in -10L..10L) {
                    for (x in -10L..10L) {
                        val offset = VecUm(Um(x * p.grid.value), Um(y * p.grid.value))
                        val cut = (TransformUm(turn, offset).apply(piece.cutLine) as TransformResult.Success).value
                        if (cut.vertices.any { it.x.value !in -8L..50L || it.y.value !in -8L..50L }) continue
                        val shape = PolygonRegionUm(cut)
                        val inside = cloth.coversWithClearance(shape, p.edgeGuard.first())
                        if (inside && flaws.all { it.isSeparatedFrom(shape) }) add(shape)
                    }
                }
            }
        }
    }
    val placed = mutableListOf<PolygonRegionUm>()
    fun visit(i: Int): Boolean {
        if (i == anchors.size) return true
        for (shape in anchors[i]) {
            if (placed.all { it.isSeparatedFrom(shape, p.pieceGap) }) {
                placed.add(shape)
                if (visit(i + 1)) return true
                placed.removeAt(placed.lastIndex)
            }
        }
        return false
    }
    return visit(0)
}

private fun oracleJson(p: Problem): String {
    // The oracle applies the uniform guard to all blockers. Already-grown flaws are generated only in zero-guard cases.
    fun ring(shape: PolygonUm) = shape.vertices.joinToString(",", "[", "]") { "[${it.x.value},${it.y.value}]" }
    val blocked = (p.holes + p.flaws).distinct().joinToString(",", "[", "]", transform = ::ring)
    val pieces = p.pieces.mapIndexed { i, piece ->
        val turns = piece.turns.joinToString(",", "[", "]") { "${it.ordinal * 90}" }
        """{"id":"p$i","outline":${ring(piece.cutLine)},"turns":$turns}"""
    }.joinToString(",", "[", "]")
    return """{"version":1,"grid_um":${p.grid.value},"cloth":${ring(p.cloth)},"blocked":$blocked,""" +
        """"boundary_guard_um":${p.edgeGuard.first().value},"piece_gap_um":${p.pieceGap.value},"pieces":$pieces}"""
}
