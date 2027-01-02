package com.onelastcut.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.onelastcut.app.design.OlcCard
import com.onelastcut.app.design.OlcColors
import com.onelastcut.app.design.OlcPage
import com.onelastcut.app.design.OlcPill
import com.onelastcut.app.design.OlcTone
import com.onelastcut.core.planning.CutFinding

/** Asks what was cut, reads the cloth again by photo or tape, and shows what that means for the plan. */
@Composable
internal fun RecheckScreen(model: LiveOrders, ticket: LiveTicket, session: RecheckSession) {
    BackHandler(enabled = !model.busy, onBack = model::leaveRecheck)
    when (val report = session.report) {
        null -> RecheckQuestions(model, ticket, session)
        is RecheckReport.CannotTell -> RecheckRefused(model, report)
        is RecheckReport.Checked -> RecheckResult(model, session, report)
    }
}

@Composable
private fun ColumnScope.Progress(model: LiveOrders) {
    model.error?.let { Text(stringResource(it), color = OlcColors.Negative) }
    if (model.busy) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(stringResource(R.string.recheck_reading))
    }
}

@Composable
private fun RecheckRefused(model: LiveOrders, report: RecheckReport.CannotTell) {
    OlcPage(bottomBar = {
        Progress(model)
        PrimaryAction(model::leaveRecheck, !model.busy) { Text(stringResource(R.string.recheck_again)) }
    }) {
        Text(stringResource(R.string.recheck_open), style = MaterialTheme.typography.headlineLarge)
        OlcPill(stringResource(R.string.recheck_cannot_tell), tone = OlcTone.Warning)
        Text(stringResource(report.reason.text))
        report.scan?.let { scan -> Text(refusedScan(scan) ?: scanMessage(scan)) }
        val after = if (report.disputes || report.reason == RecheckRefusal.PHOTO_DISPUTES) {
            R.string.recheck_disputed
        } else {
            R.string.recheck_unchanged
        }
        Detail(stringResource(after))
    }
}

@Composable
private fun RecheckQuestions(model: LiveOrders, ticket: LiveTicket, session: RecheckSession) {
    var cut by remember(session.open) { mutableStateOf(setOf(session.open.last().piece)) }
    var onLine by remember(session.open) { mutableStateOf(false) }
    var length by remember(session.open) { mutableStateOf("") }
    var width by remember(session.open) { mutableStateOf("") }
    var box by remember(session.open) { mutableStateOf(FlawBox()) }
    var camera by remember(session.open) { mutableStateOf(false) }
    val claim = CutClaim(cut, onLine)
    val table = model.table.takeIf { ticket.photoRecheckable }
    val answered = cut.isNotEmpty() && !model.busy
    OlcPage(bottomBar = {
        Progress(model)
        if (!model.busy) {
            val tape = TapeRemnant(length, width, box.takeUnless { onLine })
            val sized = length.isNotEmpty() && width.isNotEmpty()
            val boxed = onLine || box.buffered(length, width) != null
            PrimaryAction({ model.checkByTape(claim, tape) }, answered && sized && boxed) {
                Text(stringResource(R.string.recheck_by_tape))
            }
        }
    }) {
        TextButton(model::leaveRecheck, enabled = !model.busy) { Text(stringResource(R.string.live_back)) }
        Text(stringResource(R.string.recheck_open), style = MaterialTheme.typography.headlineLarge)
        Text(stringResource(R.string.recheck_which), style = MaterialTheme.typography.titleLarge)
        for (step in session.open) {
            ConfirmLine(pieceName(step.piece), step.piece in cut) { on ->
                cut = if (on) cut + step.piece else cut - step.piece
            }
        }
        ConfirmLine(stringResource(R.string.recheck_on_line), onLine) { onLine = it }
        Detail(stringResource(R.string.recheck_on_line_why))
        if (table != null) {
            SecondaryAction({ camera = !camera }, answered) {
                Text(stringResource(if (camera) R.string.recheck_close_camera else R.string.recheck_by_photo))
            }
            Detail(stringResource(R.string.recheck_lay))
            if (camera && answered) {
                GuidedCapture(table, model::frameIntervalNanos) { image, shot ->
                    camera = false
                    model.checkByPhoto(claim, image, shot)
                }
            }
            Detail(stringResource(R.string.recheck_photo_limits))
        } else {
            Detail(stringResource(R.string.recheck_tape_only))
        }
        Text(stringResource(R.string.recheck_measure), style = MaterialTheme.typography.titleLarge)
        Detail(stringResource(R.string.recheck_measure_help))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Dimension(stringResource(R.string.live_grain), length, Modifier.weight(1f)) { length = it }
            Dimension(stringResource(R.string.live_width), width, Modifier.weight(1f)) { width = it }
        }
        if (!onLine) {
            Detail(stringResource(R.string.recheck_box))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Dimension(stringResource(R.string.live_left), box.left, Modifier.weight(1f)) {
                    box = box.copy(left = it)
                }
                Dimension(stringResource(R.string.live_right), box.right, Modifier.weight(1f)) {
                    box = box.copy(right = it)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Dimension(stringResource(R.string.live_top), box.top, Modifier.weight(1f)) { box = box.copy(top = it) }
                Dimension(stringResource(R.string.live_bottom), box.bottom, Modifier.weight(1f)) {
                    box = box.copy(bottom = it)
                }
            }
        }
    }
}

