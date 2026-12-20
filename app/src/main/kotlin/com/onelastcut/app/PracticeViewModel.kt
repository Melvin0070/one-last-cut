package com.onelastcut.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.onelastcut.core.model.CaptureMode
import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.DraftResult
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.OptionBoard
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.Piece
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.ReadHints
import com.onelastcut.core.model.RectifiedPlan
import com.onelastcut.core.model.Still
import com.onelastcut.core.model.Variant
import com.onelastcut.core.model.VariantResult
import com.onelastcut.core.model.Verdict
import com.onelastcut.core.model.fakes.Canned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.launch

/** The built-in cloth (US-904): a stored still and its rectified plan, so no camera is opened. */
internal data class PracticeCloth(val still: Still, val plan: RectifiedPlan, val order: Order) {
    companion object {
        /** The order must be the one the graph's drafter and planner were built for. */
        fun builtIn(order: Order) = PracticeCloth(Canned.still, Canned.plan, order)
    }
}

/** S04 practice: the normal screens in order, each reachable without the camera. */
internal enum class PracticeStep { CHOOSE, WORKING, READING, PIECES, BOARD, APPROVAL, MARKING, RECHECK, FAILED }

internal data class PracticeState(
    val step: PracticeStep = PracticeStep.CHOOSE,
    val cloth: ClothRecord? = null,
    val pieces: List<Piece> = emptyList(),
    val board: OptionBoard? = null,
    val chosen: VariantResult? = null,
    val approved: Boolean = false,
    val recheck: RecheckRun? = null,
) {
    /** Only a proven safe layout without a join can be shown to the customer. */
    val approvable get() = board?.variants.orEmpty().filter {
        it.verdict is Verdict.Fits && it.verdict.basis.proof == Proof.SAFE_LAYOUT && it.variant.join == null
    }
}

/**
 * Runs the practice cloth through the same public interfaces as a real order, but never opens the order store: a
 * practice order is not a customer order and leaves no record (UX spec S04).
 */
internal class PracticeViewModel(
    private val graph: AppGraph,
    private val cloth: PracticeCloth = PracticeCloth.builtIn(graph.order),
) : ViewModel() {
    private val current = MutableStateFlow(PracticeState())
    val state = current.asStateFlow()

    fun start() = work(PracticeStep.CHOOSE, PracticeStep.FAILED) {
        val hints = ReadHints(CaptureMode.AI, previous = null, matPresent = true, plannedLayout = null)
        val session = graph.readers.getValue(CaptureMode.AI).open(cloth.plan, hints)
        val record = try {
            session.result.value as? ClothRecord
        } finally {
            session.close()
        }
        if (record ==
            null
        ) {
            it.copy(step = PracticeStep.FAILED)
        } else {
            it.copy(step = PracticeStep.READING, cloth = record)
        }
    }

    fun confirmReading() = work(PracticeStep.READING) {
        when (val drafted = graph.drafter.draft(cloth.order)) {
            is DraftResult.Drafted -> it.copy(step = PracticeStep.PIECES, pieces = drafted.pieces)
            is DraftResult.Invalid -> it.copy(step = PracticeStep.FAILED)
        }
    }

    fun checkCloth() = work(PracticeStep.PIECES) {
        val board = graph.planner.board(checkNotNull(it.cloth), cloth.order, cloth.plan.baseGuard).last()
        it.copy(step = PracticeStep.BOARD, board = board)
    }

    val order: Order get() = cloth.order

    /** The pieces as this variant cuts them: a shorter sleeve is a different draft, not the ordered one redrawn. */
    fun piecesFor(variant: Variant): List<Piece> {
        val options = cloth.order.options.copy(sleeveLength = Mm(variant.sleeveLength.value / UM_PER_MM))
        return (graph.drafter.draft(cloth.order.copy(options = options)) as? DraftResult.Drafted)?.pieces.orEmpty()
    }

    fun choose(result: VariantResult) = at(PracticeStep.BOARD) {
        if (result in it.approvable) it.copy(step = PracticeStep.APPROVAL, chosen = result, approved = false) else it
    }

    fun respond(approved: Boolean) = at(PracticeStep.APPROVAL) {
        if (approved) it.copy(step = PracticeStep.MARKING, approved = true) else it.copy(step = PracticeStep.BOARD)
    }

    fun photoAfterCut() = work(PracticeStep.MARKING) {
        val fit = it.chosen!!.verdict as Verdict.Fits
        val plan = CuttingPlan(checkNotNull(it.cloth), cloth.order, it.chosen.variant.id, fit.layout, emptySet())
        it.copy(step = PracticeStep.RECHECK, recheck = RecheckFlow(graph).recheck(cloth.still, plan))
    }

    fun backToBoard() = at(PracticeStep.RECHECK) {
        it.copy(step = PracticeStep.BOARD, chosen = null, approved = false, recheck = null)
    }

    fun restart() {
        if (current.value.step != PracticeStep.WORKING) current.value = PracticeState()
    }

    private inline fun at(step: PracticeStep, change: (PracticeState) -> PracticeState) {
        val snapshot = current.value
        if (snapshot.step == step) current.value = change(snapshot)
    }

    private fun work(
        from: PracticeStep,
        alsoFrom: PracticeStep? = null,
        change: suspend (PracticeState) -> PracticeState,
    ) {
        val snapshot = current.value
        if (snapshot.step != from && snapshot.step != alsoFrom) return
        current.value = snapshot.copy(step = PracticeStep.WORKING)
        viewModelScope.launch {
            current.value = try {
                change(snapshot)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: RuntimeException) {
                snapshot.copy(step = PracticeStep.FAILED)
            }
        }
    }
}

private const val UM_PER_MM = 1000.0
