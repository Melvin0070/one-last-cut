package com.onelastcut.app

import com.onelastcut.core.model.Budget
import com.onelastcut.core.model.CaptureId
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.LogEntry
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.Problem
import com.onelastcut.core.model.RunLog
import com.onelastcut.core.model.VariantId
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.model.VerdictKind
import com.onelastcut.core.solver.BitLayoutSolver
import kotlin.coroutines.coroutineContext
import kotlin.time.Clock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Reports a single flat solve, not a planner board or an order verdict. The caller owns the active order and
 * supplies a capture ID only if the input actually came from that capture. Use an order-lifecycle-managed log.
 */
internal class FlatSolveRunLog(private val log: RunLog, private val clock: Clock = Clock.System) {
    private val solver = BitLayoutSolver()

    suspend fun decide(
        orderId: OrderId,
        variantId: VariantId,
        problem: Problem,
        budget: Budget,
        captureId: CaptureId? = null,
    ): Verdict {
        val verdict = withContext(Dispatchers.Default) { solver.decide(problem, budget) }
        // The solver can return Unresolved when it observes cancellation. Never publish that as budget exhaustion.
        coroutineContext.ensureActive()
        val kind = when (verdict) {
            is Verdict.Fits -> VerdictKind.FITS
            is Verdict.FitsWithJoin -> error("The flat solver does not attempt joins")
            is Verdict.Tight -> VerdictKind.TIGHT
            is Verdict.NoFit -> VerdictKind.NO_FIT
            is Verdict.Unresolved -> VerdictKind.UNRESOLVED
        }
        log.record(
            LogEntry.Solve(
                time = clock.now(),
                orderId = orderId,
                captureId = captureId,
                variantId = variantId,
                // The bundled solver exposes no independent release version. Do not substitute the app version.
                solverVersion = "BitLayoutSolver (unversioned)",
                basis = verdict.basis,
                scheme = FoldScheme.FLAT,
                threads = 1,
                verdict = kind,
                minClearance = (verdict as? Verdict.Fits)?.minClearance,
                join = null,
                cancelled = false,
            ),
        )
        return verdict
    }
}
