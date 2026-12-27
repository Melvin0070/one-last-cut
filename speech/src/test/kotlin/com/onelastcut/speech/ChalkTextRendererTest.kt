package com.onelastcut.speech

import com.onelastcut.core.model.SpokenArg
import com.onelastcut.core.model.SpokenText
import com.onelastcut.core.model.TapeDistance
import com.onelastcut.core.model.TapeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ChalkTextRendererTest {
    private fun eighths(count: Int) = SpokenArg.Distance(TapeDistance(count, TapeUnit.EIGHTH_INCH))

    @Test
    fun `a mark names the corner, the way to go and both distances`() {
        val args = mapOf("along" to eighths(16), "inward" to eighths(3))
        val text = assertIs<MarkingTextResult.Rendered>(renderMarkingText(SpokenText("chalk.top.top_right", args)))
        assertEquals(
            "From the top right corner of the cloth, go two inches left along the top edge. " +
                "From there, mark three eighths inch straight in from the edge.",
            text.english,
        )
        assertTrue("2 इंच" in text.hindi && "तीन बटा आठ इंच" in text.hindi, text.hindi)
    }

    @Test
    fun `every step renders in both languages and refuses a missing or extra distance`() {
        val all = listOf("along", "inward", "down", "over", "apart").associateWith { eighths(20) }
        for ((key, sentence) in chalkSentences) {
            val args = all.filterKeys { "{$it}" in sentence.first }
            assertEquals(args.keys, all.keys.filter { "{$it}" in sentence.second }.toSet(), key)
            val text = assertIs<MarkingTextResult.Rendered>(renderMarkingText(SpokenText(key, args)))
            for (line in listOf(text.english, text.hindi)) assertFalse('{' in line || '}' in line, line)
            assertTrue(text.hindi.none { it in 'a'..'z' || it in 'A'..'Z' }, text.hindi)
            val extra = SpokenText(key, args + ("name" to eighths(1)))
            assertIs<MarkingTextResult.IncorrectArguments>(renderMarkingText(extra))
            if (args.isNotEmpty()) {
                val zero = SpokenText(key, args + (args.keys.first() to eighths(0)))
                assertIs<MarkingTextResult.IncorrectArguments>(renderMarkingText(zero))
                assertIs<MarkingTextResult.IncorrectArguments>(renderMarkingText(SpokenText(key, emptyMap())))
            }
        }
        assertIs<MarkingTextResult.UnsupportedKey>(renderMarkingText(SpokenText("chalk.bottom")))
    }
}
