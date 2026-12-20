package com.onelastcut.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.onelastcut.core.model.ClothRecord
import com.onelastcut.core.model.OptionBoard
import com.onelastcut.core.model.Piece
import com.onelastcut.core.model.Proof
import com.onelastcut.core.model.Um
import com.onelastcut.core.model.Variant
import com.onelastcut.core.model.VariantResult
import com.onelastcut.core.model.Verdict
import kotlin.math.roundToLong

@Composable
internal fun PracticeScreen(
    state: PracticeState,
    model: PracticeViewModel,
    onBack: () -> Unit,
    onSolver: (() -> Unit)? = null,
) {
    val board = state.board
    val cloth = state.cloth
    if (state.step == PracticeStep.BOARD && board != null && cloth != null) {
        PracticeBoard(
            state, board, cloth,
            orderedSleeve = Um((model.order.options.sleeveLength.value * UM_PER_MM).roundToLong()),
            piecesFor = model::piecesFor,
            onChoose = model::choose,
            onRestart = model::restart,
            onBack = onBack,
        )
        return
    }
    Scaffold { insets ->
        Column(
            Modifier.fillMaxSize().padding(insets).verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            StatusLabel(stringResource(R.string.practice_banner))
            Text(stringResource(state.step.title()), style = MaterialTheme.typography.headlineMedium)
            when (state.step) {
                PracticeStep.CHOOSE -> {
                    Text(stringResource(R.string.practice_choose_body))
                    PrimaryAction(model::start) { Text(stringResource(R.string.practice_try)) }
                    onSolver?.let { SecondaryAction(it) { Text(stringResource(R.string.story_action_solver)) } }
                }
                PracticeStep.WORKING -> Text(stringResource(R.string.practice_working))
                PracticeStep.READING -> {
                    val cloth = checkNotNull(state.cloth)
                    val counts = arrayOf(cloth.borders.size, cloth.flaws.size, cloth.holes.size)
                    Text(stringResource(R.string.practice_reading_body, *counts))
                    PrimaryAction(model::confirmReading) { Text(stringResource(R.string.practice_reading_ok)) }
                }
                PracticeStep.PIECES -> {
                    Text(stringResource(R.string.practice_pieces_body, state.pieces.size))
                    state.pieces.forEach { Text(it.name) }
                    PrimaryAction(model::checkCloth) { Text(stringResource(R.string.practice_check)) }
                }
                PracticeStep.BOARD -> {
                    state.board?.variants.orEmpty().forEach { row ->
                        val label = stringResource(row.verdict.label())
                        StatusLabel(
                            stringResource(R.string.practice_variant, row.variant.id.value, label),
                            isError = row.verdict.label() == R.string.practice_verdict_no_fit,
                        )
                    }
                    state.approvable.forEach { row ->
                        PrimaryAction({ model.choose(row) }) {
                            Text(stringResource(R.string.practice_show_customer, row.variant.id.value))
                        }
                    }
                    SecondaryAction(model::restart) { Text(stringResource(R.string.practice_restart)) }
                }
                PracticeStep.APPROVAL -> {
                    Text(stringResource(R.string.practice_approval_body))
                    val fits = stringResource(R.string.practice_verdict_fits)
                    val ordered = Um((model.order.options.sleeveLength.value * UM_PER_MM).roundToLong())
                    state.chosen?.let {
                        val name = OptionBoardPresenter.variantName(it.variant, ordered)
                        Text(stringResource(R.string.practice_variant, name, fits))
                    }
                    PrimaryAction({ model.respond(approved = true) }) {
                        Text(stringResource(R.string.practice_approve))
                    }
                    SecondaryAction({ model.respond(approved = false) }) {
                        Text(stringResource(R.string.practice_refuse))
                    }
                }
                PracticeStep.MARKING -> {
                    Text(stringResource(R.string.practice_marking_body))
                    PrimaryAction(model::photoAfterCut) { Text(stringResource(R.string.practice_photo_after_cut)) }
                }
                PracticeStep.RECHECK -> {
                    val run = checkNotNull(state.recheck)
                    StatusLabel(recheckHeader(run.outcome), isError = run.outcome is RecheckOutcome.NothingFits)
                    Text(stringResource(if (run.reran) R.string.practice_reran else R.string.practice_kept))
                    SecondaryAction(model::backToBoard) { Text(stringResource(R.string.practice_see_options)) }
                    SecondaryAction(model::restart) { Text(stringResource(R.string.practice_restart)) }
                }
                PracticeStep.FAILED -> {
                    Text(stringResource(R.string.practice_failed))
                    PrimaryAction(model::start) { Text(stringResource(R.string.practice_retry)) }
                }
            }
            SecondaryAction(onBack) { Text(stringResource(R.string.practice_back)) }
        }
    }
}

