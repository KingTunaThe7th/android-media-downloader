package dev.mediagrab.debug

import java.util.Locale

/**
 * Just enough JSON for a flat event object. Deliberately hand-rolled: the payload is a single
 * map of primitives, and pulling in kotlinx-serialization (plugin + runtime) for that would be
 * more build surface than code.
 */
internal object Json {

    fun obj(fields: Map<String, Any?>): String = buildString {
        append('{')
        var first = true
        for ((key, value) in fields) {
            if (!first) append(',')
            first = false
            append(quote(key))
            append(':')
            append(valueOf(value))
        }
        append('}')
    }

    fun valueOf(value: Any?): String = when (value) {
        null -> "null"
        is String -> quote(value)
        is Boolean -> value.toString()
        is Int, is Long, is Short, is Byte -> value.toString()
        is Float -> if (value.isFinite()) value.toString() else "null"
        is Double -> if (value.isFinite()) value.toString() else "null"
        is Number -> value.toString()
        else -> quote(value.toString())
    }

    fun quote(raw: String): String = buildString(raw.length + 2) {
        append('"')
        for (character in raw) {
            when (character) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (character < ' ') {
                    append(String.format(Locale.US, "\\u%04x", character.code))
                } else {
                    append(character)
                }
            }
        }
        append('"')
    }
}
