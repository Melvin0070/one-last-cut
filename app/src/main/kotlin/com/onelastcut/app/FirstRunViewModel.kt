package com.onelastcut.app

import android.content.SharedPreferences
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class FirstRunState(
    val route: StoryRoute = StoryRoute.LANGUAGE,
    val completed: Boolean = false,
    val tableSurveySaved: Boolean = false,
    val anchorUnavailable: Boolean = false,
    val saveFailed: Boolean = false,
)

internal class FirstRunViewModel(private val preferences: SharedPreferences) : ViewModel() {
    private val completed = preferences.getBoolean("completed", false)
    private val current = MutableStateFlow(
        FirstRunState(
            route = if (completed) StoryRoute.HOME else StoryRoute.LANGUAGE,
            completed = completed,
            // No public verified-anchor handoff exists yet; legacy survey rows are not evidence.
            tableSurveySaved = false,
            anchorUnavailable = preferences.getBoolean("anchor_unavailable", false),
        ),
    )
    val state = current.asStateFlow()
    private var kitReturn = StoryRoute.KIT
    private var surveyReturn = if (completed) StoryRoute.HOME else StoryRoute.KIT
    private var logReturn = surveyReturn

    fun chooseEnglish() = show(StoryRoute.KIT)

    fun openKit() {
        kitReturn = current.value.route
        show(StoryRoute.KIT_EXPORT)
    }

    fun openSurvey() {
        surveyReturn = current.value.route
        show(StoryRoute.SURVEY)
    }

    fun openOrder() = openSurvey()

    fun requestAnchor() {
        val saved = preferences.edit().apply { putBoolean("anchor_unavailable", true) }.commit()
        current.value = current.value.copy(anchorUnavailable = true, saveFailed = !saved)
    }

    fun openPractice() = show(StoryRoute.PRACTICE)
    private var solverReturn = StoryRoute.PRACTICE

    fun openSolver() {
        solverReturn = current.value.route
        show(StoryRoute.SOLVER)
    }
    fun openSampleOptions() {
        if (current.value.route == StoryRoute.PRACTICE) show(StoryRoute.OPTIONS)
    }

    fun openSampleDetail() {
        if (current.value.route == StoryRoute.OPTIONS) show(StoryRoute.DETAIL)
    }

    fun openSettings() = show(StoryRoute.SETTINGS)
    fun openOrders() = show(StoryRoute.ORDERS)
    fun openProbe() = show(StoryRoute.PROBE)

    fun openLog() {
        logReturn = current.value.route
        show(StoryRoute.LOG)
    }

    fun completePractice(sample: SampleState) {
        if (current.value.route != StoryRoute.SOLVER || sample.stage != SampleStage.RESULTS ||
            sample.results.isEmpty()
        ) {
            return
        }
        val saved = preferences.edit().apply {
            putBoolean("completed", true)
            putBoolean("table_survey_saved", false)
        }.commit()
        current.value = if (saved) {
            current.value.copy(route = StoryRoute.HOME, completed = true, saveFailed = false)
        } else {
            current.value.copy(saveFailed = true)
        }
    }

    fun back() = show(
        when (current.value.route) {
            StoryRoute.LANGUAGE -> if (current.value.completed) StoryRoute.SETTINGS else StoryRoute.LANGUAGE
            StoryRoute.KIT -> if (current.value.completed) StoryRoute.SETTINGS else StoryRoute.LANGUAGE
            StoryRoute.KIT_EXPORT -> kitReturn
            StoryRoute.SURVEY -> surveyReturn
            StoryRoute.SOLVER -> solverReturn
            StoryRoute.OPTIONS -> StoryRoute.PRACTICE
            StoryRoute.DETAIL -> StoryRoute.OPTIONS
            StoryRoute.LOG -> logReturn
            StoryRoute.ORDERS -> StoryRoute.SETTINGS
            StoryRoute.PROBE -> StoryRoute.SETTINGS
            else -> if (current.value.completed) StoryRoute.HOME else StoryRoute.KIT
        },
    )

    private fun show(route: StoryRoute) {
        current.value = current.value.copy(route = route)
    }
}
