package com.onelastcut.app

import android.content.SharedPreferences
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class FirstRunState(
    val route: StoryRoute = StoryRoute.HOME,
    val completed: Boolean = false,
    val tableSurveySaved: Boolean = false,
    val anchorUnavailable: Boolean = false,
    val saveFailed: Boolean = false,
)

internal class FirstRunViewModel(private val preferences: SharedPreferences) : ViewModel() {
    private val current = MutableStateFlow(FirstRunState())
    val state = current.asStateFlow()

    fun chooseEnglish() = Unit
    fun openKit() = Unit
    fun openSurvey() = Unit
    fun openOrder() = Unit
    fun requestAnchor() = Unit
    fun openPractice() = Unit
    fun openSolver() = Unit
    fun completePractice(sample: SampleState) = Unit
    fun back() = Unit
}
