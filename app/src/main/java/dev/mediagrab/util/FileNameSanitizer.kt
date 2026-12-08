package dev.mediagrab.util

import java.util.Locale

/** Makes scraped page titles and URL slugs safe to use as file names on any volume. */
object FileNameSanitizer {

    private val ILLEGAL = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")
    private val WHITESPACE = Regex("\\s+")
    private const val MAX_BASE_LENGTH = 80

    fun sanitize(raw: String?, fallback: String = "media"): String {
        val stripped = (raw ?: "")
            .substringBefore('?')
            .substringBefore('#')
            .replace(ILLEGAL, "_")
            .replace(WHITESPACE, " ")
            .trim()
            .trim('.')
            .trim()

        val clipped = if (stripped.length > MAX_BASE_LENGTH) stripped.take(MAX_BASE_LENGTH).trim() else stripped
        return clipped.ifBlank { fallback }
    }

    /** Splits "clip.final.mp4" into ("clip.final", "mp4"). Extension is lower-cased. */
    fun splitExtension(name: String): Pair<String, String> {
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot == name.length - 1) return name to ""
        return name.substring(0, dot) to name.substring(dot + 1).lowercase(Locale.ROOT)
    }

    fun withExtension(baseName: String, extension: String): String {
        val ext = extension.trim().trimStart('.').lowercase(Locale.ROOT)
        val (stem, _) = splitExtension(baseName)
        return if (ext.isBlank()) stem else "$stem.$ext"
    }

    /** "clip", "clip (1)", "clip (2)" … avoiding anything already taken. */
    fun unique(baseName: String, taken: Set<String>): String {
        val (stem, ext) = splitExtension(baseName)
        if (baseName.lowercase(Locale.ROOT) !in taken.map { it.lowercase(Locale.ROOT) }) return baseName
        var index = 1
        while (index < 10_000) {
            val candidate = if (ext.isEmpty()) "$stem ($index)" else "$stem ($index).$ext"
            if (candidate.lowercase(Locale.ROOT) !in taken.map { it.lowercase(Locale.ROOT) }) return candidate
            index++
        }
        return baseName
    }
}
