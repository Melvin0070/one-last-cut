package com.onelastcut.core.solver

import com.onelastcut.core.geometry.ClearanceResult
import com.onelastcut.core.geometry.OffsetResult
import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.geometry.TransformResult
import com.onelastcut.core.geometry.TransformUm
import com.onelastcut.core.geometry.coversWithClearance
import com.onelastcut.core.geometry.isSeparatedFrom
import com.onelastcut.core.geometry.minimumLayoutClearance
import com.onelastcut.core.geometry.offset
import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.ClothEdgeId
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.Layout
import com.onelastcut.core.model.LayoutSolver
import com.onelastcut.core.model.LineUm
import com.onelastcut.core.model.Placement
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.SearchBasis
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VecUm
import com.onelastcut.core.model.Verdict
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.isActive

/**
 * Binds a band used by a piece border rule to one complete outer-ring segment, in either endpoint order.
 *
 * [tolerance] is the hem depth error this border accepts; take it from [borderTolerance]. The default asks for the
 * exact depth, which a photographed edge almost never meets. A tolerance never loosens "on the border": the hem must
 * then also stay that far inside the band. It cannot affect NO FIT, which ignores border rules.
 */
data class BandReferenceSegment(val band: ClothEdgeId, val segment: LineUm, val tolerance: Um = Um(0))

/** 3 mm, the print-match tolerance of the solver spec: past this a hem is visibly off the border whatever the reading. */
val BORDER_TOLERANCE_CAP = Um(3_000)

/**
 * The hem depth error to accept for a cloth edge read to within [edgeUncertainty]. Depth is measured from that edge, so
 * a tighter rule would refuse cloth over a difference nobody can measure. The base guard is not part of it.
 */
fun borderTolerance(edgeUncertainty: Um): Um = Um(edgeUncertainty.value.coerceIn(0, BORDER_TOLERANCE_CAP.value))

/** Single-grid flat solver. Unsupported constraints are explicitly unresolved. */
class BitLayoutSolver(private val push: Boolean = true) : LayoutSolver {
    override suspend fun decide(problem: Problem, budget: Budget): Verdict = decide(problem, budget, emptyList())

    /** Omitted bindings retain the unique-overlap rule. An invalid binding never falls back to inference. */
    suspend fun decide(problem: Problem, budget: Budget, bandReferences: List<BandReferenceSegment>): Verdict {
        val context = coroutineContext
        return decide(problem, Limit(budget) { !context.isActive }, bandReferences)
    }

    /**
     * Motif rules (US-409) travel beside [Problem] until the contract carries them. They filter cautious anchors and
     * the witness check; the relaxed search ignores them, so its miss is still a proof for the stricter problem.
     */
    suspend fun decideWithMotifs(
        problem: Problem,
        budget: Budget,
        motifs: List<MotifRule>,
        bands: List<BandReferenceSegment> = emptyList(),
    ): Verdict {
        val context = coroutineContext
        return decide(problem, Limit(budget) { !context.isActive }, bands, GridKind.CAUTIOUS, motifs)
    }

    internal fun decide(problem: Problem, limit: Limit, bandReferences: List<BandReferenceSegment>): Verdict =
        decide(problem, limit, bandReferences, GridKind.CAUTIOUS)

    internal fun refineOnExactGrid(
        problem: Problem,
        limit: Limit,
        bandReferences: List<BandReferenceSegment>,
    ): Verdict = decide(problem, limit, bandReferences, GridKind.EXACT)

