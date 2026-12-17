package com.onelastcut.core.model.fakes

import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.DraftResult
import com.onelastcut.core.model.Drafter
import com.onelastcut.core.model.FileRef
import com.onelastcut.core.model.GuidanceBuilder
import com.onelastcut.core.model.Layout
import com.onelastcut.core.model.LayoutSolver
import com.onelastcut.core.model.MarkingPlan
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.OptionBoard
import com.onelastcut.core.model.OptionPlanner
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.Piece
import com.onelastcut.core.model.PreviewRenderer
import com.onelastcut.core.model.PreviewSet
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.RectifiedPlan
import com.onelastcut.core.model.Verdict
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

class FakeDrafter(var result: DraftResult = DraftResult.Drafted(Canned.pieces, emptyList())) : Drafter {
    override fun draft(order: Order): DraftResult = result
}

/** Ignores the problem. Never use it where the answer matters. */
class FakeLayoutSolver(var verdict: Verdict = Canned.board.asOrdered) : LayoutSolver {
    override suspend fun decide(problem: Problem, budget: Budget): Verdict = verdict
}

/** Streams the canned board the way the real planner does: the order as written first, then one row at a time. */
class FakeOptionPlanner(private val board: OptionBoard = Canned.board) : OptionPlanner {
    override fun board(cloth: ClothRecord, order: Order, guard: Mm): Flow<OptionBoard> = flow {
        for (rows in 0..board.variants.size) {
            emit(OptionBoard(board.asOrdered, board.variants.take(rows), emptyList()))
        }
        emit(board)
    }
}

/** The files it names do not exist. */
class FakePreviewRenderer : PreviewRenderer {
    override fun render(plan: RectifiedPlan, layout: Layout): PreviewSet =
        PreviewSet(FileRef("fakes/on-cloth.jpg"), listOf(FileRef("fakes/front.jpg"), FileRef("fakes/back.jpg")))
}

class FakeGuidanceBuilder : GuidanceBuilder {
    override fun marking(cloth: ClothRecord, layout: Layout, pieces: List<Piece>): MarkingPlan = Canned.marking
}
