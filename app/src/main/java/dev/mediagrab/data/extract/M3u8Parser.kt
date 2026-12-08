package dev.mediagrab.data.extract

import dev.mediagrab.util.UrlUtils

/**
 * Minimal but correct HLS text parser: enough to enumerate variants of a master playlist and
 * to list the segments of a media playlist so they can be concatenated into a file.
 */
object M3u8Parser {

    data class Variant(
        val url: String,
        val bandwidth: Long?,
        val width: Int?,
        val height: Int?,
        val codecs: String?,
    ) {
        val label: String
            get() = when {
                width != null && height != null -> "${height}p"
                bandwidth != null -> "${bandwidth / 1000} kbps"
                else -> "variant"
            }
    }

    fun isMasterPlaylist(text: String): Boolean = text.contains("#EXT-X-STREAM-INF", ignoreCase = true)

    fun isMediaPlaylist(text: String): Boolean =
        text.contains("#EXTINF", ignoreCase = true) || text.contains("#EXT-X-TARGETDURATION", ignoreCase = true)

    fun isEncrypted(text: String): Boolean = text.lineSequence().any { line ->
        val trimmed = line.trim()
        trimmed.startsWith("#EXT-X-KEY") && !trimmed.contains("METHOD=NONE", ignoreCase = true)
    }

    fun targetDurationSeconds(text: String): Long? = text.lineSequence()
        .firstOrNull { it.trim().startsWith("#EXT-X-TARGETDURATION") }
        ?.substringAfter(':')
        ?.trim()
        ?.substringBefore(',')
        ?.toLongOrNull()

    fun parseMaster(text: String, baseUrl: String): List<Variant> {
        val variants = mutableListOf<Variant>()
        val lines = text.lines()
        var index = 0
        while (index < lines.size) {
            val line = lines[index].trim()
            if (!line.startsWith("#EXT-X-STREAM-INF")) {
                index++
                continue
            }
            val attributes = parseAttributes(line.substringAfter(':', ""))
            var uri: String? = null
            var lookahead = index + 1
            while (lookahead < lines.size) {
                val next = lines[lookahead].trim()
                if (next.isNotEmpty() && !next.startsWith("#")) {
                    uri = next
                    break
                }
                lookahead++
            }
            if (uri != null) {
                val resolved = UrlUtils.resolveRelative(baseUrl, uri)
                if (resolved != null) {
                    val resolution = attributes["RESOLUTION"]?.split('x')
                    variants += Variant(
                        url = resolved,
                        bandwidth = attributes["BANDWIDTH"]?.toLongOrNull(),
                        width = resolution?.getOrNull(0)?.toIntOrNull(),
                        height = resolution?.getOrNull(1)?.toIntOrNull(),
                        codecs = attributes["CODECS"],
                    )
                }
                index = lookahead
            }
            index++
        }
        return variants.sortedWith(
            compareByDescending<Variant> { (it.width ?: 0) * (it.height ?: 0) }
                .thenByDescending { it.bandwidth ?: 0L },
        )
    }

    fun parseSegments(text: String, baseUrl: String): List<String> =
        text.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .mapNotNull { UrlUtils.resolveRelative(baseUrl, it) }

    /** Splits `BANDWIDTH=1234,RESOLUTION=640x360,CODECS="a,b"` respecting quoted commas. */
    fun parseAttributes(raw: String): Map<String, String> {
        val attributes = mutableMapOf<String, String>()
        var current = StringBuilder()
        var inQuotes = false
        val parts = mutableListOf<String>()
        for (character in raw) {
            when {
                character == '"' -> {
                    inQuotes = !inQuotes
                    current.append(character)
                }
                character == ',' && !inQuotes -> {
                    parts += current.toString()
                    current = StringBuilder()
                }
                else -> current.append(character)
            }
        }
        if (current.isNotEmpty()) parts += current.toString()

        for (part in parts) {
            val key = part.substringBefore('=', "").trim()
            if (key.isEmpty()) continue
            val value = part.substringAfter('=', "").trim().trim('"')
            attributes[key.uppercase()] = value
        }
        return attributes
    }
}
