package com.onelastcut.vision.capture

import com.onelastcut.core.model.Gate
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CaptureMessagesTest {
    @Test
    fun `catalog maps every gate and camera failure with distinct exposure guidance`() {
        for (gate in Gate.entries) {
            assertEquals("GATE_${gate.name}", gate.captureMessage().name)
        }
        for (failure in CameraFailure.entries) {
            assertEquals("CAMERA_${failure.name}", failure.captureMessage().name)
        }
        assertTrue(Gate.TILT.captureMessage().advisoryOnly)
        assertTrue(Gate.entries.filterNot { it == Gate.TILT }.none { it.captureMessage().advisoryOnly })
        assertTrue(CaptureMessage.EXPOSURE_BRIGHT != Gate.EXPOSURE.captureMessage())
        val latch = TemporalCaptureGate(100_000_000)
        val attempt = latch.start(0)
        val timeout = assertIs<TemporalCaptureGateSignal.TimedOut>(latch.tick(attempt, 60_000_000_000))
        assertEquals(R.string.capture_gate_timeout, captureTextResource(timeout.refusal.cause.textKey))
        assertEquals(
            R.string.capture_check_lighting_and_six_markers,
            captureTextResource(timeout.refusal.action.textKey),
        )
    }

    @Test
    fun `every gate and camera failure has a cause and action in English and Hindi`() {
        val prefixes = Gate.entries.map { "capture_${it.name.lowercase(Locale.ROOT)}" } +
            CameraFailure.entries.map { "capture_camera_${it.name.lowercase(Locale.ROOT)}" } +
            listOf("capture_exposure_bright")
        val keys = prefixes.flatMap { listOf("${it}_cause", "${it}_action") } +
            listOf("capture_gate_timeout", "capture_check_lighting_and_six_markers")
        for (locale in listOf("values", "values-hi")) {
            val file = File("src/main/res/$locale/strings.xml")
            assertTrue(file.isFile, "Missing explicit $locale translations")
            val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
                .getElementsByTagName("string")
            val strings = (0 until nodes.length).associate { index ->
                val node = nodes.item(index)
                node.attributes.getNamedItem("name").nodeValue to node.textContent
            }
            val defaultNodes = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(File("src/main/res/values/strings.xml")).getElementsByTagName("string")
            val surveyKeys = (0 until defaultNodes.length).map {
                defaultNodes.item(it).attributes.getNamedItem("name").nodeValue
            }.filter { it.startsWith("survey_") }
            for (key in keys + surveyKeys) {
                assertTrue(!strings[key].isNullOrBlank(), "$locale: missing or blank $key")
            }
        }
    }
}
