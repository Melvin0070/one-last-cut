package com.onelastcut.app

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class StoryRoute(val title: Int, val description: Int) {
    LANGUAGE(R.string.story_language_title, R.string.story_language_body),
    KIT(R.string.story_kit_title, R.string.story_kit_body),
    SURVEY(R.string.story_survey_title, R.string.story_survey_body),
    PRACTICE(R.string.story_practice_title, R.string.story_practice_body),
    HOME(R.string.story_home_title, R.string.story_home_body),
    NOTICE(R.string.story_notice_title, R.string.story_notice_body),
    CAPTURE(R.string.story_capture_title, R.string.story_capture_body),
    READING(R.string.story_reading_title, R.string.story_reading_body),
    ORDER(R.string.story_order_title, R.string.story_order_body),
    PIECES(R.string.story_pieces_title, R.string.story_pieces_body),
    OPTIONS(R.string.story_options_title, R.string.story_options_body),
    DETAIL(R.string.story_detail_title, R.string.story_detail_body),
    CUSTOMER(R.string.story_customer_title, R.string.story_customer_body),
    CARD(R.string.story_card_title, R.string.story_card_body),
    MARKING(R.string.story_marking_title, R.string.story_marking_body),
    RECHECK(R.string.story_recheck_title, R.string.story_recheck_body),
    TIMELINE(R.string.story_timeline_title, R.string.story_timeline_body),
    SETTINGS(R.string.story_settings_title, R.string.story_settings_body),
    LOG(R.string.story_log_title, R.string.story_log_body),
    ORDERS(R.string.story_orders_title, R.string.story_orders_body),
    PROBE(R.string.story_probe_title, R.string.story_probe_body),
    KIT_EXPORT(R.string.story_kit_export_title, R.string.story_kit_export_body),
    SOLVER(R.string.story_solver_title, R.string.story_solver_body),
}

internal enum class StoryAction(val label: Int) {
    SETTINGS(R.string.story_action_settings),
    LANGUAGE(R.string.story_action_language),
    ENGLISH(R.string.story_action_english),
    SAVE_KIT(R.string.story_action_save_kit),
    SURVEY(R.string.story_action_survey),
    PRACTICE(R.string.story_action_practice),
    HOME(R.string.story_action_home),
    LOG(R.string.story_action_log),
    PROBE(R.string.story_action_probe),
    NEW_ORDER(R.string.story_action_new_order),
    CONTINUE(R.string.story_action_continue),
    OPEN_OPTION(R.string.story_action_open_option),
    SHOW_CUSTOMER(R.string.story_action_show_customer),
    FRONT(R.string.story_action_front),
    BACK_VIEW(R.string.story_action_back_view),
    APPROVE(R.string.story_action_approve),
    MARK(R.string.story_action_mark),
    PHOTO_AFTER_CUT(R.string.story_action_photo_after_cut),
    FINISH(R.string.story_action_finish),
    REFUSE(R.string.story_action_refuse),
    SHARE_PROPOSAL(R.string.story_action_share_proposal),
    PLAN_CHANGED(R.string.story_action_plan_changed),
    RESUME(R.string.story_action_resume),
    CHANGE_ORDER(R.string.story_action_change_order),
    TIMELINE(R.string.story_action_timeline),
    SOLVER(R.string.story_action_solver),
}

internal data class StoryState(
    val route: StoryRoute = StoryRoute.HOME,
    val orderStep: StoryRoute? = null,
    val orderEntry: OrderEntryState = OrderEntryState(),
    val consent: Boolean = false,
    val approved: Boolean = false,
    val frontSeen: Boolean = false,
    val backSeen: Boolean = false,
    val rechecking: Boolean = false,
    val returnTo: StoryRoute = StoryRoute.HOME,
    val logReturnTo: StoryRoute = StoryRoute.SETTINGS,
)

