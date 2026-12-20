package com.onelastcut.app

import android.content.Context
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KitChecklistTest {
    private val app = RuntimeEnvironment.getApplication()

    @Test
    fun `kit page lists every item and the marker layout names all six markers`() {
        val items = KIT_NEEDS.map(app::getString)
        assertEquals(5, items.toSet().size)
        assertTrue(items.all { it.isNotBlank() })
        val layout = app.getString(R.string.kit_layout)
        (0..5).forEach { assertTrue("T$it" in layout) }
    }

    @Test
    fun `no printer shortcut reaches practice without completing setup and back returns to kit`() {
        val setup = FirstRunViewModel(app.getSharedPreferences("kit-checklist", Context.MODE_PRIVATE))
        setup.chooseEnglish()
        assertEquals(StoryRoute.KIT, setup.state.value.route)
        setup.openPractice()
        assertEquals(StoryRoute.PRACTICE, setup.state.value.route)
        assertFalse(setup.state.value.completed)
        assertFalse(setup.state.value.tableSurveySaved)
        setup.back()
        assertEquals(StoryRoute.KIT, setup.state.value.route)
    }
}
