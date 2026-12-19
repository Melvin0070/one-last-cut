package com.onelastcut.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.OptionBoard
import com.onelastcut.core.model.OptionPlanner
import com.onelastcut.core.model.Order
import com.onelastcut.core.model.Piece
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.VariantId
import com.onelastcut.core.model.fakes.Canned
import kotlin.math.roundToLong
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal data class OptionsState(
    val board: OptionBoard? = null,
    val computing: Boolean = false,
    val selected: VariantId? = null,
    val compareWith: VariantId? = null,
)

/**
 * Streams the planner's board for S11 and holds the S12 selection. Inputs come from the graph's canned cloth and order
 * until the capture and order modules hand real ones over; the planner itself is whatever [AppGraph] wires.
 */
internal class OptionsViewModel(
    private val planner: OptionPlanner,
    val cloth: ClothRecord = Canned.cloth,
    val order: Order = Canned.order,
    val pieces: List<Piece> = Canned.pieces,
    private val guard: Mm = Mm(GUARD_MM),
) : ViewModel() {
    private val current = MutableStateFlow(OptionsState())
    val state = current.asStateFlow()
    private var job: Job? = null

    val orderedSleeve: Um get() = Um((order.options.sleeveLength.value * 1000).roundToLong())

    fun start() {
        if (job?.isActive == true || (current.value.board != null && !current.value.computing)) return
        job = viewModelScope.launch {
            current.value = current.value.copy(computing = true)
            planner.board(cloth, order, guard).collect { current.value = current.value.copy(board = it) }
            current.value = current.value.copy(computing = false)
        }
    }

    fun retry() {
        job?.cancel()
        current.value = OptionsState()
        start()
    }

    fun select(id: VariantId) {
        current.value = current.value.copy(selected = id, compareWith = null)
    }

    fun compare(id: VariantId?) {
        current.value = current.value.copy(compareWith = id?.takeIf { it != current.value.selected })
    }

    private companion object {
        const val GUARD_MM = 6.0
    }
}
