package dev.mediagrab.data.extract.site

import dev.mediagrab.data.model.CandidateOrigin
import dev.mediagrab.data.model.MediaCandidate
import dev.mediagrab.data.model.MediaKind
import dev.mediagrab.util.JsonReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/**
 * Public Facebook videos and reels.
 *
 * The reel page ships `"browser_native_hd_url"` / `"browser_native_sd_url"` to a plain desktop
 * user agent, and the older `video/embed` page still exposes `"hd_src"` / `"sd_src"`. Both give
 * progressive H.264 MP4s, so these files have sound and need no merging.
 */
class FacebookResolver(private val client: OkHttpClient) : SiteResolver {

    override suspend fun resolve(url: String): SiteOutcome = withContext(Dispatchers.IO) {
        if (!isFacebook(url)) return@withContext SiteOutcome.NotHandled

        val id = videoId(url) ?: redirectedVideoId(url)
        if (id == null) {
            return@withContext SiteOutcome.Unavailable(
                "That Facebook link doesn't point at a video. Open the video itself, tap Share → " +
                    "Copy link, and paste that instead.",
            )
        }

        // Facebook serves different documents per user agent — and 400s some of them at random —
        // so try the shapes that have each produced a playable file at some point.
        var labelled = emptyList<Pair<String, String>>()
        var agentUsed = PAGE_AGENTS.first()
        for (agent in PAGE_AGENTS) {
            val html = SiteSupport.get(
                client = client,
                url = REEL_BASE + id,
                headers = mapOf("User-Agent" to agent),
                timeoutSeconds = REEL_TIMEOUT_SECONDS,
            )?.body ?: continue
            labelled = nativeUrls(html)
            if (labelled.isNotEmpty()) {
                agentUsed = agent
                break
            }
        }
        if (labelled.isEmpty()) {
            for (agent in PAGE_AGENTS) {
                val html = SiteSupport.get(
                    client = client,
                    url = "$EMBED_BASE?video_id=$id",
                    headers = mapOf("User-Agent" to agent),
                )?.body ?: continue
                labelled = embedUrls(html)
                if (labelled.isNotEmpty()) {
                    agentUsed = agent
                    break
                }
            }
        }

        if (labelled.isEmpty()) {
            return@withContext SiteOutcome.Unavailable(
                "Facebook didn't hand over a file for this video. It may be private, friends-only, " +
                    "deleted, or region-locked.",
            )
        }

        SiteOutcome.Found(
            candidates = labelled
                // A crawler-scaled lookaside link works but is the last resort; a direct CDN
                // file is what we actually want.
                .sortedBy { (_, mediaUrl) -> if (mediaUrl.contains(LOOKASIDE_HOST)) 1 else 0 }
                .map { (label, mediaUrl) ->
                    MediaCandidate(
                        url = mediaUrl,
                        kind = MediaKind.VIDEO,
                        mimeType = "video/mp4",
                        label = label,
                        origin = CandidateOrigin.SITE_API,
                        // Ask for the file exactly the way the document that named it was asked
                        // for: gated CDNs reject a mismatched agent.
                        headers = mapOf(
                            "User-Agent" to agentUsed,
                            "Referer" to "https://www.facebook.com/",
                        ),
                    )
                },
            title = "facebook_$id",
        )
    }

    private fun isFacebook(url: String): Boolean {
        val host = url.lowercase()
        return host.contains("facebook.com") || host.contains("fb.watch") || host.contains("fb.me")
    }

    /** Extracts the numeric video id from every link shape Facebook's share sheet produces. */
    internal fun videoId(url: String): String? = VIDEO_ID_PATTERNS.firstNotNullOfOrNull { pattern ->
        pattern.find(url)?.groupValues?.getOrNull(1)
    }

    /**
     * `/share/v/<shortId>` and `fb.watch` have to be redirected first. Facebook answers those
     * with a 400 to normal browser agents and with the canonical reel URL to a link crawler.
     */
    private fun redirectedVideoId(url: String): String? {
        for (headers in listOf(CRAWLER_HEADERS, emptyMap())) {
            val response = SiteSupport.get(client, url, headers) ?: continue
            videoId(response.finalUrl)?.let { return it }
            // Only trust the page's own canonical declaration — a body scan would happily pick
            // up a sidebar recommendation instead of the video that was shared.
            val body = response.body ?: continue
            val canonical = OG_URL.find(body)?.groupValues?.getOrNull(1)
                ?: LINK_CANONICAL.find(body)?.groupValues?.getOrNull(1)
            canonical?.let(::videoId)?.let { return it }
        }
        return null
    }

    /** `"browser_native_hd_url":"…"` / `"…sd_url…"` — the reel page, desktop user agent. */
    internal fun nativeUrls(html: String): List<Pair<String, String>> =
        listOf("HD" to NATIVE_HD, "SD" to NATIVE_SD).mapNotNull { (label, pattern) ->
            val raw = pattern.find(html)?.groupValues?.getOrNull(1) ?: return@mapNotNull null
            val url = runCatching { JsonReader.parse(raw) as? String }.getOrNull()
            url?.takeIf { it.startsWith("http") }?.let { label to SiteSupport.unescape(it) }
        }.distinctBy { it.second }

    /** `"hd_src":"…"` / `"sd_src":"…"` — the legacy embed page, crawler user agent. */
    internal fun embedUrls(html: String): List<Pair<String, String>> =
        listOf("HD" to EMBED_HD, "SD" to EMBED_SD).mapNotNull { (label, pattern) ->
            pattern.find(html)?.groupValues?.getOrNull(1)?.let { label to SiteSupport.unescape(it) }
        }.distinctBy { it.second }

    private companion object {
        const val REEL_BASE = "https://www.facebook.com/reel/"
        const val EMBED_BASE = "https://www.facebook.com/video/embed"

        const val LOOKASIDE_HOST = "lookaside.fbsbx.com"

        val CRAWLER_HEADERS = mapOf(
            "User-Agent" to "facebookexternalhit/1.1 (+http://www.facebook.com/externalhit_uatext.php)",
        )

        val PAGE_AGENTS = listOf(
            SiteSupport.DESKTOP_UA,
            CRAWLER_HEADERS.getValue("User-Agent"),
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/122.0 Mobile Safari/537.36",
        )

        const val REEL_TIMEOUT_SECONDS = 12

        val VIDEO_ID_PATTERNS = listOf(
            Regex("/reel/(\\d{6,})"),
            Regex("/reels/(\\d{6,})"),
            Regex("/videos/(?:[^/?#]+/)?(\\d{6,})"),
            Regex("[?&]v=(\\d{6,})"),
        )

        val NATIVE_HD = Regex("\"browser_native_hd_url\":(\".*?\")")
        val NATIVE_SD = Regex("\"browser_native_sd_url\":(\".*?\")")
        val EMBED_HD = Regex("\"hd_src\":\"(https:[^\"]+)\"")
        val EMBED_SD = Regex("\"sd_src\":\"(https:[^\"]+)\"")
        val OG_URL = Regex("<meta[^>]+property=\"og:url\"[^>]+content=\"([^\"]+)\"")
        val LINK_CANONICAL = Regex("<link[^>]+rel=\"canonical\"[^>]+href=\"([^\"]+)\"")
    }
}
