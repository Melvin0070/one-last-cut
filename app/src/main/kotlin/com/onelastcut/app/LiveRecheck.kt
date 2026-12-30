package com.onelastcut.app

import com.onelastcut.core.model.Axis
import com.onelastcut.core.model.CaptureMode
import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.ClothSizeSource
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Rigid2D
import com.onelastcut.core.model.StaleResult
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.UncertainPolygon
import com.onelastcut.core.planning.CUTTING_ALLOWANCE
import com.onelastcut.core.planning.CutFinding
import com.onelastcut.core.planning.MeasuredCloth
import com.onelastcut.core.planning.MeasuredRing
import com.onelastcut.core.planning.PieceRoom
import com.onelastcut.core.planning.PlacedPiece
import com.onelastcut.core.planning.SquaredStock
import com.onelastcut.core.planning.checkRemnant
import com.onelastcut.vision.rectify.ClothRegistration
import com.onelastcut.vision.rectify.RigidStalePlanCheck
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToLong
import kotlin.math.sin

/**
 * What the tailor says before the check. [onLine] is their word that every cut stayed within 3 mm of its line, which is
 * how close two pieces are planned and finer than a photo shows, and that nothing else was cut or torn, which no tape
 * would show.
 */
internal data class CutClaim(val pieces: Set<String>, val onLine: Boolean)

/** The tailor's tape after a cut, in millimetres, and a box around any place where a cut went past its line. */
internal data class TapeRemnant(val length: String, val width: String, val box: FlawBox?)

/** Why nothing can be said, so the plan stays as it was and the pieces stay unchecked. */
internal enum class RecheckRefusal(val byTape: Boolean = false) {
    NO_PHOTO_PLAN,
    PHOTO_REFUSED,
    UNREADABLE,
    NO_MATCH,
    TURNED,
    CUT_NOT_FOUND,
    UNEXPLAINED,
    TAPE_LONGER(byTape = true),
    TAPE_SHORTER(byTape = true),
    TAPE_BOX(byTape = true),

    /** A photo has shown a change, and a tape cannot take that back. */
    PHOTO_DISPUTES(byTape = true),
    NO_PLAN,
}

internal sealed interface RecheckReport {
    /** [scan] has the camera's or the audit's own reason. */
    data class CannotTell(val reason: RecheckRefusal, val scan: ClothScan? = null) : RecheckReport

    /**
     * [findings] is empty after a tape check, which measures no cut. [lost] are pieces still to cut whose approved
     * place is not proven to be free, and claimed pieces that were not found cut and whose place another cut has reached.
     */
    class Checked(
        val source: ClothSizeSource,
        val claimed: List<CutOut>,
        val findings: Map<String, CutFinding>,
        val lost: List<String>,
        private val sizes: RemnantRecord,
        /** Nothing is left to cut after these pieces. */
        private val last: Boolean,
        /** Those of [lost] that only want the tailor's word about a cut nearby. The photo itself shows nothing wrong. */
        private val unsaid: Set<String> = emptySet(),
    ) : RecheckReport {
        /** The photo shows that the plan cannot go on, whatever the tailor says. */
        val broken get() = !unsaid.containsAll(lost) || (misplaced.isNotEmpty() && !last)

        /** Pieces that were cut somewhere else than marked. Unless the tailor can use one, it has to be cut again. */
        val misplaced get() = findings.filterValues { it == CutFinding.NotFound }.keys

        /** A misplaced cut ends the plan even if every other place is free, because later checks look at its line. */
        fun holds(spoiled: Set<String>) =
            usable(spoiled).containsAll(lost) && spoiled.isEmpty() && (misplaced.isEmpty() || last)

        fun usable(spoiled: Set<String>) = claimed.map { it.id }.toSet() - spoiled

        fun record(spoiled: Set<String>) =
            sizes.copy(remnant = sizes.remnant.copy(cut = sizes.remnant.cut + claimed.filter { it.id !in spoiled }))

        fun deviation(spoiled: Set<String>): Map<PieceId, Um> = findings.filterKeys { it !in spoiled }
            .mapNotNull { (id, finding) ->
                when (finding) {
                    is CutFinding.OnLine -> maxOf(finding.outward, finding.inward)
                    is CutFinding.OffLine -> maxOf(finding.outward, finding.inward)
                    CutFinding.NotFound -> null
                }?.let { PieceId(id) to it }
            }.toMap()

        private fun maxOf(a: Um, b: Um) = if (a.value >= b.value) a else b
    }
}