// Process-local rehearsal only; never creates approvals, cloth measurements or marking instructions.
internal class StoryNavigationViewModel : ViewModel() {
    private val current = MutableStateFlow(StoryState())
    val state = current.asStateFlow()
    val actions: List<StoryAction>
        get() = with(current.value) {
            val links = when (route) {
                StoryRoute.HOME -> listOfNotNull(
                    StoryAction.NEW_ORDER, StoryAction.RESUME.takeIf { orderStep != null },
                    StoryAction.PRACTICE, StoryAction.SETTINGS,
                )
                StoryRoute.LANGUAGE -> listOf(StoryAction.ENGLISH)
                StoryRoute.KIT -> listOf(StoryAction.SAVE_KIT, StoryAction.SURVEY)
                StoryRoute.SURVEY -> listOf(StoryAction.PRACTICE)
                StoryRoute.PRACTICE -> listOf(StoryAction.SOLVER)
                StoryRoute.SETTINGS -> listOf(
                    StoryAction.LANGUAGE, StoryAction.SAVE_KIT, StoryAction.SURVEY,
                    StoryAction.LOG, StoryAction.PROBE,
                )
                StoryRoute.NOTICE -> listOfNotNull(StoryAction.CONTINUE.takeIf { consent })
                StoryRoute.ORDER -> listOfNotNull(StoryAction.CONTINUE.takeIf { orderEntry.checked().order != null })
                StoryRoute.CAPTURE, StoryRoute.READING, StoryRoute.PIECES,
                -> listOf(StoryAction.CONTINUE)
                StoryRoute.OPTIONS -> listOf(StoryAction.OPEN_OPTION, StoryAction.CHANGE_ORDER)
                StoryRoute.DETAIL -> listOf(StoryAction.SHOW_CUSTOMER, StoryAction.SHARE_PROPOSAL)
                StoryRoute.CUSTOMER -> listOfNotNull(
                    StoryAction.FRONT, StoryAction.BACK_VIEW, StoryAction.REFUSE,
                    StoryAction.APPROVE.takeIf { frontSeen && backSeen },
                )
                StoryRoute.CARD -> if (approved) listOf(StoryAction.MARK) else listOf(StoryAction.SHOW_CUSTOMER)
                StoryRoute.MARKING -> listOf(StoryAction.PHOTO_AFTER_CUT)
                StoryRoute.RECHECK -> listOf(StoryAction.MARK, StoryAction.PLAN_CHANGED, StoryAction.FINISH)
                StoryRoute.TIMELINE -> listOf(StoryAction.LOG)
                else -> emptyList()
            }
            links + if (route in orderRoutes) {
                listOf(StoryAction.TIMELINE, StoryAction.HOME)
            } else if (route != StoryRoute.HOME && route != StoryRoute.CUSTOMER) {
                listOf(StoryAction.HOME)
            } else {
                emptyList()
            }
        }

