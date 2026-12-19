package com.onelastcut.core.solver

import com.onelastcut.core.model.Axis
import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.DraftPoint
import com.onelastcut.core.model.JoinId
import com.onelastcut.core.model.JoinKind
import com.onelastcut.core.model.JoinProposal
import com.onelastcut.core.model.Link
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Piece
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.Polygon
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class IntactFirstJoinSolverTest {
    private val solver = IntactFirstJoinSolver()

    @Test
    fun `certified explicit proposal and layout cannot be changed after publication`() = runBlocking<Unit> {
        val seam = left.seamLine.vertices.toMutableList()
        val cut = left.cutLine.vertices.toMutableList()
        val edges = left.draftPoints.first().edges.toMutableSet()
        val marks = left.draftPoints.toMutableList().apply { this[0] = first().copy(edges = edges) }
        val turns = left.turns.toMutableSet()
        val borders = left.borderEdges.toMutableSet()
        val pieces = mutableListOf(
            left.copy(
                seamLine = Polygon(seam), cutLine = Polygon(cut), draftPoints = marks, turns = turns,
                borderEdges = borders,
            ),
            right,
        )
        val input = option.copy(proposal = proposal.copy(pieces = pieces))
        val fit = assertIs<Verdict.FitsWithJoin>(solver.decide(narrow, budget, listOf(input), allowed).verdict)
        val published = fit.join.pieces.first()
        seam.clear()
        cut.clear()
        edges.clear()
        marks.clear()
        turns.clear()
        pieces.clear()
        assertEquals(proposal, fit.join)
        assertFailsWith<UnsupportedOperationException> { (fit.join.pieces as MutableList).clear() }
        assertFailsWith<UnsupportedOperationException> { (published.seamLine.vertices as MutableList).clear() }
        assertFailsWith<UnsupportedOperationException> { (published.cutLine.vertices as MutableList).clear() }
        assertFailsWith<UnsupportedOperationException> { (published.draftPoints as MutableList).clear() }
        assertFailsWith<UnsupportedOperationException> { (published.draftPoints.first().edges as MutableSet).clear() }
        assertFailsWith<UnsupportedOperationException> { (published.borderEdges as MutableSet).clear() }
        assertFailsWith<UnsupportedOperationException> { (published.turns as MutableSet).clear() }
        assertFailsWith<UnsupportedOperationException> { (fit.layout.placements as MutableList).clear() }
        assertFailsWith<UnsupportedOperationException> { (fit.layout.foldLines as MutableList).clear() }
        assertFailsWith<UnsupportedOperationException> { (fit.basis.turns as MutableSet).clear() }
    }

    @Test
    fun `an intact fit takes precedence over even a malformed join option`() = runBlocking<Unit> {
        val roomy = narrow.copy(cloth = rect(0, 0, 130_000, 60_000))
        val unchanged = assertIs<Verdict.Fits>(BitLayoutSolver().decide(roomy, budget))
        val invalid = option.copy(proposal = proposal.copy(pieces = emptyList()))
        val run = solver.decide(roomy, budget, listOf(invalid), allowed)
        val fit = assertIs<Verdict.Fits>(run.verdict)
        assertEquals(unchanged.layout, fit.layout)
        assertEquals(fit, run.intact)
        assertEquals(0, fit.basis.joinsTried)
    }

    @Test
    fun `a proved width miss can fit as two centre back halves with allowances`() = runBlocking<Unit> {
        // The intact piece is 42 mm across 32 mm cloth. Two 23 x 50 mm halves fit along 130 mm grain.
        val run = solver.decide(narrow, budget, listOf(option), allowed)
        val miss = assertIs<Verdict.NoFit>(run.intact)
        assertEquals(Proof.NONE_ANYWHERE, miss.basis.proof)
        val fit = assertIs<Verdict.FitsWithJoin>(run.verdict, run.verdict.toString())
        assertEquals(Proof.SAFE_LAYOUT, fit.basis.proof)
        assertEquals(proposal, fit.join)
        assertEquals(setOf(left.id, right.id), fit.layout.placements.map { it.pieceId }.toSet())
        assertEquals(listOf(Turn.DEG_0), fit.layout.placements.map { it.turn }.distinct())
        assertTrue(fit.layout.placements.all { !it.mirrored && it.layers == 1 })
        assertTrue(fit.basis.nodes > miss.basis.nodes)
        assertEquals(1, fit.basis.joinsTried)
    }

    @Test
    fun `untouched pieces and their allowed turns survive substitution`() = runBlocking<Unit> {
        val other = narrow.pieces.single().copy(
            id = PieceId("cuff"), cutLine = rect(1_000, 1_000, 6_000, 6_000), turns = setOf(Turn.DEG_180),
        )
        val run = solver.decide(narrow.copy(pieces = narrow.pieces + other), budget, listOf(option), allowed)
        val fit = assertIs<Verdict.FitsWithJoin>(run.verdict, run.verdict.toString())
        assertEquals(3, fit.layout.placements.size)
        assertEquals(Turn.DEG_180, fit.layout.placements.single { it.pieceId == other.id }.turn)
        assertEquals(setOf(left.id, right.id, other.id), fit.layout.placements.map { it.pieceId }.toSet())
    }

    @Test
    fun `tight baseline is not clearance to try a replacement`() = runBlocking<Unit> {
        val tight = problem(rect(103, -57, 105, -55), listOf(rect(-24, 32, -22, 34)), grid = 9)
        val run = solver.decide(tight, budget, listOf(option), allowed)
        assertIs<Verdict.Tight>(run.intact)
        assertEquals(Proof.INCOMPLETE, assertIs<Verdict.Unresolved>(run.verdict).basis.proof)
        assertEquals(0, run.verdict.basis.joinsTried)
    }

    @Test
    fun `do not claim a global miss with absent unsearched or exhausted candidates`() = runBlocking<Unit> {
        val tooSmall = narrow.copy(cloth = rect(0, 0, 130_000, 13_000))
        for ((input, options) in listOf(narrow to emptyList(), tooSmall to listOf(option))) {
            val run = solver.decide(input, budget, options, allowed)
            assertIs<Verdict.NoFit>(run.intact)
            assertEquals(Proof.INCOMPLETE, assertIs<Verdict.Unresolved>(run.verdict).basis.proof)
            assertEquals(options.size, run.verdict.basis.joinsTried)
        }
    }

    @Test
    fun `a supplied draft is not permission to search a join family`() = runBlocking<Unit> {
        for (allowList in listOf(emptySet(), setOf(JoinId("underarm_piecing")))) {
            val run = solver.decide(narrow, budget, listOf(option), allowList)
            assertIs<Verdict.NoFit>(run.intact)
            val refusal = assertIs<Verdict.Unresolved>(run.verdict)
            assertEquals(0, refusal.basis.joinsTried)
            assertTrue(refusal.reason.contains("not approved"))
        }
    }

    @Test
    fun `reject detached wrong panel identities missing allowances and unsupported options`() = runBlocking<Unit> {
        val malformed = listOf(
            option.copy(parent = parent.copy(cutLine = mmRect(-1, -1, 42, 49))),
            option.copy(proposal = proposal.copy(splits = PieceId("missing"))),
            option.copy(proposal = proposal.copy(pieces = listOf(left, right.copy(id = left.id)))),
            option.copy(proposal = proposal.copy(pieces = listOf(left, right.copy(id = parent.id)))),
            option.copy(proposal = proposal.copy(pieces = listOf(left, right.copy(cutLine = mmRect(20, -1, 41, 49))))),
            option.copy(proposal = proposal.copy(pieces = listOf(left, right.copy(turns = setOf(Turn.DEG_90))))),
            option.copy(proposal = proposal.copy(pieces = listOf(left, right.copy(mirrorOf = left.id)))),
            option.copy(proposal = proposal.copy(pieces = listOf(left, right.copy(draftPoints = emptyList())))),
            option.copy(proposal = proposal.copy(join = JoinId("underarm_piecing"))),
            option.copy(proposal = proposal.copy(splitAt = Um(15_000))),
            option.copy(proposal = proposal.copy(kind = JoinKind.DESIGN)),
        )
        for (invalid in malformed) {
            val run = solver.decide(narrow, budget, listOf(invalid, option), allowed)
            assertIs<Verdict.NoFit>(run.intact)
            assertIs<Verdict.Unresolved>(run.verdict, "Unsupported option must not silently fall through: $invalid")
            assertEquals(0, run.verdict.basis.joinsTried)
        }
    }

    @Test
    fun `active uncertainty unsupported print pair and links do not clear the gate`() = runBlocking<Unit> {
        val paired = narrow.pieces.single().copy(pairOf = left.id)
        val cases = listOf(
            narrow.copy(repeat = PrintRepeat.Irregular), narrow.copy(pieces = listOf(paired)),
            narrow.copy(links = listOf(Link.SameTurn(parent.id, left.id))),
        )
        for (input in cases) {
            val run = solver.decide(input, budget, listOf(option), allowed)
            assertIs<Verdict.Unresolved>(run.verdict)
            assertEquals(0, run.verdict.basis.joinsTried)
        }
        val timedOut = solver.decide(narrow, Budget(0, 100_000), listOf(option), allowed)
        assertIs<Verdict.Unresolved>(timedOut.verdict)
        assertEquals(0, timedOut.verdict.basis.joinsTried)
        val pending = solver.decide(narrow, budget, listOf(option), allowed, hasPendingUncertainty = true)
        assertIs<Verdict.Unresolved>(pending.verdict)
        assertNull(pending.intact)
    }

    @Test
    fun `shared node cap does not restart for the replacement`() = runBlocking<Unit> {
        val complete = solver.decide(narrow, budget, listOf(option), allowed)
        val fit = assertIs<Verdict.FitsWithJoin>(complete.verdict, complete.verdict.toString())
        val intact = assertIs<Verdict.NoFit>(complete.intact)
        val cap = fit.basis.nodes - 1
        assertTrue(cap >= intact.basis.nodes && cap > 0)
        val capped = solver.decide(narrow, Budget(budget.millis, cap), listOf(option), allowed)
        assertIs<Verdict.NoFit>(capped.intact)
        assertEquals(Proof.INCOMPLETE, assertIs<Verdict.Unresolved>(capped.verdict).basis.proof)
        assertEquals(cap, capped.verdict.basis.nodes)
    }

    private fun mmRect(x0: Int, y0: Int, x1: Int, y1: Int) = Polygon(
        listOf(mmPoint(x0, y0), mmPoint(x1, y0), mmPoint(x1, y1), mmPoint(x0, y1)),
    )

    private fun mmPoint(x: Int, y: Int) = PointMm(Mm(x.toDouble()), Mm(y.toDouble()))

    private val narrow =
        problem(rect(0, 0, 130_000, 32_000), listOf(rect(-1_000, -41_000, 49_000, 1_000)), grid = 2_000)
    private val parent = Piece(
        narrow.pieces.single().id, "back", mmRect(0, 0, 40, 48), mmRect(-1, -1, 41, 49),
        null, null, Axis.Y, setOf(Turn.DEG_0), emptySet(), null, emptyList(),
    )
    private val left = half("back_l", mmRect(0, 0, 20, 48), mmRect(-1, -1, 22, 49))
    private val right = half("back_r", mmRect(20, 0, 40, 48), mmRect(18, -1, 41, 49))
    private val proposal = JoinProposal(
        JoinId("cb_seam"), JoinKind.HIDDEN, parent.id, Um(20_000), listOf(left, right), "join.worn.centre_back",
    )
    private val option = ApprovedJoinOption(parent, proposal)
    private val allowed = setOf(proposal.join, JoinId("underarm_piecing"))

    private fun half(id: String, seam: Polygon, cut: Polygon) = parent.copy(
        id = PieceId(id), name = id, seamLine = seam, cutLine = cut,
        draftPoints = listOf(
            DraftPoint("join_start", mmPoint(20, 0), setOf("join"), "join.start"),
            DraftPoint("join_end", mmPoint(20, 48), setOf("join"), "join.end"),
        ),
    )
}
