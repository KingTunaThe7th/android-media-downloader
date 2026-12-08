package dev.mediagrab.util

/**
 * Minimal JSON reader for the handful of API responses we parse (oEmbed, media info, Reddit
 * listings). Objects become [Map], arrays [List], numbers [Double]. Malformed input throws
 * [IllegalArgumentException], so callers wrap it in runCatching.
 */
object JsonReader {

    fun parse(text: String): Any? = JsonParser(text).readDocument()

    fun objectOf(text: String): Map<String, Any?>? = parse(text) as? Map<String, Any?>
}

fun Map<String, Any?>.objectAt(key: String): Map<String, Any?>? = this[key] as? Map<String, Any?>

fun Map<String, Any?>.arrayAt(key: String): List<Any?>? = this[key] as? List<Any?>

fun Map<String, Any?>.stringAt(key: String): String? = this[key] as? String

fun Map<String, Any?>.numberAt(key: String): Double? = (this[key] as? Number)?.toDouble()

fun Any?.asObject(): Map<String, Any?>? = this as? Map<String, Any?>

fun Any?.asArray(): List<Any?>? = this as? List<Any?>

private class JsonParser(private val text: String) {

    private var pos = 0

    fun readDocument(): Any? {
        val value = readValue()
        skipWhitespace()
        return value
    }

    private fun readValue(): Any? {
        skipWhitespace()
        if (pos >= text.length) throw IllegalArgumentException("Unexpected end of JSON")
        return when (val c = text[pos]) {
            '{' -> readObject()
            '[' -> readArray()
            '"' -> readString()
            't' -> readLiteral("true", true)
            'f' -> readLiteral("false", false)
            'n' -> readLiteral("null", null)
            else -> if (c == '-' || c.isDigit()) readNumber() else throw IllegalArgumentException("Unexpected char")
        }
    }

    private fun readObject(): Map<String, Any?> {
        val result = LinkedHashMap<String, Any?>()
        pos++
        skipWhitespace()
        if (peek() == '}') {
            pos++
            return result
        }
        while (true) {
            skipWhitespace()
            val key = readString()
            skipWhitespace()
            expect(':')
            result[key] = readValue()
            skipWhitespace()
            when (peek()) {
                ',' -> pos++
                '}' -> {
                    pos++
                    return result
                }

                else -> throw IllegalArgumentException("Expected ',' or '}' at $pos")
            }
        }
    }

    private fun readArray(): List<Any?> {
        val result = mutableListOf<Any?>()
        pos++
        skipWhitespace()
        if (peek() == ']') {
            pos++
            return result
        }
        while (true) {
            result += readValue()
            skipWhitespace()
            when (peek()) {
                ',' -> pos++
                ']' -> {
                    pos++
                    return result
                }

                else -> throw IllegalArgumentException("Expected ',' or ']' at $pos")
            }
        }
    }

    private fun readString(): String {
        expect('"')
        val builder = StringBuilder()
        while (true) {
            if (pos >= text.length) throw IllegalArgumentException("Unterminated string")
            when (val c = text[pos++]) {
                '"' -> return builder.toString()
                '\\' -> {
                    when (val escape = text[pos++]) {
                        '"' -> builder.append('"')
                        '\\' -> builder.append('\\')
                        '/' -> builder.append('/')
                        'b' -> builder.append('\b')
                        'f' -> builder.append('\u000C')
                        'n' -> builder.append('\n')
                        'r' -> builder.append('\r')
                        't' -> builder.append('\t')
                        'u' -> {
                            builder.append(text.substring(pos, pos + 4).toInt(16).toChar())
                            pos += 4
                        }

                        else -> throw IllegalArgumentException("Bad escape")
                    }
                }

                else -> builder.append(c)
            }
        }
    }

    private fun readNumber(): Double {
        val start = pos
        while (pos < text.length && (text[pos].isDigit() || text[pos] in "+-.eE")) pos++
        return text.substring(start, pos).toDoubleOrNull()
            ?: throw IllegalArgumentException("Bad number at $start")
    }

    private fun readLiteral(literal: String, value: Any?): Any? {
        if (!text.startsWith(literal, pos)) throw IllegalArgumentException("Bad literal at $pos")
        pos += literal.length
        return value
    }

    private fun peek(): Char = if (pos < text.length) text[pos] else '\u0000'

    private fun expect(c: Char) {
        if (peek() != c) throw IllegalArgumentException("Expected '$c' at $pos")
        pos++
    }

    private fun skipWhitespace() {
        while (pos < text.length && text[pos].isWhitespace()) pos++
    }
}
