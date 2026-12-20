package com.onelastcut.app

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class MustStoryNavigationTest {
    @Test
    fun `every Must story screen is reachable from home using offered actions`() {
        val nav = StoryNavigationViewModel()
        val visited = mutableSetOf(StoryRoute.HOME)
        fun go(action: StoryAction, expected: StoryRoute) {
            assertTrue(action in nav.actions, "${nav.state.value.route} must offer $action")
            nav.act(action)
            assertEquals(expected, nav.state.value.route)
            visited += expected
        }
        go(StoryAction.SETTINGS, StoryRoute.SETTINGS)
        go(StoryAction.LANGUAGE, StoryRoute.LANGUAGE)
        go(StoryAction.ENGLISH, StoryRoute.KIT)
        go(StoryAction.SAVE_KIT, StoryRoute.KIT_EXPORT)
        nav.back()
        go(StoryAction.SURVEY, StoryRoute.SURVEY)
        go(StoryAction.PRACTICE, StoryRoute.PRACTICE)
        go(StoryAction.HOME, StoryRoute.HOME)
        go(StoryAction.SETTINGS, StoryRoute.SETTINGS)
        go(StoryAction.LOG, StoryRoute.LOG)
        nav.back()
        go(StoryAction.PROBE, StoryRoute.PROBE)
        go(StoryAction.HOME, StoryRoute.HOME)
        go(StoryAction.NEW_ORDER, StoryRoute.NOTICE)
        nav.setConsent(true)
        go(StoryAction.CONTINUE, StoryRoute.CAPTURE)
        go(StoryAction.CONTINUE, StoryRoute.READING)
        go(StoryAction.CONTINUE, StoryRoute.ORDER)
        nav.editOrder(demoOrderEntry())
        go(StoryAction.CONTINUE, StoryRoute.PIECES)
        go(StoryAction.CONTINUE, StoryRoute.OPTIONS)
        go(StoryAction.OPEN_OPTION, StoryRoute.DETAIL)
        go(StoryAction.SHOW_CUSTOMER, StoryRoute.CUSTOMER)
        go(StoryAction.FRONT, StoryRoute.CUSTOMER)
        go(StoryAction.BACK_VIEW, StoryRoute.CUSTOMER)
        go(StoryAction.APPROVE, StoryRoute.CARD)
        go(StoryAction.MARK, StoryRoute.MARKING)
        go(StoryAction.PHOTO_AFTER_CUT, StoryRoute.CAPTURE)
        go(StoryAction.CONTINUE, StoryRoute.RECHECK)
        go(StoryAction.FINISH, StoryRoute.TIMELINE)
        // UX spec section 16: S01-S16, S18, S20-S22; S17/S19 are Should.
        assertTrue(
            setOf(
                StoryRoute.LANGUAGE, StoryRoute.KIT, StoryRoute.SURVEY, StoryRoute.PRACTICE,
                StoryRoute.HOME, StoryRoute.NOTICE, StoryRoute.CAPTURE, StoryRoute.READING,
                StoryRoute.ORDER, StoryRoute.PIECES, StoryRoute.OPTIONS, StoryRoute.DETAIL,
                StoryRoute.CUSTOMER, StoryRoute.CARD, StoryRoute.MARKING, StoryRoute.RECHECK,
                StoryRoute.TIMELINE, StoryRoute.SETTINGS, StoryRoute.LOG, StoryRoute.PROBE,
            ).all { it in visited },
            "Missing Must route: $visited",
        )
        val context = RuntimeEnvironment.getApplication()
        visited.forEach { route ->
            assertTrue(context.getString(route.title).isNotBlank())
            assertTrue(context.getString(route.description).isNotBlank())
        }
    }

    @Test
    fun `notice approval and changed plan gates cannot be bypassed`() {
        val nav = StoryNavigationViewModel()
        nav.act(StoryAction.MARK)
        assertEquals(StoryRoute.HOME, nav.state.value.route)
        nav.act(StoryAction.NEW_ORDER)
        nav.act(StoryAction.CONTINUE)
        assertEquals(StoryRoute.NOTICE, nav.state.value.route)
        nav.setConsent(true)
        repeat(3) { nav.act(StoryAction.CONTINUE) }
        nav.editOrder(demoOrderEntry())
        repeat(2) { nav.act(StoryAction.CONTINUE) }
        assertEquals(StoryRoute.OPTIONS, nav.state.value.route)
        nav.act(StoryAction.OPEN_OPTION)
        nav.act(StoryAction.SHOW_CUSTOMER)
        nav.act(StoryAction.APPROVE)
        assertEquals(StoryRoute.CUSTOMER, nav.state.value.route)
        nav.act(StoryAction.FRONT)
        nav.act(StoryAction.APPROVE)
        assertEquals(StoryRoute.CUSTOMER, nav.state.value.route)
        nav.act(StoryAction.BACK_VIEW)
        nav.act(StoryAction.REFUSE)
        assertEquals(StoryRoute.OPTIONS, nav.state.value.route)
        assertFalse(nav.state.value.approved)
        nav.act(StoryAction.OPEN_OPTION)
        nav.act(StoryAction.SHARE_PROPOSAL)
        assertEquals(StoryRoute.CARD, nav.state.value.route)
        nav.act(StoryAction.MARK)
        assertEquals(StoryRoute.CARD, nav.state.value.route)
        assertFalse(nav.state.value.approved)
        nav.act(StoryAction.SHOW_CUSTOMER)
        nav.act(StoryAction.FRONT)
        nav.act(StoryAction.BACK_VIEW)
        nav.act(StoryAction.APPROVE)
        nav.act(StoryAction.MARK)
        nav.act(StoryAction.PHOTO_AFTER_CUT)
        nav.act(StoryAction.CONTINUE)
        nav.act(StoryAction.PLAN_CHANGED)
        assertEquals(StoryRoute.OPTIONS, nav.state.value.route)
        assertFalse(nav.state.value.approved)
        nav.act(StoryAction.MARK)
        assertEquals(StoryRoute.OPTIONS, nav.state.value.route)
    }

    @Test
    fun `back never undoes stage and home resumes current step`() {
        val nav = StoryNavigationViewModel()
        nav.act(StoryAction.NEW_ORDER)
        nav.setConsent(true)
        nav.act(StoryAction.CONTINUE)
        nav.back()
        assertEquals(StoryRoute.HOME, nav.state.value.route)
        nav.act(StoryAction.RESUME)
        assertEquals(StoryRoute.CAPTURE, nav.state.value.route)
        nav.act(StoryAction.CONTINUE)
        nav.act(StoryAction.CONTINUE)
        nav.editOrder(demoOrderEntry())
        nav.act(StoryAction.CONTINUE)
        assertEquals(StoryRoute.PIECES, nav.state.value.route)
        nav.back()
        assertEquals(StoryRoute.ORDER, nav.state.value.route)
        nav.act(StoryAction.CONTINUE)
        nav.act(StoryAction.CONTINUE)
        nav.back()
        assertEquals(StoryRoute.HOME, nav.state.value.route)
        nav.act(StoryAction.RESUME)
        assertEquals(StoryRoute.OPTIONS, nav.state.value.route)
        nav.act(StoryAction.CHANGE_ORDER)
        assertEquals(StoryRoute.ORDER, nav.state.value.route)
        nav.act(StoryAction.TIMELINE)
        assertEquals(StoryRoute.TIMELINE, nav.state.value.route)
        nav.act(StoryAction.LOG)
        nav.back()
        assertEquals(StoryRoute.TIMELINE, nav.state.value.route)
        nav.back()
        assertEquals(StoryRoute.ORDER, nav.state.value.route)
        nav.act(StoryAction.HOME)
        nav.act(StoryAction.PRACTICE)
        nav.act(StoryAction.SOLVER)
        assertEquals(StoryRoute.SOLVER, nav.state.value.route)
        nav.back()
        assertEquals(StoryRoute.PRACTICE, nav.state.value.route)
        nav.act(StoryAction.HOME)
        nav.act(StoryAction.RESUME)
        assertEquals(StoryRoute.ORDER, nav.state.value.route)
    }
}