    private fun decide(
        problem: Problem,
        limit: Limit,
        bandReferences: List<BandReferenceSegment>,
        candidateKind: GridKind,
        motifs: List<MotifRule> = emptyList(),
    ): Verdict {
        fun basis(proof: Proof) = problem.searchBasis(limit, proof)
        fun unresolved(reason: String) = Verdict.Unresolved(basis(Proof.INCOMPLETE), reason)
        return try {
            if (candidateKind == GridKind.EXACT) limit.requireRemainingNodes()
            val input = Inputs(problem, limit, bandReferences, motifs)
            val witness = input.search(candidateKind, push)
            if (witness != null) {
                input.verifiedFit(witness)
            } else if (candidateKind == GridKind.EXACT) {
                limit.poll()
                // Even complete enumeration of this lattice cannot rule out off-lattice fits.
                Verdict.Tight(basis(Proof.NONE_ON_GRID), emptyList())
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

    internal fun searchBranch(
        problem: Problem,
        limit: Limit,
        bandReferences: List<BandReferenceSegment>,
        kind: GridKind,
    ): BranchResult {
        check(kind != GridKind.EXACT)
        val input = Inputs(problem, limit, bandReferences)
        val witness = input.search(kind, push)
        limit.poll()
        return when {
            witness == null -> BranchResult.Exhausted
            kind == GridKind.CAUTIOUS -> BranchResult.VerifiedFit(input.verifiedFit(witness))
            else -> BranchResult.RelaxedWitness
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

internal class Limit private constructor(private val shared: Shared, private val cancelled: () -> Boolean) {
    constructor(
        budget: Budget,
        nanoTime: () -> Long = System::nanoTime,
        cancelled: () -> Boolean = { false },
    ) : this(Shared(budget, nanoTime), cancelled)

    private class Shared(val budget: Budget, val nanoTime: () -> Long) {
        val start = nanoTime()
        val nodes = AtomicLong()
    }

    val nodes: Long get() = shared.nodes.get()

    fun elapsedMillis(): Long = (shared.nanoTime() - shared.start) / 1_000_000

    fun child(cancelled: () -> Boolean): Limit = Limit(shared) { this.cancelled() || cancelled() }

    fun poll() {
        requireSolver(!cancelled() && !Thread.currentThread().isInterrupted, "Search cancelled")
        requireSolver(elapsedMillis() < shared.budget.millis, "Time budget exhausted")
        requireSolver(shared.budget.nodes > 0L, "Node budget exhausted")
    }

    fun step() {
        while (true) {
            poll()
            val taken = nodes
            requireSolver(taken < shared.budget.nodes, "Node budget exhausted")
            if (shared.nodes.compareAndSet(taken, taken + 1)) return
        }
    }

    fun requireRemainingNodes() {
        poll()
        requireSolver(nodes < shared.budget.nodes, "Node budget exhausted")
    }
}

internal fun Problem.searchBasis(limit: Limit, proof: Proof) = SearchBasis(
    grid, pieces.flatMap { it.turns }.frozenSet(),
    edgeGuard.maxByOrNull { it.value } ?: Um(0),
    pieceGap, proof, 0, limit.nodes, limit.elapsedMillis(),
)

private fun Inputs.verifiedFit(witness: List<Anchor>): Verdict.Fits {
    val layout = Layout(
        witness.mapIndexed { i, anchor ->
            Placement(problem.pieces[i].id, anchor.shape.turn, false, anchor.at(h), 1)
        }.frozenList(),
        emptyList<LineUm>().frozenList(), null,
    )
    return Verdict.Fits(layout, FoldScheme.FLAT, verify(layout), null, problem.searchBasis(limit, Proof.SAFE_LAYOUT))
}

internal class Inputs(
    val problem: Problem,
    val limit: Limit,
    bandReferences: List<BandReferenceSegment> = emptyList(),
    motifs: List<MotifRule> = emptyList(),
) {
    val h = problem.grid.value
    private val motifs: Map<Int, MotifRule>
    val cloth = PolygonRegionUm(problem.cloth, problem.holes)
    val flaws = problem.flaws.map { PolygonRegionUm(it) }
    val guard = problem.edgeGuard.maxByOrNull { it.value } ?: Um(0)
    private val minimumGuard = problem.edgeGuard.minByOrNull { it.value } ?: Um(0)
    private val guardedEdges: List<Pair<LineUm, Um>>
    private val bands: Map<ClothEdgeId, BorderBandGeometry>
    val outerGuards get() = problem.edgeGuard.take(problem.cloth.vertices.size)
    val holeGuards: List<List<Um>>
    val links: PrintLinks

    init {
        limit.poll()
        requireSolver(h in 1..COORDINATE_CAP && problem.pieceGap.value in 0..COORDINATE_CAP, "Invalid grid or gap")
        requireSolver(problem.pieces.size in 1..32 && problem.holes.size + problem.flaws.size <= 64, "Input size cap")
        requireSolver(problem.pieces.all { it.turns.isNotEmpty() }, "Empty turn set")
        requireSolver(problem.pieces.all { it.fold == null }, "Fold constraints are unsupported")
        requireSolver(problem.pieces.map { it.id }.toSet().size == problem.pieces.size, "Duplicate piece IDs")
        links = PrintLinks(problem)
        requireSolver(
            problem.edgeGuard.size == problem.cloth.vertices.size + problem.holes.sumOf { it.vertices.size } &&
                problem.edgeGuard.all { it.value in 0..COORDINATE_CAP },
            "Invalid boundary guards",
        )
        for (region in listOf(cloth) + flaws + problem.pieces.map { PolygonRegionUm(it.cutLine) }) {
            limit.poll()
            requireSolver(
                (listOf(region.outer) + region.holes).all { it.vertices.size in 3..128 } &&
                    region.offset(Um(0)) is OffsetResult.Offset,
                "Malformed or out-of-range polygon",
            )
        }
        var guardOffset = problem.cloth.vertices.size
        holeGuards = problem.holes.map { hole ->
            problem.edgeGuard.subList(guardOffset, guardOffset + hole.vertices.size).also { guardOffset += it.size }
        }
        guardedEdges = (listOf(problem.cloth) + problem.holes).flatMap { it.segments() }
            .zip(problem.edgeGuard).filter { (_, distance) -> distance.value > 0 }
        requireSolver(
            problem.bands.size <= 64 && problem.bands.map { it.edge }.toSet().size == problem.bands.size,
            "Invalid border band count or duplicate edge IDs",
        )
        val bandRegions = problem.bands.associate { band ->
            limit.poll()
            val region = PolygonRegionUm(band.polygon)
            requireSolver(
                band.polygon.vertices.size in 3..128 && region.offset(Um(0)) is OffsetResult.Offset &&
                    PolygonRegionUm(problem.cloth).coversWithClearance(region),
                "Invalid border band",
            )
            band.edge to band.polygon
        }
        val referenced = problem.pieces.flatMap { piece ->
            requireSolver(piece.borderEdges.size <= 128, "Border rule cap")
            piece.borderEdges.map { rule ->
                limit.poll()
                requireSolver(
                    rule.edge.isBounded() && rule.edge.liesOn(piece.cutLine) &&
                        rule.depth.value in 0..COORDINATE_CAP,
                    "Invalid piece border edge or depth",
                )
                rule.band
            }
        }.toSet()
        requireSolver(bandReferences.size <= 64, "Explicit border reference count exceeds cap")
        val explicit = mutableMapOf<ClothEdgeId, BandReferenceSegment>()
        for (reference in bandReferences) {
            limit.poll()
            requireSolver(reference.band in referenced, "Extraneous explicit border reference")
            requireSolver(explicit.put(reference.band, reference) == null, "Duplicate explicit border reference")
            requireSolver(reference.tolerance.value in 0..BORDER_TOLERANCE_CAP.value, "Invalid border tolerance")
        }
        motifs.validate(problem.pieces.map { it.id }.toSet())
        this.motifs = motifs.associateBy { rule -> problem.pieces.indexOfFirst { it.id == rule.piece } }
        bands = referenced.associateWith { id ->
            limit.poll()
            BorderBandGeometry(
                problem.cloth, bandRegions[id] ?: throw Refusal("Unknown border band"),
                explicit[id]?.segment, explicit[id]?.tolerance?.value ?: 0,
            )
        }
    }

    fun acceptsRelaxed(piece: PolygonRegionUm): Boolean = cloth.coversWithClearance(piece, minimumGuard) &&
        flaws.all { it.isSeparatedFrom(piece) }

    fun accepts(piece: PolygonRegionUm): Boolean {
        if (!acceptsRelaxed(piece)) return false
        if (guard == minimumGuard) return true
        val edges = piece.outer.segments()
        return guardedEdges.all { (boundary, distance) ->
            limit.poll()
            distance == minimumGuard || edges.all { boundary.clears(it, distance.value) }
        }
    }

    fun acceptsBorder(index: Int, anchor: Anchor): Boolean {
        val at = anchor.at(h)
        return acceptsBorder(index, TransformUm(anchor.shape.turn, VecUm(at.x, at.y)))
    }

    private fun acceptsBorder(index: Int, transform: TransformUm): Boolean {
        if (motifs[index]?.accepts(transform) == false) return false
        val rules = problem.pieces[index].borderEdges
        if (rules.isEmpty()) return true
        return rules.all { rule ->
            limit.poll()
            bands.getValue(rule.band).matches(rule, transform)
        }
    }

    fun verify(layout: Layout): Um {
        val placements = layout.placements.associateBy { it.pieceId }
        requireSolver(
            layout.foldLines.isEmpty() && layout.stripDepth == null &&
                layout.placements.size == problem.pieces.size && placements.size == problem.pieces.size,
            "Invalid flat witness cardinality or fold metadata",
        )
        val regions = ArrayList<PolygonRegionUm>(problem.pieces.size)
        problem.pieces.forEachIndexed { index, piece ->
            limit.poll()
            val placement = placements[piece.id] ?: throw Refusal("Witness is missing piece ${piece.id.value}")
            requireSolver(
                !placement.mirrored && placement.layers == 1 && placement.turn in piece.turns &&
                    placement.at.x.value % h == 0L && placement.at.y.value % h == 0L,
                "Invalid flat witness placement",
            )
            val transform = TransformUm(placement.turn, VecUm(placement.at.x, placement.at.y))
            val ring = (transform.apply(piece.cutLine) as? TransformResult.Success)?.value
                ?: throw Refusal("Witness transform overflow")
            val region = PolygonRegionUm(ring)
            requireSolver(accepts(region) && acceptsBorder(index, transform), "Witness violates cloth or border rules")
            requireSolver(
                regions.all {
                    limit.poll()
                    region.isSeparatedFrom(it, problem.pieceGap)
                },
                "Witness violates piece separation",
            )
            regions += region
        }
        val byIndex = problem.pieces.map { placements.getValue(it.id) }
        for (i in byIndex.indices) {
            for (j in i + 1 until byIndex.size) {
                limit.poll()
                val a = byIndex[i]
                val b = byIndex[j]
                requireSolver(
                    links.accepts(i, a.turn, a.at.x.value, a.at.y.value, j, b.turn, b.at.x.value, b.at.y.value, 0),
                    "Witness violates a pair or print-phase link",
                )
            }
        }
        val raw = (minimumLayoutClearance(regions, cloth, flaws) as? ClearanceResult.Measured)?.distance
            ?: throw Refusal("Clearance unavailable")
        limit.poll()
        // Raw minimum minus the largest required margin understates residual clearance.
        return Um((raw.value - maxOf(guard.value, problem.pieceGap.value)).coerceAtLeast(0))
    }

    fun search(kind: GridKind, push: Boolean): List<Anchor>? {
        val domains = RasterDomains(this, kind).build()
        val equivalent = Array(problem.pieces.size) { i ->
            BooleanArray(problem.pieces.size) { j ->
                val a = problem.pieces[i]
                val b = problem.pieces[j]
                // Swapping a linked piece with its twin would move the link, so it is not a symmetry.
                a.cutLine == b.cutLine && a.turns == b.turns && a.borderEdges == b.borderEdges &&
                    motifs[i] == null && motifs[j] == null && !links.linked[i] && !links.linked[j]
            }
        }
        return BitSearch(domains, equivalent, kind, this, push).solve()
    }
}

internal const val COORDINATE_CAP = 100_000_000L
internal const val CELL_CAP = 65_536L
internal val origin = PointUm(Um(0), Um(0))
