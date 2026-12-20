package com.onelastcut.app

import android.content.Context
import android.content.SharedPreferences
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.fakes.FakeRunLog
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class FirstRunTest {
    private fun preferences(): SharedPreferences = RuntimeEnvironment.getApplication()
        .getSharedPreferences("first-run", Context.MODE_PRIVATE)

    @Test
    fun `direct layout check returns to its caller without certifying a table`() {
        val prefs = preferences()
        for (completed in listOf(false, true)) {
            prefs.edit().putBoolean("completed", completed).commit()
            val setup = FirstRunViewModel(prefs)
            val start = setup.state.value
            setup.openSolver()
            assertEquals(StoryRoute.SOLVER, setup.state.value.route)
            setup.back()
            assertEquals(start, setup.state.value)
            assertFalse(setup.state.value.tableSurveySaved)
        }
    }

    @Test
    fun `sample option preview is reachable only from practice`() {
        val setup = FirstRunViewModel(preferences())
        setup.openSampleOptions()
        assertEquals(StoryRoute.LANGUAGE, setup.state.value.route)
        setup.chooseEnglish()
        setup.openPractice()
        setup.openSampleOptions()
        assertEquals(StoryRoute.OPTIONS, setup.state.value.route)
        setup.openSampleDetail()
        assertEquals(StoryRoute.DETAIL, setup.state.value.route)
        setup.back()
        assertEquals(StoryRoute.OPTIONS, setup.state.value.route)
        setup.back()
        assertEquals(StoryRoute.PRACTICE, setup.state.value.route)
        assertFalse(setup.state.value.tableSurveySaved)
        assertFalse(setup.state.value.completed)
    }

    @Test
    fun `first launch starts at language and back cannot skip setup`() {
        val setup = FirstRunViewModel(preferences())
        assertEquals(StoryRoute.LANGUAGE, setup.state.value.route)
        setup.back()
        assertEquals(StoryRoute.LANGUAGE, setup.state.value.route)
        setup.chooseEnglish()
        assertEquals(StoryRoute.KIT, setup.state.value.route)
        setup.openKit()
        assertEquals(StoryRoute.KIT_EXPORT, setup.state.value.route)
        setup.back()
        assertEquals(StoryRoute.KIT, setup.state.value.route)
        setup.openSurvey()
        assertEquals(StoryRoute.SURVEY, setup.state.value.route)
        setup.back()
        assertEquals(StoryRoute.KIT, setup.state.value.route)
        assertFalse(setup.state.value.completed)
    }

    @Test
    fun `practice verdict completes first run across reopen but never certifies table`() = runBlocking<Unit> {
        val prefs = preferences()
        val setup = FirstRunViewModel(prefs)
        setup.chooseEnglish()
        setup.openSurvey()
        setup.requestAnchor()
        assertTrue(setup.state.value.anchorUnavailable)
        assertFalse(setup.state.value.tableSurveySaved)
        setup.openPractice()
        assertEquals(StoryRoute.PRACTICE, setup.state.value.route)
        setup.openSolver()
        assertEquals(StoryRoute.SOLVER, setup.state.value.route)
        val results = SyntheticSample.solve(FakeRunLog(), OrderId("first-run-test"))
        setup.completePractice(SampleState(stage = SampleStage.RESULTS, results = results))
        assertTrue(setup.state.value.completed)
        assertEquals(StoryRoute.HOME, setup.state.value.route)

        val reopened = FirstRunViewModel(preferences())
        assertTrue(reopened.state.value.completed)
        assertEquals(StoryRoute.HOME, reopened.state.value.route)
        assertFalse(reopened.state.value.tableSurveySaved)
        // Setup diagnostic survives reopen and is shown in the run log, not mistaken for a saved survey.
        assertTrue(reopened.state.value.anchorUnavailable)
        assertTrue(prefs.contains("completed"))
        assertTrue(prefs.contains("table_survey_saved"))
        assertFalse(prefs.getBoolean("table_survey_saved", true))
        reopened.openOrder()
        assertEquals(StoryRoute.SURVEY, reopened.state.value.route)
        reopened.back()
        assertEquals(StoryRoute.HOME, reopened.state.value.route)
    }

    @Test
    fun `unfinished or failed practice cannot mark first run done`() {
        val prefs = preferences()
        val setup = FirstRunViewModel(prefs)
        setup.chooseEnglish()
        setup.openPractice()
        setup.openSolver()
        for (stage in listOf(SampleStage.CONSENT, SampleStage.READY, SampleStage.SOLVING, SampleStage.FAILED)) {
            setup.completePractice(SampleState(stage = stage))
            assertFalse(setup.state.value.completed)
            assertEquals(StoryRoute.SOLVER, setup.state.value.route)
        }
        setup.completePractice(SampleState(stage = SampleStage.RESULTS))
        assertFalse(setup.state.value.completed)
        assertEquals(StoryRoute.LANGUAGE, FirstRunViewModel(preferences()).state.value.route)
    }

    @Test
    fun `completion write failure stays on practice and reports failure`() = runBlocking<Unit> {
        val prefs = preferences()
        val failing = object : SharedPreferences by prefs {
            override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor by prefs.edit() {
                override fun commit() = false
            }
        }
        val setup = FirstRunViewModel(failing)
        setup.chooseEnglish()
        setup.openPractice()
        setup.openSolver()
        val results = SyntheticSample.solve(FakeRunLog(), OrderId("write-failure"))
        setup.completePractice(SampleState(stage = SampleStage.RESULTS, results = results))
        assertFalse(setup.state.value.completed)
        assertEquals(StoryRoute.SOLVER, setup.state.value.route)
        assertTrue(setup.state.value.saveFailed)
        assertFalse(prefs.getBoolean("completed", false))
    }

    @Test
    fun `later launch goes home and unsurveyed order routes to real survey entry`() {
        preferences().edit().putBoolean("completed", true).putBoolean("table_survey_saved", false).commit()
        val setup = FirstRunViewModel(preferences())
        assertEquals(StoryRoute.HOME, setup.state.value.route)
        assertFalse(setup.state.value.tableSurveySaved)
        setup.openOrder()
        assertEquals(StoryRoute.SURVEY, setup.state.value.route)
        setup.requestAnchor()
        assertTrue(setup.state.value.anchorUnavailable)
        assertTrue(FirstRunViewModel(preferences()).state.value.anchorUnavailable)
    }
}