/** One visit to the check. [open] are the marked pieces that may be cut, and [still] the photo behind [report]. */
internal data class RecheckSession(
    val open: List<StudioStep>,
    val claim: CutClaim? = null,
    val report: RecheckReport? = null,
    val still: OrderPhoto? = null,
)

/** The photo shows cloth missing where the plan needs it, or that nothing explains. The plan is locked from here on. */
internal val RecheckReport.disputes
    get() = when (this) {
        is RecheckReport.CannotTell -> reason == RecheckRefusal.UNEXPLAINED
        is RecheckReport.Checked -> source != ClothSizeSource.TAPE && broken
    }

/** What the run log keeps of a photo check: how the new outline compared with the planned one. */
internal class PhotoRecheck(val report: RecheckReport, val shape: StaleResult?)

/** Pieces whose every step is marked and that no check has found cut yet, in marking order. */
internal fun LiveTicket.uncheckedCuts(marking: StudioMarking): List<StudioStep> {
    val known = remnant?.cut.orEmpty().map { it.id }.toSet()
    return marking.steps.withIndex().filterNot { it.value.chalks }.groupBy { it.value.piece }
        .filter { (piece, steps) -> piece !in known && steps.last().index <= point }
        .map { (_, steps) -> steps.first().value }
}

/** Whether a photo can be compared with this plan at all: only a plan made on a photographed outline has one to match. */
internal val LiveTicket.photoRecheckable get() = input.photo?.outline != null

/** Decides what a check after a cut shows. It changes nothing; the order acts on the report. */
internal object Recheck {
    private val check = RigidStalePlanCheck()

    private class Plan(val stock: SquaredStock, val marking: StudioMarking, val claimed: List<CutOut>) {
        val waiting = mutableListOf<PlacedPiece>()
    }

    private fun plan(ticket: LiveTicket, claim: CutClaim): Plan? {
        val marking = StudioMarker.marking(ticket) ?: return null
        val open = ticket.uncheckedCuts(marking).map { it.piece }
        if (claim.pieces.isEmpty() || !open.containsAll(claim.pieces)) return null
        val stock = LivePlanning.stock(ticket.input) ?: LivePlanning.tapeStock(ticket.input) ?: return null
        val turns = checkNotNull(ticket.chosen?.fit).layout.placements.associate { it.pieceId.value to it.turn }
        val claimed = claim.pieces.sorted().map { CutOut(it, turns.getValue(it), marking.cuts.getValue(it)) }
        val known = ticket.remnant?.cut.orEmpty().map { it.id }
        return Plan(stock, marking, claimed).apply {
            for ((id, line) in marking.cuts) if (id !in claim.pieces && id !in known) waiting += placed(id, line)
        }
    }

    private fun placed(id: String, line: PolygonUm) = PlacedPiece(PieceId(id), line)

    /** Cut since this plan was approved, by an earlier check. */
    private fun LiveTicket.since() = remnant?.cut.orEmpty() - input.remnant?.cut.orEmpty().toSet()

