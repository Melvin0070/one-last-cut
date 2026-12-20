package com.onelastcut.speech

import com.onelastcut.core.model.SpokenArg
import com.onelastcut.core.model.SpokenText
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DraftTextTest {
    @Test
    fun `every draft key the drafter emits has English and Hindi`() {
        val emitted = emittedDraftKeys()
        assertTrue(emitted.size >= 20, "scan found too few keys: $emitted")
        assertEquals(emptySet(), emitted - draftTexts.keys, "draft keys with no wording")
        for (key in emitted) {
            val text = assertIs<MarkingTextResult.Rendered>(renderDraftText(SpokenText(key)), key)
            assertTrue(text.english.isNotBlank() && text.english.none { it in '\u0900'..'\u097F' }, key)
            assertTrue(text.hindi.any { it in '\u0900'..'\u097F' }, "$key Hindi is not Devanagari")
        }
    }

    @Test
    fun `numbers in draft text agree between languages`() {
        for ((key, pair) in draftTexts) {
            val digits = Regex("\\d+")
            assertEquals(
                digits.findAll(pair.first).map { it.value }.toList(),
                digits.findAll(pair.second).map { it.value }.toList(),
                key,
            )
        }
        val large = assertIs<MarkingTextResult.Rendered>(renderDraftText(SpokenText("draft.nudge.large")))
        assertTrue("2 inches" in large.english && "2 इंच" in large.hindi)
    }

    @Test
    fun `unknown keys and unexpected arguments are refused`() {
        assertEquals(MarkingTextResult.UnsupportedKey("draft.nope"), renderDraftText(SpokenText("draft.nope")))
        assertEquals(
            MarkingTextResult.IncorrectArguments("draft.geometry", "x"),
            renderDraftText(SpokenText("draft.geometry", mapOf("x" to SpokenArg.Count(1)))),
        )
    }

    /** Reads the drafter's sources and bundled templates, so a new key without wording fails here. */
    private fun emittedDraftKeys(): Set<String> {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "core/drafting").isDirectory }
        val main = File(root, "core/drafting/src/main")
        val keys = mutableSetOf<String>()
        for (file in main.walkTopDown().filter { it.isFile }) {
            val source = file.readText()
            Regex("\"(draft\\.[a-z_.]+)\"").findAll(source).forEach { keys += it.groupValues[1] }
            Regex("error\\([^,]+, \"([a-z_.]+)\"\\)").findAll(source).forEach { keys += "draft." + it.groupValues[1] }
        }
        return keys
    }
}
