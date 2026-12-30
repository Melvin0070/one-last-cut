package com.onelastcut.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.onelastcut.app.design.GraphiteButton
import com.onelastcut.app.design.OlcColors
import com.onelastcut.app.design.OlcPill
import com.onelastcut.app.design.OlcShapes
import com.onelastcut.app.design.OlcSpace
import com.onelastcut.app.design.OlcTone
import com.onelastcut.core.model.Um
import java.text.DateFormat
import java.util.Date

private const val CARD_PICTURE_DP = 300

/** Everything between "Show the customer" and the phone coming back. Only [LiveOrders.respond] records an answer. */
@Composable
internal fun CustomerStep(
    screen: CustomerScreen,
    ticket: LiveTicket,
    model: LiveOrders,
    customer: CustomerApproval,
    onLanguage: () -> Unit,
) {
    val language = LocalConfiguration.current.locales[0].language
    val desk = CustomerDesk(ticket, model, customer, language, onLanguage)
    LaunchedEffect(ticket.id, ticket.input, model.layouts) {
        customer.prepare(ticket, model.layouts, model.preview)
    }
    BackHandler { if (!model.busy) desk.back(screen) }
    val cards = CustomerBoard.cards(ticket, model.layouts, customer.visit?.refused.orEmpty())
    when (screen) {
        CustomerScreen.HandOver -> HandOverScreen(desk)
        CustomerScreen.Board -> BoardScreen(desk, cards)
        is CustomerScreen.Look -> cards.getOrNull(screen.index)?.let { LookScreen(desk, it) }
        is CustomerScreen.Terms -> cards.getOrNull(screen.index)?.let { TermsScreen(desk, it) }
        is CustomerScreen.HandBack -> HandBackScreen(desk, screen.approved)
    }
}

/** What the customer screens can do, in one place so that none of them can approve except through the terms. */
private class CustomerDesk(
    val ticket: LiveTicket,
    val model: LiveOrders,
    val customer: CustomerApproval,
    private val language: String,
    private val switchLanguage: () -> Unit,
) {
    fun changeLanguage() {
        if (model.busy) return
        customer.handOver(ticket, language)
        switchLanguage()
        if (ticket.step == LiveStep.CUSTOMER) recordShown(if (language == "hi") "en" else "hi")
    }

    /** The record says in which language the choice was shown. It has to be the one it is answered in. */
    fun recordShown(now: String = language) {
        customer.shown(null)
        model.showAgain { customer.shown(now) }
    }

    val recorded get() = customer.visit?.shownIn == language

    fun arrive() {
        customer.arrive(ticket, language)
        if (ticket.step == LiveStep.CUSTOMER && !recorded) recordShown()
    }

    fun choose(index: Int) {
        customer.shown(language)
        model.choose(index)
    }

    fun home() {
        leave()
        model.home()
    }

    fun canApprove(drawn: Boolean, agreed: Boolean) =
        CustomerBoard.canApprove(ticket, model.layouts, customer.visit, language, drawn, agreed)

    /** Gives the tailor the phone back in the tailor's own language. */
    fun leave() {
        val before = customer.visit?.language
        customer.leave()
        if (before != null && before != language) switchLanguage()
    }

    fun toChoices() {
        // A no that could not be saved is not on record, so its card must not claim it.
        customer.refusing(null)
        if (ticket.step == LiveStep.CUSTOMER) model.back()
    }

    fun refuse(index: Int) {
        customer.refusing(index)
        model.respond(false)
    }

    fun back(screen: CustomerScreen) {
        when (screen) {
            CustomerScreen.HandOver -> {
                if (ticket.step == LiveStep.CUSTOMER) model.back()
                leave()
            }
            CustomerScreen.Board -> customer.handBack()
            is CustomerScreen.Look, is CustomerScreen.Terms -> toChoices()
            is CustomerScreen.HandBack -> if (!screen.approved) customer.returnToChoices()
        }
    }
}

