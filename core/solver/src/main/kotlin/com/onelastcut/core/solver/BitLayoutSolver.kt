package com.onelastcut.core.solver

import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.LayoutSolver
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.SearchBasis
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Verdict

class BitLayoutSolver(private val push: Boolean = true) : LayoutSolver {
    override suspend fun decide(problem: Problem, budget: Budget): Verdict = Verdict.Unresolved(
        SearchBasis(problem.grid, emptySet(), Um(0), problem.pieceGap, Proof.INCOMPLETE, 0, 0, 0),
        "Kernel not implemented",
    )
}

internal enum class GridOutcome { Found, Exhausted, Unresolved }

internal fun exactGrid(problem: Problem, budget: Budget, push: Boolean = true): GridOutcome = GridOutcome.Unresolved
