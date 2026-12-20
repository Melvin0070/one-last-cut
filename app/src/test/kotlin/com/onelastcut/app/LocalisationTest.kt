package com.onelastcut.app

import android.content.res.Configuration
import com.onelastcut.app.design.OlcSpace
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.w3c.dom.Element

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalisationTest {
    private val res = File("src/main/res")

    private fun strings(dir: String): Map<String, String> = res.resolve(dir).listFiles { f -> f.extension == "xml" }
        .orEmpty()
        .flatMap { file ->
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
            val nodes = doc.getElementsByTagName("string")
            (0 until nodes.length).map { nodes.item(it) as Element }
                .filter { it.getAttribute("translatable") != "false" }
                .map { it.getAttribute("name") to it.textContent }
        }.toMap()

    private fun placeholders(text: String) = Regex("%\\d+\\$[-.\\d]*[a-z]").findAll(text).map { it.value }.toSortedSet()

    @Test
    fun `every English string has a Hindi string with the same placeholders`() {
        val english = strings("values")
        val hindi = strings("values-hi")
        assertTrue(english.isNotEmpty())
        assertEquals(emptySet(), english.keys - hindi.keys, "Missing Hindi strings")
        assertEquals(emptySet(), hindi.keys - english.keys, "Hindi strings with no English source")
        english.forEach { (name, text) ->
            assertEquals(placeholders(text), placeholders(hindi.getValue(name)), "Placeholders differ in $name")
        }
    }

    @Test
    fun `hindi locale resolves Devanagari and keeps Western digits in formatted figures`() {
        val app = RuntimeEnvironment.getApplication()
        val config = Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag("hi-IN")) }
        val context = app.createConfigurationContext(config)
        val english = app.getString(R.string.sample_run)
        val hindi = context.getString(R.string.sample_run)
        assertNotEquals(english, hindi)
        assertTrue(hindi.any { it in '\u0900'..'\u097F' })
        assertTrue(context.getString(R.string.sample_anchor, 2, 150, 40).contains("150"))
    }

    @Test
    fun `touch target floor matches the UX spec`() {
        assertEquals(56f, OlcSpace.buttonHeight.value)
    }
}
