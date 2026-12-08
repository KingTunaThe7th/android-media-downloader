package dev.mediagrab.data.extract.site

import dev.mediagrab.data.model.CandidateOrigin
import dev.mediagrab.data.model.MediaCandidate
import dev.mediagrab.data.model.MediaKind
import dev.mediagrab.util.JsonReader
import dev.mediagrab.util.arrayAt
import dev.mediagrab.util.asObject
import dev.mediagrab.util.numberAt
import dev.mediagrab.util.objectAt
import dev.mediagrab.util.stringAt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.net.URLEncoder

/**
 * Instagram posts and reels.
 *
 * Two anonymous steps work — oEmbed hands back a `media_id` — but the media itself is 401
 * `require_login` unless the request carries a signed-in session. Paste a cookies.txt in
 * Settings → Site logins and the shared cookie jar supplies `sessionid`/`csrftoken`.
 */
class InstagramResolver(private val client: OkHttpClient) : SiteResolver {

    override suspend fun resolve(url: String): SiteOutcome = withContext(Dispatchers.IO) {
        if (!isInstagram(url)) return@withContext SiteOutcome.NotHandled

        val code = shortcode(url) ?: redirectedShortcode(url)
        if (code == null) {
            return@withContext SiteOutcome.Unavailable(
                "Couldn't find a post in that Instagram link. Open the reel, tap ⋯ → Copy link, " +
                    "and paste that instead.",
            )
        }

        val oembedUrl = "$OEMBED_API?url=" + URLEncoder.encode("https://www.instagram.com/p/$code/", "UTF-8")
        val oembed = SiteSupport.get(client, oembedUrl, MOBILE_HEADERS)
        val mediaId = oembed?.body?.let(::mediaIdFrom)
            ?: return@withContext SiteOutcome.Unavailable(NOT_FOUND)

        val info = SiteSupport.get(client, "$MEDIA_API$mediaId/info/", MEDIA_HEADERS)
        if (info == null || info.status == 401 || info.status == 403 ||
            info.body?.contains("require_login") == true
        ) {
            return@withContext SiteOutcome.Unavailable(NEEDS_SESSION)
        }

        val candidate = info.body?.let(::candidateFrom)
            ?: return@withContext SiteOutcome.Unavailable(NEEDS_SESSION)

        SiteOutcome.Found(candidates = listOf(candidate), title = "instagram_$code")
    }

    private fun isInstagram(url: String): Boolean = url.lowercase().contains("instagram.com")

    internal fun shortcode(url: String): String? =
        Regex("/(?:reel|reels|p|tv)/([A-Za-z0-9_-]{5,})").find(url)?.groupValues?.getOrNull(1)

    private fun redirectedShortcode(url: String): String? =
        SiteSupport.get(client, url)?.finalUrl?.let(::shortcode)

    internal fun mediaIdFrom(oembedJson: String): String? =
        JsonReader.objectOf(oembedJson)?.stringAt("media_id")

    /** Highest-area video rendition, else the first image candidate. */
    internal fun candidateFrom(infoJson: String): MediaCandidate? {
        val item = JsonReader.objectOf(infoJson)
            ?.arrayAt("items")
            ?.firstOrNull()
            .asObject()
            ?: return null

        val best = item.arrayAt("video_versions")
            .orEmpty()
            .mapNotNull { it.asObject() }
            .maxByOrNull { (it.numberAt("width") ?: 0.0) * (it.numberAt("height") ?: 0.0) }
        val videoUrl = best?.stringAt("url")
        if (best != null && videoUrl != null) {
            val width = best.numberAt("width")?.toInt()
            val height = best.numberAt("height")?.toInt()
            return MediaCandidate(
                url = videoUrl,
                kind = MediaKind.VIDEO,
                mimeType = "video/mp4",
                label = if (width != null && height != null) "${width}x$height" else "Instagram video",
                width = width,
                height = height,
                origin = CandidateOrigin.SITE_API,
                headers = DOWNLOAD_HEADERS,
            )
        }

        val imageUrl = item.objectAt("image_versions2")
            ?.arrayAt("candidates")
            ?.firstOrNull()
            .asObject()
            ?.stringAt("url")
            ?: return null
        return MediaCandidate(
            url = imageUrl,
            kind = MediaKind.IMAGE,
            mimeType = "image/jpeg",
            label = "Instagram photo",
            origin = CandidateOrigin.SITE_API,
            headers = DOWNLOAD_HEADERS,
        )
    }

    private companion object {
        const val OEMBED_API = "https://i.instagram.com/api/v1/oembed/"
        const val MEDIA_API = "https://i.instagram.com/api/v1/media/"

        const val APP_ID = "936619743392459"

        const val IG_MOBILE_UA =
            "Instagram 275.0.0.27.98 Android (33/13; 280dpi; 720x1423; Xiaomi; Redmi 7; onclite; " +
                "qcom; en_US; 458229237)"

        val MOBILE_HEADERS = mapOf(
            "User-Agent" to IG_MOBILE_UA,
            "x-ig-app-id" to APP_ID,
            "accept-language" to "en-US",
        )

        val MEDIA_HEADERS = MOBILE_HEADERS + mapOf(
            "x-ig-www-claim" to "0",
            "x-fb-http-engine" to "Liger",
            "x-fb-client-ip" to "True",
            "x-fb-server-cluster" to "True",
        )

        val DOWNLOAD_HEADERS = mapOf(
            "User-Agent" to IG_MOBILE_UA,
            "Referer" to "https://www.instagram.com/",
        )

        const val NEEDS_SESSION =
            "Instagram only serves this post to a signed-in session. Paste a cookies.txt " +
                "(with sessionid) in Settings → Site logins, then try again."

        const val NOT_FOUND =
            "Instagram didn't recognise that post — it may be deleted, or the link is a profile " +
                "rather than a post."
    }
}
