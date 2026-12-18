package com.onelastcut.core.drafting

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive

/** Checks structure before JsonObject can overwrite a repeated member. */
internal class JsonKeys(private val source: String) {
    private var index = 0

    fun check() {
        value("", 0)
        space()
        if (index != source.length) malformed()
    }

    private fun value(path: String, depth: Int) {
        if (depth > 32) throw InvalidField(path.ifEmpty { "$" }, "JSON nesting exceeds 32 levels")
        space()
        when (source.getOrNull(index)) {
            '{' -> {
                index++
                val seen = mutableSetOf<String>()
                if (!accept('}')) {
                    do {
                        space()
                        val rawKey = string(path)
                        val key = (Json.parseToJsonElement(rawKey) as JsonPrimitive).content
                        val child = if (path.isEmpty()) key else "$path.$key"
                        if (!seen.add(key)) throw InvalidField(child.ifEmpty { "$" }, "Duplicate field")
                        expect(':')
                        value(child, depth + 1)
                    } while (accept(','))
                    expect('}')
                }
            }
            '[' -> {
                index++
                var item = 0
                if (!accept(']')) {
                    do {
                        value("$path[${item++}]", depth + 1)
                    } while (accept(','))
                    expect(']')
                }
            }
            '"' -> string(path)
            else -> {
                val start = index
                while (index < source.length && source[index] !in " \t\r\n,]}") index++
                if (index == start) malformed()
            }
        }
    }

    private fun string(path: String): String {
        val start = index
        if (source.getOrNull(index++) != '"') malformed()
        while (index < source.length) {
            when (source[index++]) {
                in '\u0000'..'\u001f' -> rawControl(path)
                '\\' -> {
                    if (source.getOrNull(index)?.let { it < ' ' } == true) rawControl(path)
                    index++
                }
                '"' -> return source.substring(start, index)
            }
        }
        malformed()
    }

    private fun rawControl(path: String): Nothing =
        throw InvalidField(path.ifEmpty { "$" }, "Unescaped control character in JSON string")

    private fun space() {
        while (index < source.length && source[index] in " \t\r\n") index++
    }

    private fun accept(token: Char): Boolean {
        space()
        if (source.getOrNull(index) != token) return false
        index++
        return true
    }

    private fun expect(token: Char) {
        if (!accept(token)) malformed()
    }

    private fun malformed(): Nothing = throw InvalidField("$", "Expected a JSON template document")
}
