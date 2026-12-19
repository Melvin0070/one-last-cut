package com.onelastcut.app

import android.view.KeyEvent
import com.onelastcut.core.model.FoldInstruction
import com.onelastcut.core.model.FoldScheme
import com.onelastcut.core.model.MarkingPlan
import com.onelastcut.core.model.SpokenText
import com.onelastcut.core.model.TapeDistance
import com.onelastcut.core.model.TapeUnit
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.Test

class MarkingGuidanceTest {
    private val plan = MarkingGuidance.rehearsalPlan

    @Test
    fun `marking is locked until the customer approves`() {
        assertIs<MarkingGuide.Locked>(MarkingGuidance.open(plan, approved = false))
        assertIs<MarkingGuide.Ready>(MarkingGuidance.open(plan, approved = true))
    }

    @Test
    fun `one unrenderable step withholds the whole sequence`() {
        val fold = FoldInstruction(FoldScheme.GATE, emptyList(), null, SpokenText("fold.gate"))
        val guide = MarkingGuidance.open(plan.copy(fold = fold), approved = true)
        assertIs<MarkingGuide.Locked>(guide)
        assertTrue("fold.gate" in guide.reason)
    }

    @Test
    fun `next walks in plan order and stops at the last step, repeat stays put`() {
        var guide = MarkingGuidance.open(plan, approved = true) as MarkingGuide.Ready
        assertEquals(plan.steps.size, guide.cards.size)
        guide = MarkingGuidance.repeat(guide) as MarkingGuide.Ready
        assertEquals(0, guide.position)
        assertEquals(1, guide.repeats)
        repeat(plan.steps.size + 2) { guide = MarkingGuidance.next(guide) as MarkingGuide.Ready }
        assertTrue(guide.isLast)
        guide = MarkingGuidance.previous(guide) as MarkingGuide.Ready
        assertEquals(plan.steps.size - 2, guide.position)
    }

    @Test
    fun `headline figure is the first distance to the eighth with its edge`() {
        val guide = MarkingGuidance.open(plan, approved = true) as MarkingGuide.Ready
        assertEquals("4⅜ in", guide.cards[1].figure)
        assertEquals("BORDER", guide.cards[1].edge)
        assertEquals(null, guide.cards[0].figure)
    }

    @Test
    fun `tape distances print in shop units`() {
        assertEquals("½ in", MarkingGuidance.tape(TapeDistance(4, TapeUnit.EIGHTH_INCH)))
        assertEquals("14½ in", MarkingGuidance.tape(TapeDistance(116, TapeUnit.EIGHTH_INCH)))
        assertEquals("3 in", MarkingGuidance.tape(TapeDistance(24, TapeUnit.EIGHTH_INCH)))
        assertEquals("1\u20093/16 in", MarkingGuidance.tape(TapeDistance(19, TapeUnit.SIXTEENTH_INCH)))
        assertEquals("12 mm", MarkingGuidance.tape(TapeDistance(12, TapeUnit.MILLIMETRE)))
    }

    @Test
    fun `volume keys map to next and repeat`() {
        assertEquals(MarkingKey.NEXT, MarkingGuidance.key(KeyEvent.KEYCODE_VOLUME_DOWN))
        assertEquals(MarkingKey.REPEAT, MarkingGuidance.key(KeyEvent.KEYCODE_VOLUME_UP))
        assertEquals(null, MarkingGuidance.key(KeyEvent.KEYCODE_ENTER))
    }

    @Test
    fun `empty plan is refused rather than shown blank`() {
        assertIs<MarkingGuide.Locked>(MarkingGuidance.open(MarkingPlan(null, emptyList()), approved = true))
    }
}