@Composable
private fun recheckHeader(outcome: RecheckOutcome) = when (outcome) {
    is RecheckOutcome.StillFits -> stringResource(R.string.practice_still_fits, outcome.next.value)
    is RecheckOutcome.PiecesMoved -> stringResource(R.string.practice_pieces_moved)
    is RecheckOutcome.PlanMustChange -> stringResource(R.string.practice_plan_change)
    is RecheckOutcome.NothingFits -> stringResource(R.string.practice_nothing_fits)
    is RecheckOutcome.NotDecided -> stringResource(R.string.practice_not_decided)
    is RecheckOutcome.AllCut -> stringResource(R.string.practice_all_cut)
    is RecheckOutcome.CutNotFound -> stringResource(R.string.practice_cut_not_found)
}

private fun PracticeStep.title() = when (this) {
    PracticeStep.CHOOSE, PracticeStep.WORKING, PracticeStep.FAILED -> R.string.practice_choose_title
    PracticeStep.READING -> R.string.practice_reading_title
    PracticeStep.PIECES -> R.string.practice_pieces_title
    PracticeStep.BOARD -> R.string.practice_board_title
    PracticeStep.APPROVAL -> R.string.practice_approval_title
    PracticeStep.MARKING -> R.string.practice_marking_title
    PracticeStep.RECHECK -> R.string.practice_recheck_title
}

/** NO FIT is shown only for a proven, complete search; anything else unproven reads NOT DECIDED or TOO TIGHT. */
internal fun Verdict.label() = when (this) {
    is Verdict.Fits -> if (basis.proof == Proof.SAFE_LAYOUT) {
        R.string.practice_verdict_fits
    } else {
        R.string.practice_verdict_unresolved
    }
    is Verdict.FitsWithJoin -> R.string.practice_verdict_join
    is Verdict.Tight -> R.string.practice_verdict_tight
    is Verdict.NoFit -> if (basis.proof == Proof.NONE_ANYWHERE) {
        R.string.practice_verdict_no_fit
    } else {
        R.string.practice_verdict_unresolved
    }
    is Verdict.Unresolved -> R.string.practice_verdict_unresolved
}

/** The practice board uses the same S11 and S12 screens as an order, fed by the planner's own result. */
@Composable
private fun PracticeBoard(
    state: PracticeState,
    board: OptionBoard,
    cloth: ClothRecord,
    orderedSleeve: Um,
    piecesFor: (Variant) -> List<Piece>,
    onChoose: (VariantResult) -> Unit,
    onRestart: () -> Unit,
    onBack: () -> Unit,
) {
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var compare by rememberSaveable { mutableStateOf<String?>(null) }
    val view = OptionBoardPresenter.present(board, cloth, orderedSleeve, computing = false, sample = true)

    fun result(id: String?) = board.variants.singleOrNull { it.variant.id.value == id }
    fun detail(id: String?): DetailView? {
        val row = view.rows.singleOrNull { it.id.value == id && it.showsLayout } ?: return null
        val found = result(id) ?: return null
        val preview = ClothPreviewBuilder.build(found.verdict, found.variant, piecesFor(found.variant), cloth)
        return DetailView(row, preview)
    }
    val primary = detail(open)
    if (primary == null) {
        OptionBoardScreen(
            view = view,
            failed = false,
            onOpen = { open = it.value },
            onRetry = onRestart,
            onChangeOrder = null,
            onBack = onBack,
        )
        return
    }
    val chosen = result(open)?.takeIf { it in state.approvable }
    BackHandler {
        open = null
        compare = null
    }
    OptionDetailScreen(
        primary = primary,
        second = detail(compare),
        candidates = view.rows,
        onCompare = { compare = it?.value },
        onShowCustomer = chosen?.let { { onChoose(it) } },
        onBack = {
            open = null
            compare = null
        },
    )
}

private const val UM_PER_MM = 1000.0
