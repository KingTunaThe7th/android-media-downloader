package dev.mediagrab.debug

import java.net.URI

/**
 * Keeps locally logged events from leaking anything sensitive. Media URLs frequently carry
 * signed tokens in the query string, so only scheme + host + path ever leave the device.
 */
object Redactor {

    private const val MAX_URL = 120
    private const val MAX_MESSAGE = 200

    fun url(raw: String?): String? {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val stripped = runCatching {
            val uri = URI(value)
            val scheme = uri.scheme
            val host = uri.host
            if (scheme != null && host != null) {
                "$scheme://$host${uri.rawPath.orEmpty()}"
            } else {
                value.substringBefore('?').substringBefore('#')
            }
        }.getOrElse {
            value.substringBefore('?').substringBefore('#')
        }
        return truncate(stripped, MAX_URL)
    }

    fun host(raw: String?): String? {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching { URI(value).host }.getOrNull()
            ?: value.substringAfter("://", value).substringBefore('/').substringBefore('?')
                .takeIf { it.isNotBlank() }
    }

    fun message(raw: String?): String? {
        val value = raw?.replace(WHITESPACE, " ")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return truncate(value, MAX_MESSAGE)
    }

    fun truncate(value: String, max: Int = MAX_URL): String =
        if (value.length <= max) value else value.take(max - 1) + "…"

    private val WHITESPACE = Regex("\\s+")
}
