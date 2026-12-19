package com.onelastcut.app

import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.PieceId
import com.onelastcut.core.model.PointUm
import com.onelastcut.core.model.PolygonUm
import com.onelastcut.core.model.PrintRepeat
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.SolvePiece
import com.onelastcut.core.model.Turn
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VariantId
import com.onelastcut.core.model.Verdict

internal enum class SyntheticFixture(val widthMm: Int, val variantId: VariantId) {
    WIDE(190, VariantId("synthetic-wide")),
    NARROW(40, VariantId("synthetic-narrow")),
}

internal data class SyntheticResult(val fixture: SyntheticFixture, val verdict: Verdict) {
    val canRehearseApproval get() = verdict is Verdict.Fits && verdict.basis.proof == Proof.SAFE_LAYOUT
}

/** Small authored rectangles keep the teaching example bounded, not a real dress pattern or field sample. */
internal object SyntheticSample {
    const val HEIGHT_MM = 115
    const val PANEL_MM = 60
    private const val GRID_UM = 10_000L
    private const val EDGE_GUARD_UM = 5_000L
    private const val GAP_UM = 10_000L
    private val panelNames = listOf("panel-a", "panel-b")

    fun panelAreaExceedsCloth(fixture: SyntheticFixture): Boolean =
        panelNames.size * PANEL_MM * PANEL_MM > fixture.widthMm * HEIGHT_MM

    suspend fun solve(
        solver: FlatSolveRunLog,
        session: OrderId,
        budget: Budget = Budget(5_000, 200_000),
    ): List<SyntheticResult> = SyntheticFixture.entries.map { fixture ->
        SyntheticResult(fixture, solver.decide(session, fixture.variantId, problem(fixture), budget))
    }

    private fun problem(fixture: SyntheticFixture) = Problem(
        cloth = rectangle(fixture.widthMm, HEIGHT_MM),
        holes = emptyList(),
        edgeGuard = List(4) { Um(EDGE_GUARD_UM) },
        flaws = emptyList(),
        bands = emptyList(),
        repeat = PrintRepeat.None,
        pieces = panelNames.map { name ->
            SolvePiece(PieceId(name), rectangle(PANEL_MM, PANEL_MM), setOf(Turn.DEG_0), emptyList(), null, null)
        },
        pieceGap = Um(GAP_UM),
        grid = Um(GRID_UM),
        links = emptyList(),
    )

    private fun rectangle(widthMm: Int, heightMm: Int) = PolygonUm(
        listOf(0 to 0, widthMm to 0, widthMm to heightMm, 0 to heightMm).map { (x, y) ->
            PointUm(Um(x * 1_000L), Um(y * 1_000L))
        },
    )
}
