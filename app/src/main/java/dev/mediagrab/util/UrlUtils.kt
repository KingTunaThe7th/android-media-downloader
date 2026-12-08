package dev.mediagrab.util

import java.net.URI
import java.net.URLDecoder

/** URL hygiene helpers: normalising what the user pastes and resolving scraped relative links. */
object UrlUtils {

    private val SCHEME_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9+.\\-]*://")

    /**
     * Turns whatever the user pasted into a usable absolute http(s) URL.
     * Returns null when the text cannot plausibly be a link.
     */
    fun normalize(raw: String?): String? {
        var candidate = raw?.trim()?.replace("\u0000", "") ?: return null
        if (candidate.isEmpty()) return null
        if (candidate.startsWith("//")) candidate = "https:$candidate"

        if (!SCHEME_REGEX.containsMatchIn(candidate)) {
            val looksLikeHost = candidate.contains('.') && !candidate.contains(' ') && !candidate.contains('\n')
            if (!looksLikeHost) return null
            candidate = "https://$candidate"
        }

        return try {
            val uri = URI(candidate)
            val scheme = uri.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") return null
            if (uri.host.isNullOrBlank()) return null
            uri.toASCIIString()
        } catch (_: Exception) {
            null
        }
    }

    /** Resolves a (possibly relative) href found inside a page. */
    fun resolveRelative(baseUrl: String, reference: String?): String? {
        val ref = reference?.trim() ?: return null
        if (ref.isEmpty()) return null
        if (ref.startsWith("data:") || ref.startsWith("javascript:") || ref.startsWith("mailto:")) return null
        return try {
            val base = URI(baseUrl)
            val resolved = if (SCHEME_REGEX.containsMatchIn(ref)) URI(ref) else base.resolve(ref)
            val scheme = resolved.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") return null
            if (resolved.host.isNullOrBlank()) return null
            resolved.toASCIIString()
        } catch (_: Exception) {
            null
        }
    }

    /** Lower-case file extension from the path portion of a URL, ignoring query/fragment. */
    fun pathExtension(url: String): String? {
        val path = pathOf(url) ?: return null
        val name = path.substringAfterLast('/', "")
        val ext = name.substringAfterLast('.', "")
        return ext.lowercase().ifBlank { null }
    }

    fun fileName(url: String): String? {
        val path = pathOf(url) ?: return null
        val raw = path.substringAfterLast('/', "").ifBlank { return null }
        return try {
            URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8")
        } catch (_: Exception) {
            raw
        }
    }

    fun pathOf(url: String): String? = try {
        URI(url).rawPath
    } catch (_: Exception) {
        null
    }

    fun hostOf(url: String): String? = try {
        URI(url).host?.lowercase()
    } catch (_: Exception) {
        null
    }

    fun looksLikePlaylist(url: String): Boolean = pathExtension(url) in MimeTypes.PLAYLIST_EXTENSIONS

    fun looksLikeMedia(url: String): Boolean = MimeTypes.isMediaExtension(pathExtension(url))

    /** Host+path without query — used to de-duplicate candidates that only differ by tracking params. */
    fun withoutQuery(url: String): String = url.substringBefore('#').substringBefore('?')

    /** True when the two URLs point at the same resource once query/fragment noise is dropped. */
    fun sameResource(a: String, b: String): Boolean = withoutQuery(a) == withoutQuery(b)

    fun isHttp(url: String?): Boolean {
        val u = url ?: return false
        return u.startsWith("http://", ignoreCase = true) || u.startsWith("https://", ignoreCase = true)
    }
}
