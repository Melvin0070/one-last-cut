package com.onelastcut.orders

import com.onelastcut.core.model.Bytes
import com.onelastcut.core.model.Sha256
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.text.Normalizer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The canonical JSON writer of architecture 06 §5 for structures already reduced to [JsonElement].
 *
 * Applied here: UTF-8 with no whitespace, keys sorted by UTF-8 byte value, no `null` member, integers only within
 * ±(2^53 − 1), NFC strings with the minimal escape set. Not applied, because a [JsonElement] no longer says which lists
 * came from a `Set`: sorting set elements. Sets therefore keep the caller's iteration order, which is deterministic for
 * Kotlin's insertion-ordered sets but means two equal sets built in different orders hash differently. No golden
 * documents from the Python oracle exist yet, so byte compatibility with it is untested.
 */
internal object Canon {
    private const val MAX_INT = (1L shl 53) - 1
    private val integer = Regex("-?(0|[1-9][0-9]*)")

    /** Throws [IllegalArgumentException] for anything the rules forbid: a float, a null in a list, a lone surrogate. */
    fun write(element: JsonElement): ByteArray = StringBuilder().also { it.emit(element) }.toString().toByteArray()

    /** Null for bytes that are not strict UTF-8 JSON. */
    fun parse(bytes: ByteArray): JsonElement? = try {
        val text = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
        Json.parseToJsonElement(text)
    } catch (_: CharacterCodingException) {
        null
    } catch (_: SerializationException) {
        null
    }

    /** True when the bytes are exactly the canonical form of what they parse to. */
    fun isCanonical(bytes: ByteArray): Boolean {
        val parsed = parse(bytes) ?: return false
        return try {
            write(parsed).contentEquals(bytes)
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    private fun StringBuilder.emit(element: JsonElement) {
        when (element) {
            is JsonObject -> {
                append('{')
                val members = element.entries.filter { it.value !is JsonNull }
                    .map { nfc(it.key) to it.value }
                    .sortedWith { a, b -> compareBytes(a.first, b.first) }
                require(members.map { it.first }.toSet().size == members.size) { "Duplicate key after NFC" }
                members.forEachIndexed { i, (key, value) ->
                    if (i > 0) append(',')
                    string(key)
                    append(':')
                    emit(value)
                }
                append('}')
            }
            is JsonArray -> {
                append('[')
                element.forEachIndexed { i, value ->
                    require(value !is JsonNull) { "A list holds null" }
                    if (i > 0) append(',')
                    emit(value)
                }
                append(']')
            }
            JsonNull -> throw IllegalArgumentException("null is never written")
            is JsonPrimitive -> when {
                element.isString -> string(nfc(element.content))
                element.content == "true" || element.content == "false" -> append(element.content)
                else -> {
                    val text = element.content
                    require(integer.matches(text) && text != "-0") { "Not an integer: $text" }
                    val value = requireNotNull(text.toLongOrNull()) { "Integer out of range: $text" }
                    require(value in -MAX_INT..MAX_INT) { "Integer out of range: $text" }
                    append(text)
                }
            }
        }
    }

    private fun nfc(text: String): String {
        text.forEachIndexed { i, c ->
            val paired = when {
                c.isHighSurrogate() -> text.getOrNull(i + 1)?.isLowSurrogate() == true
                c.isLowSurrogate() -> text.getOrNull(i - 1)?.isHighSurrogate() == true
                else -> true
            }
            require(paired) { "Lone surrogate" }
        }
        return Normalizer.normalize(text, Normalizer.Form.NFC)
    }

    private fun StringBuilder.string(text: String) {
        append('"')
        for (c in text) {
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\t' -> append("\\t")
                '\n' -> append("\\n")
                '\u000C' -> append("\\f")
                '\r' -> append("\\r")
                else -> if (c < ' ') append("\\u00").append("%02x".format(c.code)) else append(c)
            }
        }
        append('"')
    }

    private fun compareBytes(a: String, b: String): Int {
        val x = a.toByteArray()
        val y = b.toByteArray()
        for (i in 0 until minOf(x.size, y.size)) {
            val d = (x[i].toInt() and 0xff) - (y[i].toInt() and 0xff)
            if (d != 0) return d
        }
        return x.size - y.size
    }
}

/** The canonical bytes (06 §5) of a JSON object, with the document version. Throws if it holds a decimal number. */
fun canonicalDocument(json: String): Bytes {
    val fields = Json.parseToJsonElement(json) as JsonObject
    return Bytes(Canon.write(JsonObject(fields + ("v" to JsonPrimitive(1)))))
}

internal fun sha256(bytes: ByteArray): Sha256 =
    Sha256(MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) })
