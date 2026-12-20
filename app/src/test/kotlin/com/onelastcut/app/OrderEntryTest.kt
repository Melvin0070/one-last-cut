package com.onelastcut.app

import com.onelastcut.core.model.AllowanceClass
import com.onelastcut.core.model.BorderChoice
import com.onelastcut.core.model.CurveMode
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.Mm
import com.onelastcut.core.model.Um
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class OrderEntryTest {
    @Test
    fun `quarter input rounds half up and converts exactly at UI boundary`() {
        val cases = mapOf(
            "1" to QuarterInput("1", Mm(25.4), Um(25400)),
            " 14¼ " to QuarterInput("14.25", Mm(361.95), Um(361950)),
            "14½" to QuarterInput("14.5", Mm(368.3), Um(368300)),
            "14 ¾" to QuarterInput("14.75", Mm(374.65), Um(374650)),
            "0.124" to QuarterInput("0", Mm(0.0), Um(0)),
            "0.125" to QuarterInput("0.25", Mm(6.35), Um(6350)),
            "36.12" to QuarterInput("36", Mm(914.4), Um(914400)),
            "36.125" to QuarterInput("36.25", Mm(920.75), Um(920750)),
        )
        cases.forEach { (text, expected) -> assertEquals(expected, quarterInput(text), text) }
        listOf("", "-1", "NaN", "Infinity", "1e2", "12/4", "14¼½", "1,5", "1001").forEach {
            assertNull(quarterInput(it), it)
        }
    }

    @Test
    fun `form preserves measurement order and submits typed order with selected choices`() {
        assertEquals(listOf("B", "W", "SH", "BL", "SL", "SG", "AH", "FND", "BND"), OrderField.entries.map { it.key })
        val form = demoOrderEntry().copy(
            borders = setOf(BorderChoice("sleeve_hem"), BorderChoice("back_hem")),
            folds = setOf(FoldScheme.FLAT),
            boxMode = true,
        )
        val checked = form.checked()
        assertTrue(checked.errors.isEmpty(), checked.errors.toString())
        val order = assertNotNull(checked.order)
        assertEquals("blouse.plain_darted", order.templateId)
        assertEquals(Mm(914.4), order.measurements["B"])
        assertEquals(Mm(139.7), order.measurements["BND"])
        assertEquals(Mm(203.2), order.options.sleeveLength)
        assertEquals(listOf(Mm(203.2)), order.options.acceptableSleeveLengths)
        assertEquals(form.borders, order.options.borderEdges)
        assertEquals(form.folds, order.options.foldSchemes)
        assertTrue(order.options.boxMode)
        assertEquals(CurveMode.ENVELOPE, order.options.curveMode)
        assertTrue(order.options.allowedJoins.isEmpty())
        assertEquals(Mm(38.1), order.allowances.byClass[AllowanceClass.SIDE])
    }

    @Test
    fun `invalid missing and implausible inputs refuse with inline message`() {
        val empty = OrderEntryState().checked()
        assertNull(empty.order)
        assertEquals(OrderField.entries.toSet(), empty.errors.keys)
        assertTrue(empty.errors.values.all { it != 0 })
        val valid = demoOrderEntry()
        for (input in listOf("oops", "NaN", "-1", "0.1", "27.99", "48.01")) {
            val checked = valid.copy(values = valid.values + (OrderField.BUST to input)).checked()
            assertNull(checked.order, input)
            assertTrue(checked.errors.getValue(OrderField.BUST) != 0)
        }
        val rule = valid.copy(values = valid.values + (OrderField.SHOULDER to "18")).checked()
        assertNull(rule.order)
        assertTrue(rule.errors.getValue(OrderField.SHOULDER) != 0)
        val warning = valid.copy(values = valid.values + (OrderField.SLEEVE_ROUND to "15")).checked()
        assertNotNull(warning.order)
        assertTrue(warning.warnings.getValue(OrderField.SLEEVE_ROUND) != 0)
    }

    @Test
    fun `none border exclusive and at least one fold remains`() {
        val sleeve = BorderChoice("sleeve_hem")
        val back = BorderChoice("back_hem")
        val none = BorderChoice("none")
        val form = OrderEntryState().border(sleeve).border(back)
        assertEquals(setOf(sleeve, back), form.borders)
        assertEquals(setOf(none), form.border(none).borders)
        assertEquals(setOf(none), form.border(back).border(sleeve).borders)
        var folds = OrderEntryState()
        FoldScheme.entries.forEach { folds = folds.fold(it) }
        assertEquals(1, folds.folds.size)
        assertEquals(FoldScheme.entries.toSet(), OrderEntryState().folds)
    }

    @Test
    fun `navigation gates submission retains edits and resets new order`() {
        val nav = StoryNavigationViewModel()
        nav.act(StoryAction.NEW_ORDER)
        nav.setConsent(true)
        repeat(3) { nav.act(StoryAction.CONTINUE) }
        assertEquals(StoryRoute.ORDER, nav.state.value.route)
        assertFalse(StoryAction.CONTINUE in nav.actions)
        nav.act(StoryAction.CONTINUE)
        assertEquals(StoryRoute.ORDER, nav.state.value.route)
        nav.editOrder(demoOrderEntry())
        assertTrue(StoryAction.CONTINUE in nav.actions)
        nav.act(StoryAction.CONTINUE)
        assertEquals(StoryRoute.PIECES, nav.state.value.route)
        assertNotNull(nav.state.value.orderEntry.checked().order)
        nav.back()
        assertEquals(demoOrderEntry(), nav.state.value.orderEntry)
        nav.act(StoryAction.HOME)
        nav.act(StoryAction.RESUME)
        assertEquals(demoOrderEntry(), nav.state.value.orderEntry)
        nav.act(StoryAction.HOME)
        nav.act(StoryAction.NEW_ORDER)
        assertEquals(OrderEntryState(), nav.state.value.orderEntry)
    }

    @Test
    fun `the sample size M fills every field with a valid order`() {
        val checked = OrderEntryState(values = sampleSizeM).checked()
        assertEquals(emptyMap(), checked.errors)
        assertEquals(OrderField.entries.toSet(), sampleSizeM.keys)
        assertNotNull(checked.order)
    }
}

internal fun demoOrderEntry(): OrderEntryState = OrderEntryState(
    values = OrderField.entries.zip(listOf("36", "30", "14", "14", "8", "11", "16", "7", "5.5")).toMap(),
)