@Composable
private fun DeskPage(
    desk: CustomerDesk,
    bottomBar: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    CustomerPage(
        desk::changeLanguage, !desk.model.busy, desk.ticket.practice,
        bottomBar = {
            desk.model.error?.let {
                Text(
                    stringResource(it), Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                    color = OlcColors.Negative, style = customerText,
                )
            }
            if (desk.model.busy) Working(stringResource(R.string.live_saving)) else bottomBar()
        },
        content = content,
    )
}

@Composable
private fun HandOverScreen(desk: CustomerDesk) {
    DeskPage(desk, bottomBar = {
        PrimaryAction(desk::arrive) { Text(stringResource(R.string.customer_arrive)) }
        SecondaryAction({ desk.back(CustomerScreen.HandOver) }) { Text(stringResource(R.string.customer_not_yet)) }
        // Going back has to be saved. The tailor must reach the other orders even when nothing can be.
        if (desk.model.error != null) {
            SecondaryAction(desk::home) { Text(stringResource(R.string.live_list)) }
        }
    }) {
        Text(
            stringResource(R.string.customer_hand_over), Modifier.padding(top = OlcSpace.xl),
            style = MaterialTheme.typography.displaySmall,
        )
        Text(stringResource(R.string.customer_hand_over_help), style = customerText)
    }
}

@Composable
private fun BoardScreen(desk: CustomerDesk, cards: List<CustomerCard>) {
    DeskPage(desk, bottomBar = {
        SecondaryAction(desk.customer::handBack) { Text(stringResource(R.string.customer_hand_back)) }
    }) {
        val title = when {
            cards.any { it.canOpen } -> R.string.customer_choose
            cards.all { it.answer == CustomerAnswer.NO_FIT } -> R.string.customer_none_fit
            else -> R.string.customer_none_ready
        }
        CustomerTitle(stringResource(title))
        Text(clothSize(desk.ticket.input), style = customerText)
        desk.ticket.input.remnant?.let { Text(alreadyCut(it), style = customerText) }
        if (cards.none { it.canOpen }) Text(stringResource(R.string.customer_ask_tailor), style = customerText)
        for (card in cards) ChoiceCard(desk, card)
    }
}

@Composable
private fun ChoiceCard(desk: CustomerDesk, card: CustomerCard) {
    val body: @Composable () -> Unit = {
        Column(Modifier.padding(OlcSpace.md), verticalArrangement = Arrangement.spacedBy(OlcSpace.sm)) {
            Text(stringResource(R.string.live_sleeves, card.sleeve), style = MaterialTheme.typography.headlineSmall)
            Text(card.comparedWithOrder(desk.ticket.input), style = customerText)
            AnswerLine(card.answer)
            if (card.canOpen) {
                Picture(desk, card.index) { picture ->
                    Image(
                        picture.image, pictureDescription(desk, card.index, picture),
                        Modifier.fillMaxWidth().heightIn(max = CARD_PICTURE_DP.dp),
                        contentScale = ContentScale.Fit, filterQuality = FilterQuality.Medium,
                    )
                }
                card.leftOverText()?.let { Text(it, style = customerText) }
            } else {
                Text(card.reasonText(), style = customerText)
            }
            BasisLabel(card)
            if (card.refused) OlcPill(stringResource(R.string.customer_refused_before), tone = OlcTone.Warning)
            if (card.canOpen) {
                Text(
                    stringResource(R.string.customer_look) + " →",
                    style = MaterialTheme.typography.titleLarge, color = OlcColors.Sky,
                )
            }
        }
    }
    val edge = BorderStroke(1.dp, if (card.canOpen) OlcColors.MutedInk else OlcColors.Line)
    if (card.canOpen) {
        Surface(
            { desk.customer.look(card.index) }, Modifier.fillMaxWidth().semantics { role = Role.Button },
            enabled = !desk.model.busy, shape = OlcShapes.card, color = OlcColors.Wash, border = edge, content = body,
        )
    } else {
        Surface(
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
            shape = OlcShapes.card, color = OlcColors.Wash, border = edge, content = body,
        )
    }
}