    fun act(action: StoryAction) {
        if (action !in actions) return
        val s = current.value
        when (action) {
            StoryAction.HOME -> show(StoryRoute.HOME)
            StoryAction.SETTINGS -> show(StoryRoute.SETTINGS)
            StoryAction.LANGUAGE -> show(StoryRoute.LANGUAGE)
            StoryAction.ENGLISH -> show(StoryRoute.KIT)
            StoryAction.SAVE_KIT -> {
                current.value = s.copy(returnTo = s.route)
                show(StoryRoute.KIT_EXPORT)
            }
            StoryAction.SURVEY -> show(StoryRoute.SURVEY)
            StoryAction.PRACTICE -> show(StoryRoute.PRACTICE)
            StoryAction.SOLVER -> show(StoryRoute.SOLVER)
            StoryAction.LOG -> {
                current.value = s.copy(logReturnTo = s.route)
                show(StoryRoute.LOG)
            }
            StoryAction.PROBE -> show(StoryRoute.PROBE)
            StoryAction.NEW_ORDER -> current.value = StoryState(
                route = StoryRoute.NOTICE, orderStep = StoryRoute.NOTICE,
            )
            StoryAction.RESUME -> s.orderStep?.let { show(it) }
            StoryAction.CONTINUE -> advance(
                when (s.route) {
                    StoryRoute.NOTICE -> StoryRoute.CAPTURE
                    StoryRoute.CAPTURE -> if (s.rechecking) StoryRoute.RECHECK else StoryRoute.READING
                    StoryRoute.READING -> StoryRoute.ORDER
                    StoryRoute.ORDER -> StoryRoute.PIECES
                    else -> StoryRoute.OPTIONS
                },
            )
            StoryAction.OPEN_OPTION -> advance(StoryRoute.DETAIL)
            StoryAction.SHOW_CUSTOMER -> {
                current.value = s.copy(frontSeen = false, backSeen = false)
                show(StoryRoute.CUSTOMER)
            }
            StoryAction.FRONT -> current.value = s.copy(frontSeen = true)
            StoryAction.BACK_VIEW -> current.value = s.copy(backSeen = true)
            StoryAction.REFUSE, StoryAction.PLAN_CHANGED, StoryAction.CHANGE_ORDER -> {
                current.value = s.copy(approved = false, frontSeen = false, backSeen = false, rechecking = false)
                advance(if (action == StoryAction.CHANGE_ORDER) StoryRoute.ORDER else StoryRoute.OPTIONS)
            }
            StoryAction.SHARE_PROPOSAL -> {
                current.value = s.copy(approved = false)
                advance(StoryRoute.CARD)
            }
            StoryAction.APPROVE -> {
                current.value = s.copy(approved = true)
                advance(StoryRoute.CARD)
            }
            StoryAction.MARK -> if (s.approved) advance(StoryRoute.MARKING)
            StoryAction.PHOTO_AFTER_CUT -> {
                current.value = s.copy(rechecking = true)
                advance(StoryRoute.CAPTURE)
            }
            StoryAction.FINISH -> advance(StoryRoute.TIMELINE)
            StoryAction.TIMELINE -> {
                current.value = s.copy(returnTo = s.route)
                show(StoryRoute.TIMELINE)
            }
        }
    }

    fun editOrder(entry: OrderEntryState) {
        if (current.value.route == StoryRoute.ORDER) current.value = current.value.copy(orderEntry = entry)
    }

    fun setConsent(checked: Boolean) {
        if (current.value.route == StoryRoute.NOTICE) current.value = current.value.copy(consent = checked)
    }

    fun back() {
        val s = current.value
        val target = when (s.route) {
            StoryRoute.HOME -> StoryRoute.HOME
            StoryRoute.KIT_EXPORT -> s.returnTo
            StoryRoute.KIT -> StoryRoute.LANGUAGE
            StoryRoute.SURVEY -> StoryRoute.KIT
            StoryRoute.SOLVER -> StoryRoute.PRACTICE
            StoryRoute.LOG -> s.logReturnTo
            StoryRoute.PROBE, StoryRoute.LANGUAGE -> StoryRoute.SETTINGS
            StoryRoute.PIECES -> StoryRoute.ORDER
            StoryRoute.DETAIL, StoryRoute.CUSTOMER -> StoryRoute.OPTIONS
            StoryRoute.MARKING, StoryRoute.RECHECK -> StoryRoute.CARD
            StoryRoute.CAPTURE -> if (s.rechecking) StoryRoute.MARKING else StoryRoute.HOME
            StoryRoute.TIMELINE -> s.returnTo
            else -> StoryRoute.HOME
        }
        if (s.route == StoryRoute.PIECES || s.route == StoryRoute.DETAIL || s.route == StoryRoute.CUSTOMER ||
            s.route == StoryRoute.MARKING || s.route == StoryRoute.RECHECK
        ) {
            advance(target)
        } else {
            show(target)
        }
    }

    private fun show(route: StoryRoute) {
        current.value = current.value.copy(route = route)
    }

    private fun advance(route: StoryRoute) {
        current.value = current.value.copy(route = route, orderStep = route)
    }

    private companion object {
        val orderRoutes = setOf(
            StoryRoute.NOTICE, StoryRoute.CAPTURE, StoryRoute.READING, StoryRoute.ORDER,
            StoryRoute.PIECES, StoryRoute.OPTIONS, StoryRoute.DETAIL, StoryRoute.CARD,
            StoryRoute.MARKING, StoryRoute.RECHECK,
        )
    }
}
