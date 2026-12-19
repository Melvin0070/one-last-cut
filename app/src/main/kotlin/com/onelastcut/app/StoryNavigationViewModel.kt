package com.onelastcut.app

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class StoryRoute(val title: Int = R.string.app_name, val description: Int = R.string.walk_on_fakes) {
    LANGUAGE,
    KIT,
    SURVEY,
    PRACTICE,
    HOME,
    NOTICE,
    CAPTURE,
    READING,
    ORDER,
    PIECES,
    OPTIONS,
    DETAIL,
    CUSTOMER,
    CARD,
    MARKING,
    RECHECK,
    TIMELINE,
    SETTINGS,
    LOG,
    PROBE,
    KIT_EXPORT,
    SOLVER,
}

internal enum class StoryAction {
    SETTINGS,
    LANGUAGE,
    ENGLISH,
    SAVE_KIT,
    SURVEY,
    PRACTICE,
    HOME,
    LOG,
    PROBE,
    NEW_ORDER,
    CONTINUE,
    OPEN_OPTION,
    SHOW_CUSTOMER,
    FRONT,
    BACK_VIEW,
    APPROVE,
    MARK,
    PHOTO_AFTER_CUT,
    FINISH,
    REFUSE,
    SHARE_PROPOSAL,
    PLAN_CHANGED,
    RESUME,
    CHANGE_ORDER,
    TIMELINE,
    SOLVER,
}

internal data class StoryState(val route: StoryRoute = StoryRoute.HOME, val approved: Boolean = false)

internal class StoryNavigationViewModel : ViewModel() {
    private val current = MutableStateFlow(StoryState())
    val state = current.asStateFlow()
    val actions: List<StoryAction> get() = emptyList()

    fun act(action: StoryAction) = Unit

    fun setConsent(checked: Boolean) = Unit

    fun back() = Unit
}
