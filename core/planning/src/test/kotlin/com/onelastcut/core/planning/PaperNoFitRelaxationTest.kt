package com.onelastcut.core.planning

import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.Change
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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.runBlocking

/**
 * Paper-style analogues of the field-kit no-fit slots (docs/plans/06 section 3.1, N4 to N6) plus a
 * two-piece area conflict. Each expected first relaxation is derived by hand in the comment above
 * the case from the stated rectangles alone. These are synthetic desk cases, not the executed P6
 * paper corpus. Units below are hand units; geometry is scaled by [SCALE] um so that every
 * margin spans several 10 um search cells. They pin the diagnostic ordering, not field outcomes.
 */
private const val SCALE = 10L

class PaperNoFitRelaxationTest {
    private val budget = Budget(20_000, 5_000_000)
    private val back = PieceId("back")
    private val front = PieceId("front")

    /** N4 analogue: cloth usable span 32 x 72. The piece is 40 x 40, so it is wider than the cloth
     * in both turns. Ladder 36 then 24: 36 > 32 still misses, 24 <= 32 fits. Hand answer: 24. */
    @Test
    fun `N4 cloth narrower than the piece in every turn offers the first width that fits`() = runBlocking<Unit> {
        val problem = problem(rect(-1, -1, 31, 71), piece(back, 40, 40, setOf(Turn.DEG_0, Turn.DEG_90)))
        val result = checked(problem, listOf(redraft(problem, back, 36, 40), redraft(problem, back, 24, 40)))
        assertEquals(ShortfallDetection.SinglePiece(back), result.conflict)
        assertEquals(listOf(Proof.NONE_ANYWHERE, Proof.SAFE_LAYOUT), result.relaxationProbes.map { it.proof() })
        assertEquals(Change.ShortenSleeve(Um(24 * SCALE)), found(result))
    }

    /** N5 analogue: a full-width flaw across y 40..60 splits a 32 x 102 cloth into two regions about
     * 41 long. A 70-long grainwise piece would fit if the flaw were ignored but fits neither region.
     * Ladder 60 then 30: 60 misses both regions, 30 fits one with room. Hand answer: 30. */
    @Test
    fun `N5 flaw band splitting the cloth offers the first length one region holds`() = runBlocking<Unit> {
        val problem = problem(rect(-1, -1, 31, 71), piece(back, 8, 70, setOf(Turn.DEG_0)))
            .copy(cloth = rect(-1, -1, 31, 101), flaws = listOf(rect(-1, 40, 31, 60)))
        val result = checked(problem, listOf(redraft(problem, back, 8, 60), redraft(problem, back, 8, 30)))
        assertEquals(listOf(Proof.NONE_ANYWHERE, Proof.SAFE_LAYOUT), result.relaxationProbes.map { it.proof() })
        assertEquals(Change.ShortenSleeve(Um(30 * SCALE)), found(result))
    }

    /** N6 analogue: the near miss. The cloth spans 100 across with a 20 guard ring on every edge, so
     * 60 is usable. A 90-wide piece would fit with the ring ignored but not with it. The ring is
     * never relaxed: the first redraft (85) still misses, the second (50) fits. Hand answer: 50. */
    @Test
    fun `N6 near miss keeps the guard ring and offers the first redraft inside it`() = runBlocking<Unit> {
        val problem = problem(rect(0, 0, 100, 60), piece(back, 90, 8, setOf(Turn.DEG_0)))
            .copy(edgeGuard = List(4) { Um(20 * SCALE) })
        val result = checked(problem, listOf(redraft(problem, back, 85, 8), redraft(problem, back, 50, 8)))
        val probes = result.relaxationProbes
        assertEquals(listOf(Proof.NONE_ANYWHERE, Proof.SAFE_LAYOUT), probes.map { it.proof() })
        assertEquals(result.baseline.verdict.basis.guard, probes.last().solve.verdict.basis.guard)
        assertEquals(Change.ShortenSleeve(Um(50 * SCALE)), found(result))
    }

    /** Area conflict: 32 x 122 cloth, two 28 x 70 panels grainwise. Each fits alone, together they
     * need 140 of length. Ladder on the front: 60 (130 total, misses), 40 (110 total, fits). The
     * conflict names both pieces, and the hand answer is 40. */
    @Test
    fun `two-piece area conflict names both pieces and offers the first length that fits`() = runBlocking<Unit> {
        val problem = problem(
            rect(-1, -1, 31, 121),
            piece(back, 28, 70, setOf(Turn.DEG_0)),
            piece(front, 28, 70, setOf(Turn.DEG_0)),
        )
        val result = checked(problem, listOf(redraft(problem, front, 28, 60), redraft(problem, front, 28, 40)))
        assertEquals(ShortfallDetection.IrreducibleConflict(setOf(back, front)), result.conflict)
        assertEquals(listOf(Proof.NONE_ANYWHERE, Proof.SAFE_LAYOUT), result.relaxationProbes.map { it.proof() })
        assertEquals(Change.ShortenSleeve(Um(40 * SCALE)), found(result))
    }

    private suspend fun checked(problem: Problem, steps: List<FlatDiagnosticStep>): FlatDiagnostics.Checked {
        val result = assertIs<FlatDiagnostics.Checked>(diagnoseFlat(problem, budget, 16, steps))
        val baseline = assertIs<Verdict.NoFit>(result.baseline.verdict)
        assertEquals(Proof.NONE_ANYWHERE, baseline.basis.proof)
        return result
    }

    private fun found(result: FlatDiagnostics.Checked) =
        assertIs<RelaxationSelection.Found>(result.selection).relaxation.change

    private fun FlatDiagnosticProbe.proof() = solve.verdict.basis.proof

    private fun redraft(problem: Problem, id: PieceId, width: Long, height: Long) = FlatDiagnosticStep.Redraft(
        Change.ShortenSleeve(Um(SCALE * if (width * SCALE == problem.pieceWidth(id)) height else width)),
        setOf(id),
        problem.copy(
            pieces = problem.pieces.map {
                if (it.id ==
                    id
                ) {
                    it.copy(cutLine = rect(2, 2, 2 + width, 2 + height))
                } else {
                    it
                }
            },
        ),
    )

    private fun Problem.pieceWidth(id: PieceId) = pieces.single { it.id == id }.cutLine.vertices.let { v ->
        v.maxOf { it.x.value } - v.minOf { it.x.value }
    }

    private fun piece(id: PieceId, width: Long, height: Long, turns: Set<Turn>) =
        SolvePiece(id, rect(2, 2, 2 + width, 2 + height), turns, emptyList(), null, null)

    private fun problem(cloth: PolygonUm, vararg pieces: SolvePiece) = Problem(
        cloth, emptyList(), List(4) { Um(0) }, emptyList(), emptyList(), PrintRepeat.None,
        pieces.toList(), Um(0), Um(10), emptyList(),
    )

    private fun rect(x0: Long, y0: Long, x1: Long, y1: Long) = PolygonUm(
        listOf(x0 to y0, x1 to y0, x1 to y1, x0 to y1).map { (x, y) -> PointUm(Um(x * SCALE), Um(y * SCALE)) },
    )
}