@Composable
private fun RecheckResult(model: LiveOrders, session: RecheckSession, report: RecheckReport.Checked) {
    // A piece from the wrong place is not the piece that was planned until the tailor says that it can be used.
    var spoiled by remember(report) { mutableStateOf(report.misplaced.toSet()) }
    val holds = report.holds(spoiled)
    OlcPage(bottomBar = {
        Progress(model)
        PrimaryAction({ model.acceptRecheck(spoiled) }, !model.busy) {
            Text(stringResource(if (holds) R.string.recheck_continue else R.string.recheck_replan))
        }
        SecondaryAction(model::leaveRecheck, !model.busy) { Text(stringResource(R.string.recheck_again)) }
    }) {
        Text(stringResource(R.string.recheck_open), style = MaterialTheme.typography.headlineLarge)
        if (holds) {
            OlcPill(stringResource(R.string.recheck_holds), tone = OlcTone.Positive)
        } else {
            OlcPill(stringResource(R.string.recheck_stale), tone = OlcTone.Negative)
            Text(stringResource(R.string.recheck_stale_why))
        }
        for (piece in report.claimed) {
            OlcCard {
                Text(pieceName(piece.id), style = MaterialTheme.typography.titleMedium)
                val finding = report.findings[piece.id]
                Text(
                    when (finding) {
                        null -> stringResource(R.string.recheck_your_word)
                        is CutFinding.OnLine -> stringResource(
                            R.string.recheck_matches, maxOf(finding.outward.mm(), finding.inward.mm()),
                        )
                        is CutFinding.OffLine -> stringResource(
                            R.string.recheck_off_line, finding.outward.mm(), finding.inward.mm(),
                        )
                        CutFinding.NotFound -> stringResource(R.string.recheck_not_there)
                    },
                )
                // A cut the photo finds on its line can still be spoiled in the hand.
                ConfirmLine(stringResource(R.string.recheck_usable), piece.id !in spoiled) { good ->
                    spoiled = if (good) spoiled - piece.id else spoiled + piece.id
                }
            }
        }
        for (id in report.lost) Text(stringResource(R.string.recheck_lost, pieceName(id)), color = OlcColors.Negative)
        if (session.still != null) Detail(stringResource(R.string.recheck_photo_limits))
        if (!holds) Detail(stringResource(R.string.recheck_approve_again))
    }
}

/** What is cut and what the new plan is for. The sizes are fixed by the pieces already cut. */
@Composable
internal fun RemnantNote(ticket: LiveTicket, remnant: Remnant) {
    OlcCard {
        Text(stringResource(R.string.recheck_plan_rest), style = MaterialTheme.typography.titleLarge)
        for (piece in remnant.cut) Text(stringResource(R.string.recheck_already_cut, pieceName(piece.id)))
        if (remnant.cut.isEmpty()) Text(stringResource(R.string.recheck_none_usable))
        Detail(stringResource(R.string.recheck_size, ticket.input.length, ticket.input.width))
        Detail(stringResource(R.string.recheck_sizes_fixed))
    }
}

/** What the customer has to know before a second approval: cloth is gone, and which pieces are safe. */
@Composable
internal fun alreadyCut(remnant: Remnant): String {
    val pieces = remnant.cut.map { pieceName(it.id) }.joinToString(", ")
    return if (pieces.isEmpty()) {
        stringResource(R.string.recheck_customer_spoiled)
    } else {
        stringResource(R.string.recheck_customer_cut, pieces)
    }
}

/** With one sleeve cut, the other is not a wish any more. */
@Composable
internal fun TapeInput.sleeveAsCut(sleeve: String): String? =
    if (remnant?.sleeveCut == true) stringResource(R.string.recheck_customer_sleeve, sleeve) else null

/** The picture hatches what was cut away like damage, so its caption must not call all of it damaged. */
internal val TapeInput.keptClearText
    get() = if (remnant == null) R.string.customer_damage else R.string.recheck_customer_gone

private val RecheckRefusal.text
    get() = when (this) {
        RecheckRefusal.NO_PHOTO_PLAN -> R.string.recheck_no_photo_plan
        RecheckRefusal.PHOTO_REFUSED -> R.string.recheck_photo_refused
        RecheckRefusal.UNREADABLE -> R.string.recheck_unreadable
        RecheckRefusal.NO_MATCH -> R.string.recheck_no_match
        RecheckRefusal.TURNED -> R.string.recheck_turned
        RecheckRefusal.CUT_NOT_FOUND -> R.string.recheck_cut_not_found
        RecheckRefusal.UNEXPLAINED -> R.string.recheck_unexplained
        RecheckRefusal.TAPE_LONGER -> R.string.recheck_tape_longer
        RecheckRefusal.TAPE_SHORTER -> R.string.recheck_tape_shorter
        RecheckRefusal.TAPE_BOX -> R.string.recheck_tape_box
        RecheckRefusal.PHOTO_DISPUTES -> R.string.recheck_photo_disputes
        RecheckRefusal.NO_PLAN -> R.string.recheck_no_plan
    }