@Composable
private fun LookScreen(desk: CustomerDesk, card: CustomerCard) {
    val ready = desk.customer.picture(card.index) is CustomerPicture.Ready
    DeskPage(desk, bottomBar = {
        PrimaryAction({ desk.choose(card.index) }, enabled = card.canOpen && ready) {
            Text(stringResource(R.string.customer_choose_this))
        }
        SecondaryAction(desk::toChoices) { Text(stringResource(R.string.customer_other_choices)) }
    }) {
        CustomerTitle(stringResource(R.string.live_sleeves, card.sleeve))
        LargePicture(desk, card, share = 0.44f)
        AnswerLine(card.answer)
        card.leftOverText()?.let { Text(it, style = customerText) }
        BasisLabel(card)
        val shapes = desk.model.layouts[card.index].orEmpty()
        for ((i, shape) in shapes.withIndex()) {
            Text("${i + 1} · ${pieceName(shape.id)}", style = customerText)
        }
        // A photo that carries no pieces is still the customer's own cloth, so it is shown beside the drawing.
        val picture = desk.customer.picture(card.index) as? CustomerPicture.Ready
        val photo = desk.model.preview
        if (desk.ticket.photo != null && photo != null && picture != null && picture.source != PictureSource.PHOTO) {
            Image(
                photo.asImageBitmap(), stringResource(R.string.live_captured),
                Modifier.fillMaxWidth().heightIn(max = CARD_PICTURE_DP.dp).clip(OlcShapes.card),
            )
        }
    }
}

