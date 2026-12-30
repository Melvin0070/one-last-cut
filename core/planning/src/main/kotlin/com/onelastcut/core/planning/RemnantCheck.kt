package com.onelastcut.core.planning

import com.onelastcut.core.geometry.PolygonRegionUm
import com.onelastcut.core.model.LineUm
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.Um
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToLong

/**
 * What the hole left by one cut says about it. Distances are as read, and may each be wrong by [RemnantCheck.doubt].
 *
 * [outward] is how far the cut went past the line into the rest of the cloth, [inward] how far it stopped short of it.
 */
sealed interface CutFinding {
    /** Both distances stay within the guard even with the whole doubt added. */
    data class OnLine(val outward: Um, val inward: Um) : CutFinding

    /** [where] is in the squared frame. This includes a cut that may be on its line but cannot be shown to be. */
    data class OffLine(val outward: Um, val inward: Um, val where: PointUm) : CutFinding

    /** Most of the piece's place is still cloth. */
    data object NotFound : CutFinding
}

enum class PieceRoom {
    /** Clear of every edge, with every doubt charged. */
    SAFE,

    /**
     * Clear of every edge but that of a neighbouring cut. The two were planned closer together than a photo can tell
     * apart, so only the tailor can say whether that cut stayed on its line.
     */
    UNPROVEN,

    /** The new reading does not leave room for it. */
    LOST,
}

/**
 * [gone] is the cloth missing now that the approved cloth still had, for [SquaredCloth.without]. When [explained] is
 * false some missing cloth is in none of its areas, and nothing may be planned from it. [openings] of the areas are ones
 * that the reading itself skipped as too small or thin to be a hole.
 *
 * [uncut] is the room of each claimed piece that was not found cut. [earlier] replaces the areas recorded by the checks
 * before this one: where the new reading shows cloth that an area called gone, that area no longer proves anything, and
 * the hole that is really there takes its place.
 */
class RemnantCheck(
    val findings: Map<PieceId, CutFinding>,
    val room: Map<PieceId, PieceRoom>,
    val gone: List<GoneArea>,
    val doubt: Um,
    val explained: Boolean,
    val openings: Int,
    val uncut: Map<PieceId, PieceRoom>,
    val earlier: List<GoneArea>,
)

/**
 * Compares the cloth as photographed after a cut with the approved plan.
 *
 * [stock] is the cloth the plan was approved on and [before] what an earlier check found gone from it. [claimed] are
 * the marked cut lines the tailor says are cut since, [earlier] those cut before, and [waiting] those still to cut, all
 * in the squared frame. [now] is the new reading moved into the frame of [SquaredCloth.measured]; its uncertainties
 * include the doubt of that move. [settled] are the areas recorded before the plan was approved, which [stock] is
 * already without.
 *
 * An edge that agrees with the approved cloth has to stay half a guard away from a waiting piece, any other edge a
 * whole one. Both are on top of the reading's uncertainty and the chalk's reach. The approved cloth is checked again
 * with the whole guard, so an edge that merely reads closer than before cannot stand for a changed one.
 *
 * One view from above cannot show whether a lower layer was cut, whether the piece taken away is intact, or a slit too
 * thin to see.
 */
fun checkRemnant(
    stock: SquaredStock,
    before: List<GoneArea>,
    earlier: List<PlacedPiece>,
    claimed: List<PlacedPiece>,
    waiting: List<PlacedPiece>,
    now: MeasuredCloth,
    settled: List<GoneArea> = emptyList(),
): RemnantCheck = Remnant(stock, before, settled, earlier, claimed, now).check(waiting)

private class Spot(val x: Double, val y: Double)

private class Trace(val ring: PolygonUm, val spread: Double) {
    val points = ring.vertices.map { Spot(it.x.value.toDouble(), it.y.value.toDouble()) }
    val x0 = points.minOf { it.x }
    val y0 = points.minOf { it.y }
    val x1 = points.maxOf { it.x }
    val y1 = points.maxOf { it.y }

