package com.onelastcut.orders

import com.onelastcut.core.model.ApproverMethod
import com.onelastcut.core.model.EventType
import com.onelastcut.core.model.KeyId
import com.onelastcut.core.model.KeyLevel
import com.onelastcut.core.model.OrderId
import com.onelastcut.core.model.Payload
import com.onelastcut.core.model.Sha256
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Test

class CanonTest {
    // The worked example of architecture 06 §5, event 11.
    private val examplePayload =
        """{"approverMethod":"TAP","chosenLayoutHash":"76357fdd429ccf5577e2cd3fae82b4a94a5348752023676eb948f0a724f6b503","joinAcknowledged":true,"keyLevel":"TRUSTED_ENVIRONMENT","shownImageHash":"f067e477951c9a85be5f839f1b9f46a45097909fcadd53d6fc8514691d2e5d64","shownSeq":10}"""
    private val exampleBody =
        """{"av":1,"clk":{"boot":57,"elMs":412345678,"tzMin":330},"kid":"f910152c80be10ee","order":"5f3c2a9e-8b1d-4c7a-9e02-6d41b7a0c3f8","ph":"b8090064711c1653bfa8bfe165bd7cbf34eff589696ab55f3468330e3cb0b655","prev":"1c5ffdb8c322386db78069364a5c533d50bdaa610a09d50a897ebfb74b52cc64","seq":11,"t":1797502530000,"type":"APPROVED","v":1}"""

    @Test
    fun `the worked example reproduces its payload hash, body and event hash`() {
        val payload = examplePayload.toByteArray()
        assertTrue(Canon.isCanonical(payload))
        assertEquals(Sha256("b8090064711c1653bfa8bfe165bd7cbf34eff589696ab55f3468330e3cb0b655"), sha256(payload))
        val body = EventBody(
            1, ClockStamp(57, 412345678, 330), KeyId("f910152c80be10ee"),
            OrderId("5f3c2a9e-8b1d-4c7a-9e02-6d41b7a0c3f8"), sha256(payload),
            Sha256("1c5ffdb8c322386db78069364a5c533d50bdaa610a09d50a897ebfb74b52cc64"), 11, 1797502530000,
            EventType.APPROVED,
        )
        val bytes = EventCodec.encodeBody(body)
        assertEquals(exampleBody, bytes.decodeToString())
        assertEquals(Sha256("cd448e66c4570a4d06cd362c87bbdde32340287e8648cf5179c7aee0b2ed5e4d"), sha256(bytes))
        assertEquals(body, EventCodec.decodeBody(bytes))
    }

    @Test
    fun `a stored payload is the example's fields plus the document version`() {
        val approved = Payload.Approved(
            10, Sha256("f067e477951c9a85be5f839f1b9f46a45097909fcadd53d6fc8514691d2e5d64"),
            Sha256("76357fdd429ccf5577e2cd3fae82b4a94a5348752023676eb948f0a724f6b503"), ApproverMethod.TAP, true, null,
            KeyLevel.TRUSTED_ENVIRONMENT,
        )
        val bytes = EventCodec.encodePayload(approved)
        assertEquals(examplePayload.dropLast(1) + ",\"v\":1}", bytes.decodeToString())
        assertEquals(approved, EventCodec.decodePayload(EventType.APPROVED, bytes))
        assertEquals(null, EventCodec.decodePayload(EventType.REFUSED, bytes))
    }

    @Test
    fun `keys sort by byte value, nulls are dropped and only the required characters are escaped`() {
        val written = Canon.write(
            buildJsonObject {
                put("b", "é/\"\\\n\u0001")
                put("B", 1)
                put("a", JsonNull)
                put("list", JsonArray(emptyList()))
            },
        ).decodeToString()
        assertEquals("{\"B\":1,\"b\":\"é/\\\"\\\\\\n\\u0001\",\"list\":[]}", written)
        val decomposed = Canon.write(JsonPrimitive("e\u0301")).decodeToString()
        assertEquals("\"\u00e9\"", decomposed)
    }

    @Test
    fun `floats, negative zero, oversized integers and lone surrogates are writer errors`() {
        for (bad in listOf(JsonPrimitive(1.5), JsonPrimitive(1L shl 53), JsonPrimitive("\uD800"))) {
            assertFailsWith<IllegalArgumentException>("$bad") { Canon.write(bad) }
        }
        assertFalse(Canon.isCanonical("{\"a\":-0}".toByteArray()))
        assertFalse(Canon.isCanonical("{\"b\":1,\"a\":2}".toByteArray()))
        assertFalse(Canon.isCanonical("{\"a\": 1}".toByteArray()))
        assertFalse(Canon.isCanonical("{\"a\":null}".toByteArray()))
        assertFalse(Canon.isCanonical(byteArrayOf(0xff.toByte())))
    }
}