@Composable
private fun TermsScreen(desk: CustomerDesk, card: CustomerCard) {
    var agreed by remember(desk.ticket.id, card.index) { mutableStateOf(false) }
    val drawn = desk.customer.picture(card.index) is CustomerPicture.Ready
    val canApprove = desk.canApprove(drawn, agreed)
    val columns = LocalDensity.current.fontScale <= 1.3f
    DeskPage(desk, bottomBar = {
        if (!desk.recorded) {
            SecondaryAction({
                desk.recordShown()
            }) { Text(stringResource(R.string.customer_try_again)) }
        }
        if (!agreed) Text(stringResource(R.string.customer_tick_first), style = MaterialTheme.typography.bodyMedium)
        val approve = if (desk.ticket.practice) R.string.sample_approve else R.string.customer_approve
        // A refusal is as large and as easy as an approval.
        if (columns) {
            Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(OlcSpace.lg)) {
                Refuse(desk, card.index, Modifier.weight(1f).fillMaxHeight())
                Approve(desk, approve, canApprove, Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(OlcSpace.lg)) {
                Refuse(desk, card.index)
                Approve(desk, approve, canApprove)
            }
        }
    }) {
        CustomerTitle(stringResource(R.string.customer_terms))
        LargePicture(desk, card, share = 0.3f)
        val pieces = desk.model.layouts[card.index].orEmpty().size
        desk.ticket.input.remnant?.let { Term(alreadyCut(it)) }
        Term(
            desk.ticket.input.sleeveAsCut(card.sleeve)
                ?: card.insteadOf?.let { stringResource(R.string.customer_term_changed, card.sleeve, it) }
                ?: stringResource(R.string.customer_term_asked, card.sleeve),
        )
        Term(pluralStringResource(R.plurals.customer_term_pieces, pieces, pieces))
        card.leftOverText()?.let { Term(it) }
        Term(stringResource(R.string.customer_term_final))
        BasisLabel(card)
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp)
                .toggleable(agreed, enabled = !desk.model.busy, role = Role.Checkbox) { agreed = it },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(agreed, null, Modifier.padding(end = OlcSpace.md))
            Text(stringResource(R.string.customer_agree), style = MaterialTheme.typography.titleLarge)
        }
        val note = if (desk.ticket.practice) R.string.sample_review_notice else R.string.live_response
        Text(stringResource(note), color = OlcColors.MutedInk, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Refuse(desk: CustomerDesk, index: Int, modifier: Modifier = Modifier) {
    OutlinedButton(
        { desk.refuse(index) }, modifier.fillMaxWidth().heightIn(min = OlcSpace.buttonHeight), shape = OlcShapes.button,
        colors = ButtonDefaults.outlinedButtonColors(contentColor = OlcColors.Ink),
        border = BorderStroke(1.5.dp, OlcColors.Ink),
    ) {
        Text(
            stringResource(R.string.customer_refuse), textAlign = TextAlign.Center,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

@Composable
private fun Approve(desk: CustomerDesk, label: Int, enabled: Boolean, modifier: Modifier = Modifier) {
    GraphiteButton({ desk.model.respond(true) }, enabled, modifier) {
        Text(stringResource(label), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun HandBackScreen(desk: CustomerDesk, approved: Boolean) {
    val haptic = LocalHapticFeedback.current
    var felt by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(approved) {
        if (approved && !felt) haptic.performHapticFeedback(HapticFeedbackType.Confirm)
        felt = true
    }
    DeskPage(desk, bottomBar = {
        PrimaryAction(desk::leave) { Text(stringResource(R.string.customer_tailor)) }
        if (!approved) {
            SecondaryAction(desk.customer::returnToChoices) { Text(stringResource(R.string.customer_other_choices)) }
        }
    }) {
        val time = desk.ticket.approved
        if (approved && time != null) {
            VerdictShape(VerdictTone.FITS, 72)
            val locale = LocalConfiguration.current.locales[0]
            val text = if (desk.ticket.practice) {
                stringResource(R.string.sample_approved)
            } else {
                stringResource(
                    R.string.customer_approved, DateFormat.getTimeInstance(DateFormat.SHORT, locale).format(Date(time)),
                )
            }
            Text(
                text, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.displaySmall,
            )
        } else {
            CustomerTitle(stringResource(R.string.customer_nothing_approved))
        }
        Text(stringResource(R.string.customer_give_back), style = MaterialTheme.typography.headlineSmall)
    }
}

@Composable
private fun Term(text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(OlcSpace.sm)) {
        Text("•", style = customerText)
        Text(text, style = customerText)
    }
}

@Composable
private fun AnswerLine(answer: CustomerAnswer) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        VerdictShape(answer.mark, 28)
        val word = when (answer) {
            CustomerAnswer.FITS -> R.string.customer_fits
            CustomerAnswer.NO_FIT -> R.string.customer_no_fit
            CustomerAnswer.TOO_TIGHT -> R.string.customer_tight
            CustomerAnswer.NOT_DECIDED -> R.string.customer_undecided
        }
        Text(stringResource(word), style = MaterialTheme.typography.titleLarge, color = toneColor(answer.mark))
    }
}

@Composable
private fun Picture(desk: CustomerDesk, index: Int, show: @Composable (CustomerPicture.Ready) -> Unit) {
    when (val picture = desk.customer.picture(index)) {
        CustomerPicture.Drawing -> Working(stringResource(R.string.customer_drawing))
        CustomerPicture.Failed -> {
            Text(stringResource(R.string.customer_not_drawn), style = customerText, color = OlcColors.Negative)
            SecondaryAction({ desk.customer.drawAgain(desk.ticket, desk.model.layouts, desk.model.preview) }) {
                Text(stringResource(R.string.customer_draw_again))
            }
        }
        is CustomerPicture.Ready -> show(picture)
    }
}

@Composable
private fun LargePicture(desk: CustomerDesk, card: CustomerCard, share: Float) {
    Picture(desk, card.index) { picture ->
        val window: Dp = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
        ZoomablePicture(picture, pictureDescription(desk, card.index, picture), window * share)
        Text(stringResource(picture.source.caption()), style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(R.string.customer_grain), style = MaterialTheme.typography.bodyMedium)
        if (picture.damaged) {
            Text(
                stringResource(desk.ticket.input.keptClearText),
                style = MaterialTheme.typography.bodyMedium, color = OlcColors.Negative,
            )
        }
    }
}

private fun PictureSource.caption() = when (this) {
    PictureSource.PHOTO -> R.string.customer_on_photo
    PictureSource.ENTERED_SIZE -> R.string.customer_on_size
    PictureSource.SIZE_CHANGED -> R.string.customer_on_changed_size
    PictureSource.PHOTO_NOT_PLACED -> R.string.customer_photo_not_placed
}

@Composable
private fun pictureDescription(desk: CustomerDesk, index: Int, picture: CustomerPicture.Ready): String {
    val names = desk.model.layouts[index].orEmpty().map { pieceName(it.id) }.joinToString(", ")
    val parts = listOfNotNull(
        clothSize(desk.ticket.input), stringResource(R.string.customer_picture, names),
        stringResource(R.string.customer_grain), stringResource(picture.source.caption()),
        if (picture.damaged) stringResource(desk.ticket.input.keptClearText) else null,
    )
    return parts.joinToString(" ")
}

@Composable
private fun clothSize(input: TapeInput): String {
    fun text(mm: String) = CustomerBoard.inches(Um((mm.toLongOrNull() ?: 0) * 1000), up = false)
    return stringResource(R.string.customer_cloth, text(input.length), text(input.width))
}

@Composable
private fun CustomerCard.comparedWithOrder(input: TapeInput) =
    input.sleeveAsCut(sleeve) ?: insteadOf?.let { stringResource(R.string.customer_instead, it) }
        ?: stringResource(R.string.customer_as_asked)

@Composable
private fun CustomerCard.leftOverText() = when {
    leftOver == null -> null
    leftOver == "0" -> stringResource(R.string.customer_left_none)
    else -> stringResource(R.string.customer_left, leftOver)
}

@Composable
private fun CustomerCard.reasonText(): String = when (decision) {
    LiveDecision.SHORT -> stringResource(R.string.customer_reason_short, needs.orEmpty())
    LiveDecision.NARROW -> stringResource(R.string.customer_reason_narrow, needs.orEmpty())
    LiveDecision.AREA -> stringResource(R.string.customer_reason_area, needs.orEmpty())
    LiveDecision.NO_FIT -> stringResource(R.string.customer_reason_none)
    LiveDecision.TIGHT -> stringResource(R.string.customer_reason_tight)
    LiveDecision.DRAFT -> stringResource(R.string.customer_reason_sizes)
    LiveDecision.ESTIMATE -> stringResource(R.string.customer_reason_estimate)
    LiveDecision.BOXED -> stringResource(R.string.customer_reason_boxed)
    LiveDecision.UNKNOWN, LiveDecision.ROWS, LiveDecision.GRID -> stringResource(R.string.customer_reason_open)
}

/** The planner's own words for a fit. A miss names what it was checked on and claims nothing verified. */
@Composable
private fun BasisLabel(card: CustomerCard) {
    // Without a pattern nothing was checked on any size.
    if (card.decision == LiveDecision.DRAFT) return
    val label = when (card.basis) {
        SizeBasis.TAPE, SizeBasis.CORRECTED ->
            if (card.canOpen) R.string.live_verified else R.string.customer_basis_entered
        SizeBasis.ESTIMATE -> if (card.canOpen) R.string.live_verified_estimate else R.string.live_confirmed
        SizeBasis.AUDITED -> if (card.canOpen) R.string.live_verified_audited else R.string.customer_basis_outline
    }
    val color = if (card.basis == SizeBasis.ESTIMATE) OlcColors.Warning else OlcColors.MutedInk
    Text(stringResource(label), style = MaterialTheme.typography.bodyLarge, color = color)
}