    fun byTape(ticket: LiveTicket, claim: CutClaim, tape: TapeRemnant): RecheckReport {
        fun refuse(reason: RecheckRefusal) = RecheckReport.CannotTell(reason)
        if (ticket.disputed) return refuse(RecheckRefusal.PHOTO_DISPUTES)
        val plan = plan(ticket, claim) ?: return refuse(RecheckRefusal.NO_PLAN)
        val input = ticket.input
        val sized = input.copy(length = tape.length, width = tape.width, flaw = null)
        if (!sized.measured) return refuse(RecheckRefusal.TAPE_BOX)
        val (length, width) = LivePlanning.tapeSize(input) ?: return refuse(RecheckRefusal.NO_PLAN)
        val short = listOf(length to tape.length, width to tape.width)
            .map { (planned, now) -> planned.value - now.toLong() * 1_000 }
        val same = plan.stock.guard.value / 2
        // An edge read a little inside the cloth's own makes the tape longer, never the cloth shorter.
        val read = 2 * (input.photo?.outline?.uncertainty?.value ?: 0)
        if (short.any { it < -same - read }) return refuse(RecheckRefusal.TAPE_LONGER)
        val box = tape.box?.takeUnless { claim.onLine }
        if (!claim.onLine && (box == null || box.buffered(tape.length, tape.width) == null)) {
            return refuse(RecheckRefusal.TAPE_BOX)
        }
        val before = ticket.remnant ?: Remnant()
        // The tape does not say how far inside its line a cut may have stopped, so only a cut on its line is certain.
        val gone = plan.claimed.map { LostCloth(it.line, CUTTING_ALLOWANCE, certain = claim.onLine) }
        val now = before.copy(lost = before.lost + gone, boxes = before.boxes + listOfNotNull(box))
        val waiting = plan.waiting.map { it.id.value }
        if (short.any { it > same }) {
            // Marks run from the photographed edges, and the tape does not say which of them is gone.
            if (input.photo != null) return refuse(RecheckRefusal.TAPE_SHORTER)
            val (dx, dy) = short.map { it.coerceAtLeast(0) }
            val flaw = input.flaw?.shifted(dx, dy, tape)
            val left = now.copy(
                lost = now.lost.map { it.shifted(dx, dy) },
                boxes =
                before.boxes.mapNotNull { it.shifted(dx, dy, tape) } +
                    listOfNotNull(box),
            )
            val record = RemnantRecord(tape.length, tape.width, flaw, left)
            // Every place was measured from edges that may have moved.
            return RecheckReport.Checked(
                ClothSizeSource.TAPE, plan.claimed, emptyMap(), waiting, record, waiting.isEmpty(),
            )
        }
        val boxed = LivePlanning.stock(input.copy(remnant = Remnant(boxes = now.boxes)))
            ?: return refuse(RecheckRefusal.TAPE_BOX)
        val reach = plan.stock.chalk?.reach?.value ?: 0
        val lost = plan.waiting.filterNot {
            boxed.cloth.clearsMeasuredCloth(it.cutLine, Um(boxed.guard.value + reach))
        }.map { it.id.value }
        val record = RemnantRecord(input.length, input.width, input.flaw, now)
        return RecheckReport.Checked(
            ClothSizeSource.TAPE, plan.claimed, emptyMap(), lost, record, waiting.isEmpty(),
        )
    }

    /**
     * Whichever end was cut off, the old place and the one moved up by the whole difference lie in the grown area. It
     * blocks a fit and proves nothing.
     */
    private fun LostCloth.shifted(dx: Long, dy: Long): LostCloth {
        val (xs, ys) = ring.vertices.map { it.x.value } to ring.vertices.map { it.y.value }
        val area = PhotoArea(Um(xs.min() - dx), Um(ys.min() - dy), Um(xs.max()), Um(ys.max()))
        return LostCloth(area.ring(), uncertainty, certain = false)
    }

    private fun FlawBox.shifted(dx: Long, dy: Long, tape: TapeRemnant): FlawBox? {
        val x0 = (left.toLong() - dx / 1_000).coerceAtLeast(0)
        val y0 = (top.toLong() - dy / 1_000).coerceAtLeast(0)
        val x1 = minOf(right.toLong(), tape.length.toLong())
        val y1 = minOf(bottom.toLong(), tape.width.toLong())
        return if (x0 < x1 && y0 < y1) FlawBox("$x0", "$x1", "$y0", "$y1") else null
    }