    fun contains(p: Spot): Boolean {
        if (p.x < x0 || p.x > x1 || p.y < y0 || p.y > y1) return false
        var inside = false
        for (i in points.indices) {
            val a = points[i]
            val b = points[(i + 1) % points.size]
            if ((a.y > p.y) != (b.y > p.y) && p.x < (b.x - a.x) * (p.y - a.y) / (b.y - a.y) + a.x) inside = !inside
        }
        return inside
    }

    fun distance(p: Spot): Double = points.indices.minOf { i ->
        val a = points[i]
        val b = points[(i + 1) % points.size]
        val (dx, dy) = b.x - a.x to b.y - a.y
        val length = dx * dx + dy * dy
        val t = if (length == 0.0) 0.0 else (((p.x - a.x) * dx + (p.y - a.y) * dy) / length).coerceIn(0.0, 1.0)
        hypot(p.x - a.x - t * dx, p.y - a.y - t * dy)
    }

    /** Whether [p] is within the box around this ring grown by [reach]: cheap, and never wrongly false. */
    fun near(p: Spot, reach: Double) =
        p.x >= x0 - reach && p.x <= x1 + reach && p.y >= y0 - reach && p.y <= y1 + reach

    fun covers(p: Spot, reach: Double) = near(p, reach) && (contains(p) || distance(p) <= reach)

    /** Points along each side, at most [step] apart, with the side they are on. */
    fun samples(step: Double): List<Pair<Int, Spot>> = points.indices.flatMap { i ->
        val a = points[i]
        val b = points[(i + 1) % points.size]
        val parts = ceil(hypot(b.x - a.x, b.y - a.y) / step).toInt().coerceAtLeast(1)
        (0 until parts).map { k -> i to Spot(a.x + (b.x - a.x) * k / parts, a.y + (b.y - a.y) * k / parts) }
    }

    fun grid(step: Double): Sequence<Spot> = sequence {
        var y = y0 + step / 2
        while (y < y1) {
            var x = x0 + step / 2
            while (x < x1) {
                Spot(x, y).let { if (contains(it)) yield(it) }
                x += step
            }
            y += step
        }
    }
}

/** In the order of the room they need, because a side counts as the most demanding kind found along it. */
private enum class EdgeKind { CUT, KNOWN, NEW }

/** Consecutive points of one ring where the cloth ends and did not before. */
private class Run(val ring: Int, val spots: List<Spot>)

