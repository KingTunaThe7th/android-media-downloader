package dev.mediagrab.data.extract.site

import dev.mediagrab.data.model.MediaCandidate
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * What a site-specific extractor knows about a link.
 *
 * [NotHandled] means "not my site" and the caller falls through to generic scraping.
 * [Unavailable] means the link *is* ours but cannot be fetched right now — the message is
 * shown to the user verbatim, so it has to be actionable.
 */
sealed interface SiteOutcome {

    data class Found(
        val candidates: List<MediaCandidate>,
        val title: String? = null,
        val thumbnailUrl: String? = null,
    ) : SiteOutcome

    data class Unavailable(val message: String) : SiteOutcome

    data object NotHandled : SiteOutcome
}

fun interface SiteResolver {
    suspend fun resolve(url: String): SiteOutcome
}

/** HTTP helpers shared by the site extractors. */
internal object SiteSupport {

    /** A plain desktop Chrome UA: what these sites serve their full markup to. */
    const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/122.0.0.0 Safari/537.36"

    data class Response(val status: Int, val finalUrl: String, val body: String?)

    /** GETs [url] following redirects, reading at most [maxBytes] of the body. */
    fun get(
        client: OkHttpClient,
        url: String,
        headers: Map<String, String> = emptyMap(),
        maxBytes: Long = DEFAULT_MAX_BYTES,
        timeoutSeconds: Int = DEFAULT_TIMEOUT_SECONDS,
    ): Response? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", DESKTOP_UA)
            .header("Accept", "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .apply { headers.forEach { (key, value) -> header(key, value) } }
            .build()
        return try {
            bounded(client, timeoutSeconds).newCall(request).execute().use { response ->
                val body = response.body
                val text = if (body == null) {
                    null
                } else {
                    val source = body.source()
                    source.request(maxBytes)
                    val buffer = source.buffer
                    buffer.clone().readUtf8(minOf(buffer.size, maxBytes))
                }
                Response(response.code, response.request.url.toString(), text)
            }
        } catch (_: Exception) {
            null
        }
    }

    /** HEAD-style existence check; only a 2xx counts as "this track exists". */
    fun exists(client: OkHttpClient, url: String, headers: Map<String, String> = emptyMap()): Boolean =
        try {
            val request = Request.Builder()
                .url(url)
                .head()
                .header("User-Agent", DESKTOP_UA)
                .apply { headers.forEach { (key, value) -> header(key, value) } }
                .build()
            bounded(client, PROBE_TIMEOUT_SECONDS).newCall(request).execute().use { it.isSuccessful }
        } catch (_: Exception) {
            false
        }

    /** A site that hangs must not hang the whole resolve: cap each request, share the pool. */
    private fun bounded(client: OkHttpClient, timeoutSeconds: Int): OkHttpClient =
        client.newBuilder().callTimeout(timeoutSeconds.toLong(), TimeUnit.SECONDS).build()

    /** Undoes the `\/`, `\u0025` … escaping these sites put inside HTML-embedded JSON. */
    fun unescape(raw: String): String = raw
        .replace("\\/", "/")
        .replace("\\u0025", "%")
        .replace("\\u0026", "&")
        .replace("\\u003D", "=")
        .replace("&amp;", "&")

    private const val DEFAULT_MAX_BYTES = 6L * 1024 * 1024
    private const val DEFAULT_TIMEOUT_SECONDS = 10
    private const val PROBE_TIMEOUT_SECONDS = 6
}