    fun byPhoto(ticket: LiveTicket, claim: CutClaim, trace: ClothTrace): PhotoRecheck {
        fun refuse(reason: RecheckRefusal, scan: ClothScan? = null, shape: StaleResult? = null) =
            PhotoRecheck(RecheckReport.CannotTell(reason, scan), shape)
        val approved = ticket.input.photo?.outline ?: return refuse(RecheckRefusal.NO_PHOTO_PLAN)
        val traced = when (trace) {
            is ClothTrace.Refused -> return refuse(RecheckRefusal.PHOTO_REFUSED, trace.scan)
            is ClothTrace.Traced -> trace
        }
        val plan = plan(ticket, claim) ?: return refuse(RecheckRefusal.NO_PLAN)
        val now = traced.shape.scanned(approved.guard) ?: return refuse(RecheckRefusal.UNREADABLE)
        val before = ticket.remnant ?: Remnant()
        val frame = plan.stock.cloth.frame
        // An uncertain area is only roughly where the photo shows its edge. Left out, a cloth lying turned could pass.
        val cutBefore = before.lost.map { it.ring }
        val expected = approved.copy(
            holes = approved.holes + (cutBefore + plan.claimed.map { it.line }).map { ring ->
                ring.vertices.map(frame::toMeasured)
            },
        )
        val guard = Mm(plan.stock.guard.value / 1_000.0)
        val (planned, seen) = expected.record() to now.record()
        val shape = check.compare(planned, seen, guard)
        val found = when (val result = check.register(planned, seen, guard)) {
            is ClothRegistration.Refused -> return refuse(
                when (result.reason) {
                    ClothRegistration.Reason.UNREADABLE -> RecheckRefusal.UNREADABLE
                    ClothRegistration.Reason.NO_MATCH -> RecheckRefusal.NO_MATCH
                    ClothRegistration.Reason.TURNED -> RecheckRefusal.TURNED
                },
                shape = shape,
            )
            is ClothRegistration.Registered -> result
        }
        val moved = ceil(found.doubt.value * 1_000).toLong() + 1
        val reading = now.back(found.move, moved, traced.gaps.filterNot { ticket.answeredSound(it, found.move) })
        val (settled, since) = before.lost.partition { it in ticket.input.remnant?.lost.orEmpty() }
        val result = checkRemnant(
            plan.stock, since.map { it.area() },
            ticket.since().map { placed(it.id, it.line) }, plan.claimed.map { placed(it.id, it.line) }, plan.waiting,
            reading, settled.map { it.area() },
        )
        if (!result.explained) return refuse(RecheckRefusal.UNEXPLAINED, shape = shape)
        val findings = result.findings.mapKeys { it.key.value }
        val gone = (result.earlier + result.gone).map { LostCloth(it.ring, it.uncertainty, it.certain) }
        val missing = findings.filterValues { it == CutFinding.NotFound }
        val broken = (result.room + result.uncut).filterValues { it == PieceRoom.LOST }
        val lost = broken + result.room.filterValues { it == PieceRoom.UNPROVEN && !claim.onLine }
        // A piece cut round and left lying shows as thin openings along its line.
        val solid = result.gone.size - result.openings
        // Not finding one cut never hides that another has reached a piece still to cut.
        if (broken.isEmpty() && missing.isNotEmpty() && solid <= findings.size - missing.size) {
            return refuse(RecheckRefusal.CUT_NOT_FOUND, shape = shape)
        }
        val record = RemnantRecord(
            ticket.input.length, ticket.input.width, ticket.input.flaw, before.copy(lost = gone),
        )
        return PhotoRecheck(
            RecheckReport.Checked(
                ClothSizeSource.PHOTO_ESTIMATE, plan.claimed, findings, lost.keys.map { it.value }, record,
                plan.waiting.isEmpty(), lost.filterValues { it == PieceRoom.UNPROVEN }.map { it.key.value }.toSet(),
            ),
            shape,
        )
    }

