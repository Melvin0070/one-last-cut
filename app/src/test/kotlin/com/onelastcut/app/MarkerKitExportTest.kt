package com.onelastcut.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException

class MarkerKitExportTest {
    private val bytes = byteArrayOf(0, 1, 127, -1)
    private val source = { ByteArrayInputStream(bytes) }

    @Test
    fun `save copies the original bytes exactly and closes both streams`() {
        var inputClosed = false
        var outputClosed = false
        val input = object : ByteArrayInputStream(bytes) {
            override fun close() {
                inputClosed = true
            }
        }
        val output = object : ByteArrayOutputStream() {
            override fun close() {
                outputClosed = true
            }
        }
        assertEquals(MarkerKitSave.Saved, saveMarkerKit({ input }, { output }))
        assertContentEquals(bytes, output.toByteArray())
        assertTrue(inputClosed && outputClosed)
    }

    @Test
    fun `picker cancellation does not open the asset`() {
        var opened = false
        val result = saveMarkerKit({
            opened = true
            source()
        }, null)
        assertEquals(MarkerKitSave.Cancelled, result)
        assertFalse(opened)
    }

    @Test
    fun `unavailable or inaccessible destination does not report success`() {
        assertEquals(MarkerKitSave.Failed, saveMarkerKit(source, { null }))
        assertEquals(MarkerKitSave.Failed, saveMarkerKit(source, { throw SecurityException() }))
    }

    @Test
    fun `source open write and close failures do not report success`() {
        val writeFailure = object : OutputStream() {
            override fun write(b: Int): Unit = throw IOException()
        }
        val closeFailure = object : ByteArrayOutputStream() {
            override fun close(): Unit = throw IOException()
        }
        assertEquals(MarkerKitSave.Failed, saveMarkerKit({ throw IOException() }, { error("No destination needed") }))
        assertEquals(MarkerKitSave.Failed, saveMarkerKit(source, { writeFailure }))
        assertEquals(MarkerKitSave.Failed, saveMarkerKit(source, { closeFailure }))
    }

    @Test
    fun `coroutine cancellation is not turned into a save failure`() {
        assertFailsWith<CancellationException> {
            saveMarkerKit(source, { throw CancellationException() })
        }
    }
}
