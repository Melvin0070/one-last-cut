package com.onelastcut.app

import com.onelastcut.core.model.Um

/** Where the phone is between the tailor and the customer. Kept apart from the order, which only records answers. */
internal data class CustomerVisit(
    val ticketId: String,
    /** The tailor's language, put back when the phone is. */
    val language: String,
    val place: Place = Place.HAND_OVER,
    val looking: Int? = null,
    /** The layout the customer has just said no to, until the order has recorded it. */
    val refusing: Int? = null,
    val refused: Set<Int> = emptySet(),
    /** The language the order last recorded the choice as shown in. An answer in another one would not match it. */
    val shownIn: String? = null,
) {
    enum class Place { HAND_OVER, WITH_CUSTOMER, HAND_BACK }

    /** A phone that was put down may be picked up by either of them. */
    fun interrupted() = if (place == Place.WITH_CUSTOMER) copy(place = Place.HAND_OVER, refusing = null) else this

    fun settled(step: LiveStep) = if (refusing != null && step == LiveStep.LAYOUT) {
        copy(refusing = null, refused = refused + refusing, looking = null)
    } else {
        this
    }
}

internal sealed interface CustomerScreen {
    data object HandOver : CustomerScreen
    data object Board : CustomerScreen
    data class Look(val index: Int) : CustomerScreen
    data class Terms(val index: Int) : CustomerScreen
    data class HandBack(val approved: Boolean) : CustomerScreen
}

/**
 * Null while the tailor has the phone. An order waiting for its answer always starts at the hand-over, so a reopened
 * order never lands on the approval itself.
 */
internal fun customerScreen(ticket: LiveTicket, visit: CustomerVisit?): CustomerScreen? {
    val here = visit?.takeIf { it.ticketId == ticket.id }
    return when (ticket.step) {
        LiveStep.LAYOUT -> when (here?.place) {
            null -> null
            CustomerVisit.Place.HAND_OVER -> CustomerScreen.HandOver
            CustomerVisit.Place.WITH_CUSTOMER -> here.looking?.let(CustomerScreen::Look) ?: CustomerScreen.Board
            CustomerVisit.Place.HAND_BACK -> CustomerScreen.HandBack(approved = false)
        }
        LiveStep.CUSTOMER -> {
            val index = ticket.selection
            if (here?.place == CustomerVisit.Place.WITH_CUSTOMER && index != null) {
                CustomerScreen.Terms(index)
            } else {
                CustomerScreen.HandOver
            }
        }
        // Even after an interruption: the visit ends, and the tailor's language returns, only at the hand-back.
        LiveStep.CHECK -> here?.let { CustomerScreen.HandBack(approved = true) }
        else -> null
    }
}

internal enum class CustomerAnswer(val mark: VerdictTone) {
    FITS(VerdictTone.FITS),
    NO_FIT(VerdictTone.NO_FIT),
    TOO_TIGHT(VerdictTone.TIGHT),
    NOT_DECIDED(VerdictTone.NOT_DECIDED),
}

internal data class CustomerCard(
    val index: Int,
    val sleeve: String,
    /** The sleeve the customer asked for, when this is a different one. */
    val insteadOf: String?,
    val answer: CustomerAnswer,
    val decision: LiveDecision,
    /** Cloth left along the grain, rounded down. Null when the planner did not say. */
    val leftOver: String?,
    /** The least length or width the planner proved necessary, rounded up. */
    val needs: String?,
    val basis: SizeBasis,
    val readBy: ReadBy?,
    val refused: Boolean,
) {
    val canOpen get() = answer == CustomerAnswer.FITS
}

internal object CustomerBoard {
    fun cards(ticket: LiveTicket, layouts: Map<Int, List<Outline>>, refused: Set<Int> = emptySet()) =
        ticket.options.mapIndexed { index, option ->
            val answer = answer(option, layouts[index])
            val asked = quarterInput(ticket.input.values[OrderField.SLEEVE_LENGTH].orEmpty())?.text
            CustomerCard(
                index = index,
                sleeve = option.sleeve,
                insteadOf = asked?.takeIf { it != option.sleeve },
                answer = answer,
                decision = option.decision,
                leftOver = option.remainingMm.takeIf { it >= 0 && answer == CustomerAnswer.FITS }
                    ?.let { inches(Um(it * 1000), up = false) },
                needs = option.minimumMm.takeIf { it > 0 }?.let { inches(Um(it * 1000), up = true) },
                basis = ticket.basis,
                readBy = ticket.readBy,
                refused = index in refused,
            )
        }

    /** A fit counts only with the outlines that were checked again for this screen. */
    private fun answer(option: LiveOption, layout: List<Outline>?): CustomerAnswer = when (option.decision) {
        LiveDecision.ROWS, LiveDecision.GRID -> {
            val proven = option.fit?.let { OptionBoardPresenter.tone(it) } == VerdictTone.FITS
            if (proven && !layout.isNullOrEmpty()) CustomerAnswer.FITS else CustomerAnswer.NOT_DECIDED
        }
        LiveDecision.SHORT, LiveDecision.NARROW, LiveDecision.AREA, LiveDecision.NO_FIT -> CustomerAnswer.NO_FIT
        LiveDecision.TIGHT -> CustomerAnswer.TOO_TIGHT
        LiveDecision.DRAFT, LiveDecision.UNKNOWN, LiveDecision.ESTIMATE, LiveDecision.BOXED ->
            CustomerAnswer.NOT_DECIDED
    }

    /** The customer has to have seen this very layout, and said the sentence above the button is true. */
    fun canApprove(
        ticket: LiveTicket,
        layouts: Map<Int, List<Outline>>,
        visit: CustomerVisit?,
        language: String,
        drawn: Boolean,
        agreed: Boolean,
    ): Boolean {
        val terms = customerScreen(ticket, visit) as? CustomerScreen.Terms ?: return false
        return visit?.shownIn == language && drawn && agreed &&
            cards(ticket, layouts).getOrNull(terms.index)?.canOpen == true
    }

    /** To the eighth, as a tailor's tape reads: "29¼". */
    fun inches(length: Um, up: Boolean): String {
        val count = length.value / EIGHTH_UM + if (up && length.value % EIGHTH_UM > 0) 1 else 0
        val whole = count / 8
        val part = EIGHTHS[(count % 8).toInt()]
        return if (whole == 0L && part.isNotEmpty()) part else "$whole$part"
    }

    private const val EIGHTH_UM = 3175L
    private val EIGHTHS = listOf("", "⅛", "¼", "⅜", "½", "⅝", "¾", "⅞")
}