    private fun ScannedOutline.record(): ClothRecord {
        fun ring(points: List<PointUm>) = UncertainPolygon(
            points.map { PointMm(Mm(it.x.value / 1e3), Mm(it.y.value / 1e3)) },
            List(points.size) { Mm(uncertainty.value / 1e3) },
        )
        return ClothRecord(
            ring(outer), holes.map(::ring), emptyList(), emptyList(), PrintRepeat.None, Axis.X, oneWay = false,
            tableToCloth = null, captureMode = CaptureMode.CLASSIC, corrections = 0, partial = false,
        )
    }

    /** This reading as it would lie in the planned photo's top view, with [doubt] about the move added to every edge. */
    private fun ScannedOutline.back(move: Rigid2D, doubt: Long, gaps: List<ScanGap>): MeasuredCloth {
        fun ring(points: List<PointUm>, spread: Long) =
            MeasuredRing(PolygonUm(points.map { it.back(move) }), List(points.size) { Um(spread + doubt) })
        val plain = measured(emptyList())
        return plain.copy(
            outline = ring(outer, uncertainty.value), holes = holes.map { ring(it, uncertainty.value) },
            avoid = gaps.map { ring(it.area.ring().vertices, EDGE_UM) },
        )
    }

    private fun PointUm.back(move: Rigid2D): PointUm {
        val angle = Math.toRadians(move.rotationDeg)
        val px = x.value - move.translation.dx.value * 1_000
        val py = y.value - move.translation.dy.value * 1_000
        return PointUm(
            Um((px * cos(angle) + py * sin(angle)).roundToLong()),
            Um((-px * sin(angle) + py * cos(angle)).roundToLong()),
        )
    }

    /** The tailor already looked at this opening on the cloth and said that it is not a hole. */
    private fun LiveTicket.answeredSound(gap: ScanGap, move: Rigid2D): Boolean {
        val corners = gap.area.ring().vertices.map { it.back(move) }
        return scan?.skipped.orEmpty().filter { it.answer == GapAnswer.NOT_A_HOLE }.any { old ->
            // The same size as well as the same place, or a new slit inside an old crease's box would pass for it.
            listOf(
                corners.minOf { it.x.value } to old.area.left, corners.maxOf { it.x.value } to old.area.right,
                corners.minOf { it.y.value } to old.area.top, corners.maxOf { it.y.value } to old.area.bottom,
            ).all { (now, then) -> abs(now - then.value) <= SAME_OPENING_UM }
        }
    }

    /** Two reads of one opening, each off by up to the edge uncertainty, and the move between them. */
    private const val SAME_OPENING_UM = 8_000L
}

/** For the run log, in English like every entry there. */
internal fun RecheckReport.logged(claim: CutClaim): String {
    val said = "Cut check of ${claim.pieces.sorted().joinToString()}, tailor says " +
        if (claim.onLine) "within 3 mm of the lines" else "past a line"
    return when (this) {
        is RecheckReport.CannotTell -> "$said. Cannot tell: ${listOfNotNull(reason.name, scan?.message).joinToString()}"
        is RecheckReport.Checked -> {
            val by = if (source == ClothSizeSource.TAPE) "by tape" else "by photo"
            val read = findings.map { (id, finding) ->
                when (finding) {
                    is CutFinding.OnLine -> "$id on its line"
                    is CutFinding.OffLine ->
                        "$id off its line, ${finding.outward.mm()} mm out and ${finding.inward.mm()} mm in"
                    CutFinding.NotFound -> "$id not where it was marked"
                }
            }
            val rest = if (lost.isEmpty()) "Rest keeps its places" else "No proven place for ${lost.joinToString()}"
            (listOf("$said, $by") + read + rest).joinToString(". ")
        }
    }
}

internal fun Um.mm() = (abs(value) + 500) / 1_000