private class Remnant(
    private val stock: SquaredStock,
    private val before: List<GoneArea>,
    private val settled: List<GoneArea>,
    earlier: List<PlacedPiece>,
    private val claimed: List<PlacedPiece>,
    private val now: MeasuredCloth,
) {
    private val cloth = stock.cloth
    private val approved = cloth.measured
    private val guard = stock.guard.value.toDouble()
    private val rings = (listOf(now.outline) + now.holes).map { it.trace() }
    private val outline = approved.outline.trace()
    private val holes = (approved.holes + approved.avoid).map { it.trace() }
    private val goneBefore = before.map { Trace(it.ring, it.uncertainty.value.toDouble()) }
    private val lines = claimed.map { it to Trace(it.cutLine, 0.0) }
    private val cutBefore = earlier.map { Trace(it.cutLine, 0.0) }
    private val doubt = rings.maxOf { it.spread }
    private val spread = ceil(doubt).toLong()
    private val kinds = rings.map { ring -> Array(ring.points.size) { EdgeKind.CUT } }
    private val runs = mutableListOf<Run>()

    /** Rings already taken in by [restated]. */
    private val replacing = mutableSetOf<Int>()

    private fun MeasuredRing.trace() =
        Trace(cloth.frame.nearestSquared(ring), uncertainty.maxOf { it.value }.toDouble())

    private fun onCloth(p: Spot) = rings[0].contains(p) && rings.drop(1).none { it.contains(p) }

    fun check(waiting: List<PlacedPiece>): RemnantCheck {
        rings.forEachIndexed(::classify)
        val findings = lines.associate { (piece, line) ->
            piece.id to finding(line, lines.map { it.second } - line + cutBefore)
        }
        val all = lines.map { it.second } + cutBefore
        // A cut accepted by tape may turn out to be off its line only now.
        val strayed = all.filter { (finding(it, all - it) as? CutFinding.OnLine)?.agreesWithTailor() != true }
        // The furthest that an edge counted as this cut's can lie from its line and still matter to a waiting piece.
        val nearby = 2 * guard + 2 * doubt + (stock.chalk?.reach?.value ?: 0) + LINE_STEP_UM
        fun asSaid(cut: PolygonUm) = Trace(cut, 0.0).samples(LINE_STEP_UM).none { (_, p) ->
            strayed.any { it.ring != cut && it.covers(p, nearby) }
        }
        val stands = (settled + before).flatMap(::restated)
        val openings = newOpenings(findings)
        val gone = goneAreas(findings) + openings
        return RemnantCheck(
            findings, waiting.associate { it.id to room(it.cutLine, asSaid(it.cutLine)) }, gone,
            Um(ceil(doubt).toLong()), explains(gone + stands), openings.size,
            // A piece cut round and left lying has openings all along its own line.
            claimed.filter { findings[it.id] == CutFinding.NotFound }
                .associate { it.id to room(it.cutLine, asSaid(it.cutLine), openings = false) },
            stands,
        )
    }

    private fun classify(index: Int, ring: Trace) {
        var run = mutableListOf<Spot>()
        val found = mutableListOf(run)
        val samples = ring.samples(EDGE_STEP_UM)
        val fresh = samples.map { (side, p) ->
            val kind = kindOf(p)
            if (kind > kinds[index][side]) kinds[index][side] = kind
            kind != EdgeKind.KNOWN && goneBefore.none { it.covers(p, it.spread + doubt) }
        }
        // Starting just after a known point keeps a run that passes the ring's first vertex in one piece.
        val start = fresh.indexOf(false) + 1
        for (k in samples.indices) {
            val i = (start + k) % samples.size
            if (fresh[i]) {
                run += samples[i].second
            } else if (run.isNotEmpty()) {
                run = mutableListOf()
                found += run
            }
        }
        runs += found.filter { it.isNotEmpty() }.map { Run(index, it) }
    }

    private fun kindOf(p: Spot): EdgeKind = when {
        outline.distance(p) <= outline.spread + doubt || holes.any { it.covers(p, it.spread + doubt) } -> EdgeKind.KNOWN
        (lines.map { it.second } + cutBefore).any { it.near(p, guard) && it.distance(p) <= guard } -> EdgeKind.CUT
        else -> EdgeKind.NEW
    }

    /** The most the photo may show past a line that the tailor says was kept to. */
    private fun CutFinding.OnLine.agreesWithTailor() = outward.value <= TAILOR_WORD_UM + doubt

    private fun finding(line: Trace, neighbours: List<Trace>): CutFinding {
        val inside = line.grid(GRID_STEP_UM).toList()
        if (inside.count { !onCloth(it) } * 2 < inside.size || inside.isEmpty()) return CutFinding.NotFound
        var outward = 0.0
        var inward = 0.0
        var worst = 0.0
        var where = line.points.first()
        fun note(p: Spot, distance: Double, past: Boolean) {
            if (past) outward = maxOf(outward, distance) else inward = maxOf(inward, distance)
            if (distance > worst) {
                worst = distance
                where = p
            }
        }
        for ((_, p) in line.samples(LINE_STEP_UM)) {
            val past = !onCloth(p)
            // Between two cuts a few millimetres apart the strip left standing can be too thin to be read as cloth.
            if (past && neighbours.any { it.near(p, guard) && it.distance(p) <= guard }) continue
            note(p, rings.minOf { it.distance(p) }, past)
        }
        for (run in runs) {
            if (run.spots.none { line.near(it, guard) && line.distance(it) <= guard }) continue
            for (p in run.spots) {
                val distance = line.distance(p)
                if (neighbours.any { it.distance(p) < distance }) continue
                note(p, distance, past = !line.contains(p))
            }
        }
        val (out, short) = Um(ceil(outward).toLong()) to Um(ceil(inward).toLong())
        return if (worst + doubt <= guard) {
            CutFinding.OnLine(out, short)
        } else {
            CutFinding.OffLine(out, short, PointUm(Um(where.x.roundToLong()), Um(where.y.roundToLong())))
        }
    }

    private fun cutAsPlanned(findings: Map<PieceId, CutFinding>) = claimed.mapNotNull { piece ->
        val cut = findings[piece.id] as? CutFinding.OnLine ?: return@mapNotNull null
        val off = maxOf(cut.outward.value, cut.inward.value) + ceil(doubt).toLong()
        GoneArea(piece.cutLine, Um(maxOf(off, CUTTING_ALLOWANCE.value)), certain = true)
    }

    /** What the new reading leaves of an area that an earlier check recorded as gone. */
    private fun restated(area: GoneArea): List<GoneArea> {
        val ring = Trace(area.ring, 0.0)
        val inside = ring.grid(GRID_STEP_UM).toList()
        if (!area.certain || inside.isEmpty()) return listOf(area)
        val certain = (settled + before).filter { it.certain }.map { Trace(it.ring, 0.0) }
        val others = (lines.map { it.second } + cutBefore + certain).filter { it.ring != area.ring }
        val finding = finding(ring, others)
        fun reach(out: Um, short: Um) =
            area.copy(uncertainty = Um(maxOf(area.uncertainty.value, out.value + spread, short.value + spread)))
        if (finding is CutFinding.OnLine) return listOf(reach(finding.outward, finding.inward))
        val open = inside.filterNot(::onCloth)
        val seen = rings.indices.drop(1).filter { i -> open.any(rings[i]::contains) }
        // Without a hole that takes in all of it, cloth is missing there that only this area accounts for.
        if (seen.isNotEmpty() && open.all { p -> seen.any { rings[it].contains(p) } }) {
            replacing += seen
            return seen.map(::holeArea)
        }
        val wide = if (finding is CutFinding.OffLine) reach(finding.outward, finding.inward) else area
        return listOf(wide.copy(certain = false))
    }

    private fun holeArea(ring: Int): GoneArea {
        val hole = cloth.frame.nearestSquared(now.holes[ring - 1].ring)
        // A trace that crosses itself still says where the hole is, but not what is certainly missing.
        val sound = PolygonRegionUm(hole).isSimpleRegion()
        return GoneArea(if (sound) hole else hole.boundingBox().ring(), Um(spread), certain = sound)
    }

    private fun GoneArea.trace() = Trace(ring, uncertainty.value.toDouble())

    private fun goneAreas(findings: Map<PieceId, CutFinding>): List<GoneArea> {
        val asPlanned = cutAsPlanned(findings)
        val drawn = asPlanned.map { it.trace() }
        val seen = runs.filter { run -> run.spots.any { p -> drawn.none { it.covers(p, it.spread) } } }
            .filter { it.ring !in replacing || it.isBesideClaim() }
            .distinctBy { if (it.ring == 0) it else it.ring }
            .map { run ->
                if (run.ring > 0) {
                    holeArea(run.ring)
                } else {
                    GoneArea(run.boxToOldEdge(), Um(spread), certain = false)
                }
            }
        return asPlanned + seen
    }

    private fun Run.isBesideClaim() =
        spots.any { p -> lines.any { (_, line) -> line.near(p, guard) && line.covers(p, guard) } }

    private fun newOpenings(findings: Map<PieceId, CutFinding>): List<GoneArea> {
        val known = holes + goneBefore + cutAsPlanned(findings).map { it.trace() }
        return now.avoid.filter { opening ->
            opening.trace().points.any { p -> known.none { it.covers(p, it.spread + doubt) } }
        }.map {
            GoneArea(cloth.frame.nearestSquared(it.ring), Um(it.uncertainty.maxOf { u -> u.value }), certain = false)
        }
    }

    private fun Run.boxToOldEdge(): PolygonUm {
        val ends = listOf(spots.first(), spots.last()).flatMap { p ->
            val reach = outline.distance(p)
            listOf(Spot(p.x - reach, p.y - reach), Spot(p.x + reach, p.y + reach))
        }
        val all = spots + ends
        return Box(
            all.minOf { it.x }.toLong() - 1, all.minOf { it.y }.toLong() - 1,
            all.maxOf { it.x }.toLong() + 1, all.maxOf { it.y }.toLong() + 1,
        ).ring()
    }

    private fun explains(gone: List<GoneArea>): Boolean {
        val known = holes + goneBefore + gone.map { Trace(it.ring, it.uncertainty.value.toDouble()) }
        return outline.grid(GRID_STEP_UM).all { p ->
            onCloth(p) || known.any { it.covers(p, it.spread + doubt) } ||
                outline.distance(p) <= outline.spread + doubt || rings.minOf { it.distance(p) } <= doubt
        }
    }

    private fun room(cut: PolygonUm, asSaid: Boolean, openings: Boolean = true): PieceRoom {
        val reach = stock.chalk?.reach?.value ?: 0
        // Its neighbours were planned nearer than the guard, so what was cut out as planned is judged by its edges.
        val others = before.filterNot { it.certain }
        val left = (cloth.without(others) as? ClothSquaring.Squared)?.cloth
        if (left == null || !left.clearsMeasuredCloth(cut, Um(stock.guard.value + reach))) return PieceRoom.LOST
        fun kept(kind: EdgeKind, doubt: Um) = Um(
            doubt.value + reach + when (kind) {
                EdgeKind.CUT -> 0
                EdgeKind.KNOWN -> (stock.guard.value + 1) / 2
                EdgeKind.NEW -> stock.guard.value
            },
        )
        fun MeasuredRing.charged(index: Int) =
            copy(uncertainty = uncertainty.mapIndexed { i, doubt -> kept(kinds[index][i], doubt) })
        val charged = MeasuredCloth(
            now.outline.charged(0), now.holes.mapIndexed { i, hole -> hole.charged(i + 1) }, emptyList(), now.grain,
            now.avoid.filter {
                openings
            }.map { area -> area.copy(uncertainty = area.uncertainty.map { kept(EdgeKind.NEW, it) }) },
        )
        if (SquaredCloth(charged, cloth.frame, cloth.inner, cloth.outer).clearsMeasuredCloth(cut, Um(0))) {
            return PieceRoom.SAFE
        }
        return if (asSaid && clearsAllButCuts(cut, charged)) PieceRoom.UNPROVEN else PieceRoom.LOST
    }

    private fun clearsAllButCuts(cut: PolygonUm, charged: MeasuredCloth): Boolean {
        val edges = mutableListOf<Pair<LineUm, Um>>()
        for ((index, ring) in (listOf(charged.outline) + charged.holes).withIndex()) {
            ring.ring.sides().forEachIndexed { i, side ->
                if (kinds[index][i] != EdgeKind.CUT) edges += side to ring.uncertainty[i]
            }
        }
        if (!cloth.staysFrom(cut, edges)) return false
        // A hole or an opening can lie wholly inside the piece, far from its line.
        val others = charged.holes.filterIndexed { i, _ -> kinds[i + 1].any { it != EdgeKind.CUT } }
        val open = MeasuredCloth(approved.outline, emptyList(), emptyList(), approved.grain, charged.avoid + others)
        if (!SquaredCloth(open, cloth.frame, cloth.inner, cloth.outer).clearsMeasuredCloth(cut, Um(0))) return false
        val piece = Trace(cut, 0.0)
        return (piece.grid(GRID_STEP_UM) + piece.samples(LINE_STEP_UM).map { it.second }).none { p ->
            !onCloth(p) && rings.minOf { it.distance(p) } > doubt
        }
    }

    private companion object {
        const val EDGE_STEP_UM = 2_000.0
        const val LINE_STEP_UM = 5_000.0
        const val GRID_STEP_UM = 10_000.0
        const val TAILOR_WORD_UM = 3_000.0
    }
}
