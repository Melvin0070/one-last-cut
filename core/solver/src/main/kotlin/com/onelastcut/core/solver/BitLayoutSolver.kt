package com.onelastcut.core.solver

import com.onelastcut.core.geometry.ClearanceResult
import com.onelastcut.core.geometry.OffsetResult
import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.coversWithClearance
import com.onelastcut.core.geometry.isSeparatedFrom
import com.onelastcut.core.geometry.minimumLayoutClearance
import com.onelastcut.core.geometry.offset
import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.Layout
import com.onelastcut.core.model.LayoutSolver
import com.onelastcut.core.model.Placement
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.SearchBasis
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.isActive

/** Single-grid flat solver. Unsupported constraints are explicitly unresolved. */
class BitLayoutSolver(private val push: Boolean = true) : LayoutSolver {
    override suspend fun decide(problem: Problem, budget: Budget): Verdict {
        val context = coroutineContext
        val limit = Limit(budget) { !context.isActive }
        fun basis(proof: Proof) = SearchBasis(
            problem.grid, problem.pieces.flatMap { it.turns }.toSet(),
            problem.edgeGuard.maxByOrNull { it.value } ?: Um(0),
            problem.pieceGap, proof, 0, limit.nodes, limit.elapsedMillis(),
        )
        fun unresolved(reason: String) = Verdict.Unresolved(basis(Proof.INCOMPLETE), reason)
        return try {
            val input = Inputs(problem, limit)
            val witness = input.search(GridKind.CAUTIOUS, push)
            if (witness != null) {
                val pieces = witness.map { it.shape.regionAt(it.x, it.y, input.h) }
                if (!pieces.indices.all { i ->
                        input.accepts(pieces[i]) && (0 until i).all { j ->
                            pieces[i].isSeparatedFrom(pieces[j], problem.pieceGap)
                        }
                    }
                ) {
                    return unresolved("Cautious witness failed exact verification")
                }
                val clearance = minimumLayoutClearance(pieces, input.cloth, input.flaws)
                val raw = (clearance as? ClearanceResult.Measured)?.distance
                    ?: return unresolved("Clearance unavailable")
                val layout = Layout(
                    witness.mapIndexed { i, anchor ->
                        Placement(problem.pieces[i].id, anchor.shape.turn, false, anchor.at(input.h), 1)
                    },
                    emptyList(), null,
                )
                limit.poll()
                // Raw minimum minus the largest required margin understates residual clearance, never overstates it.
                val slack = Um((raw.value - maxOf(input.guard.value, problem.pieceGap.value)).coerceAtLeast(0))
                Verdict.Fits(layout, FoldScheme.FLAT, slack, null, basis(Proof.SAFE_LAYOUT))
            } else {
                val relaxed = input.search(GridKind.GENEROUS, push)
                limit.poll()
                if (relaxed == null) {
                    Verdict.NoFit(basis(Proof.NONE_ANYWHERE), emptyList())
                } else {
                    Verdict.Tight(basis(Proof.NONE_ON_GRID), emptyList())
                }
            }
        } catch (refusal: Refusal) {
            unresolved(refusal.message ?: "Solver refused")
        } catch (failure: RuntimeException) {
            unresolved("Solver failed: ${failure.javaClass.simpleName}")
        }
    }
}

internal enum class GridOutcome { Found, Exhausted, Unresolved }

/** Same search at exact finite-grid semantics for differential validation, never a continuous verdict. */
internal fun exactGrid(problem: Problem, budget: Budget, push: Boolean = true): GridOutcome = try {
    val limit = Limit(budget)
    val witness = Inputs(problem, limit).search(GridKind.EXACT, push)
    limit.poll()
    if (witness == null) GridOutcome.Exhausted else GridOutcome.Found
} catch (_: RuntimeException) {
    GridOutcome.Unresolved
}

internal enum class GridKind { CAUTIOUS, GENEROUS, EXACT }

internal class Refusal(reason: String) : RuntimeException(reason)

internal fun requireSolver(condition: Boolean, reason: String) {
    if (!condition) throw Refusal(reason)
}

internal class Limit(private val budget: Budget, private val cancelled: () -> Boolean = { false }) {
    private val start = System.nanoTime()
    var nodes = 0L
        private set

    fun elapsedMillis(): Long = (System.nanoTime() - start) / 1_000_000

    fun poll() {
        requireSolver(!cancelled() && !Thread.currentThread().isInterrupted, "Search cancelled")
        requireSolver(elapsedMillis() < budget.millis, "Time budget exhausted")
        requireSolver(budget.nodes > 0L, "Node budget exhausted")
    }

    fun step() {
        poll()
        requireSolver(nodes < budget.nodes, "Node budget exhausted")
        nodes++
    }
}

internal class Inputs(val problem: Problem, val limit: Limit) {
    val h = problem.grid.value
    val cloth = PolygonRegionUm(problem.cloth, problem.holes)
    val flaws = problem.flaws.map { PolygonRegionUm(it) }
    val guard = problem.edgeGuard.firstOrNull() ?: Um(0)

    init {
        limit.poll()
        requireSolver(h in 1..COORDINATE_CAP && problem.pieceGap.value in 0..COORDINATE_CAP, "Invalid grid or gap")
        requireSolver(problem.pieces.size in 1..32 && problem.holes.size + problem.flaws.size <= 64, "Input size cap")
        requireSolver(problem.links.isEmpty() && problem.bands.isEmpty(), "Border bands and links are unsupported")
        requireSolver(problem.pieces.all { it.turns.isNotEmpty() }, "Empty turn set")
        requireSolver(
            problem.pieces.all { it.borderEdges.isEmpty() && it.fold == null && it.pairOf == null },
            "Border, fold and pair constraints are unsupported",
        )
        requireSolver(problem.pieces.map { it.id }.toSet().size == problem.pieces.size, "Duplicate piece IDs")
        requireSolver(
            problem.edgeGuard.size == problem.cloth.vertices.size + problem.holes.sumOf { it.vertices.size } &&
                guard.value in 0..COORDINATE_CAP && problem.edgeGuard.all { it == guard },
            "Invalid or non-uniform boundary guards",
        )
        for (region in listOf(cloth) + flaws + problem.pieces.map { PolygonRegionUm(it.cutLine) }) {
            limit.poll()
            requireSolver(
                (listOf(region.outer) + region.holes).all { it.vertices.size in 3..128 } &&
                    region.offset(Um(0)) is OffsetResult.Offset,
                "Malformed or out-of-range polygon",
            )
        }
    }

    fun accepts(piece: PolygonRegionUm): Boolean = cloth.coversWithClearance(piece, guard) &&
        flaws.all { it.isSeparatedFrom(piece) }

    fun search(kind: GridKind, push: Boolean): List<Anchor>? {
        val domains = RasterDomains(this, kind).build()
        val equivalent = Array(problem.pieces.size) { i ->
            BooleanArray(problem.pieces.size) { j ->
                val a = problem.pieces[i]
                val b = problem.pieces[j]
                a.cutLine == b.cutLine && a.turns == b.turns
            }
        }
        return BitSearch(domains, equivalent, kind, this, push).solve()
    }
}

internal const val COORDINATE_CAP = 100_000_000L
internal const val CELL_CAP = 65_536L
internal val origin = PointUm(Um(0), Um(0))
