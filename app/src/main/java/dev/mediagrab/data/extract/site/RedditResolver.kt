package dev.mediagrab.data.extract.site

import dev.mediagrab.data.model.CandidateOrigin
import dev.mediagrab.data.model.MediaCandidate
import dev.mediagrab.data.model.MediaKind
import dev.mediagrab.util.JsonReader
import dev.mediagrab.util.arrayAt
import dev.mediagrab.util.asObject
import dev.mediagrab.util.objectAt
import dev.mediagrab.util.stringAt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/**
 * Reddit video posts.
 *
 * Reddit keeps video and audio as two DASH streams, so the video file alone is silent; the
 * companion `…_audio.mp4` (or older `…_AUDIO_128.mp4`) track is attached to the candidate and
 * muxed locally after both arrive. Anonymous access is IP-sensitive: from a residential phone
 * the `.json` listing usually answers, from a datacenter it does not.
 */
class RedditResolver(private val client: OkHttpClient) : SiteResolver {

    override suspend fun resolve(url: String): SiteOutcome = withContext(Dispatchers.IO) {
        if (!isReddit(url)) return@withContext SiteOutcome.NotHandled

        val id = postId(url) ?: redirectedPostId(url)
        if (id == null) {
            return@withContext SiteOutcome.Unavailable(
                "Couldn't find a post in that Reddit link. Open the post, tap Share → Copy link, " +
                    "and paste that instead.",
            )
        }

        val response = SiteSupport.get(
            client = client,
            url = "$COMMENTS_API/$id.json?raw_json=1",
            headers = JSON_HEADERS,
            timeoutSeconds = JSON_TIMEOUT_SECONDS,
        ) ?: return@withContext SiteOutcome.Unavailable(NEEDS_SESSION)
        if (response.status == 401 || response.status == 403) {
            return@withContext SiteOutcome.Unavailable(NEEDS_SESSION)
        }

        val video = response.body?.let(::videoUrlFrom)
            ?: return@withContext SiteOutcome.Unavailable(NO_VIDEO)
        val audio = audioUrlFor(video)

        SiteOutcome.Found(
            candidates = listOf(
                MediaCandidate(
                    url = video,
                    kind = MediaKind.VIDEO,
                    mimeType = "video/mp4",
                    label = if (audio != null) "Reddit video" else "Reddit video (no audio track)",
                    origin = CandidateOrigin.SITE_API,
                    headers = DOWNLOAD_HEADERS,
                    audioUrl = audio,
                ),
            ),
            title = "reddit_$id",
        )
    }

    private fun isReddit(url: String): Boolean = url.lowercase().contains("reddit")

    /** `/comments/<id>` or `/r/<sub>/comments/<id>` — also matches `/s/<shareId>` after a redirect. */
    internal fun postId(url: String): String? =
        Regex("/comments/([A-Za-z0-9]{4,})").find(url)?.groupValues?.getOrNull(1)

    private fun redirectedPostId(url: String): String? =
        SiteSupport.get(client, url, JSON_HEADERS, timeoutSeconds = JSON_TIMEOUT_SECONDS)
            ?.finalUrl
            ?.let(::postId)

    /** Reads `secure_media.reddit_video.fallback_url` (and the crosspost variant) out of the listing. */
    internal fun videoUrlFrom(json: String): String? {
        val listing = runCatching { JsonReader.parse(json) }.getOrNull() as? List<Any?> ?: return null
        val post = listing.firstOrNull().asObject()
            ?.objectAt("data")
            ?.arrayAt("children")
            ?.firstOrNull()
            .asObject()
            ?.objectAt("data")
            ?: return null

        val candidates = listOf(
            post,
            post.arrayAt("crosspost_parent_list")?.firstOrNull().asObject(),
        )
        for (candidate in candidates) {
            val redditVideo = candidate?.objectAt("secure_media")?.objectAt("reddit_video")
                ?: candidate?.objectAt("media")?.objectAt("reddit_video")
                ?: continue
            val fallback = redditVideo.stringAt("fallback_url") ?: continue
            return fallback.substringBefore('?')
        }
        return null
    }

    /** `…/DASH_720.mp4` → `…/DASH_audio.mp4`, else the older `…/DASH_AUDIO_128.mp4`. */
    internal fun audioUrlFor(videoUrl: String): String? {
        val stem = videoUrl.substringBeforeLast('_', videoUrl.substringBeforeLast('.'))
        val camelCase = "${stem}_audio.mp4"
        if (SiteSupport.exists(client, camelCase, DOWNLOAD_HEADERS)) return camelCase
        val legacy = "${stem}_AUDIO_128.mp4"
        if (SiteSupport.exists(client, legacy, DOWNLOAD_HEADERS)) return legacy
        return null
    }

    private companion object {
        const val COMMENTS_API = "https://www.reddit.com/comments"
        const val JSON_TIMEOUT_SECONDS = 6

        val JSON_HEADERS = mapOf(
            "User-Agent" to SiteSupport.DESKTOP_UA,
            "Accept" to "application/json",
        )

        val DOWNLOAD_HEADERS = mapOf(
            "User-Agent" to SiteSupport.DESKTOP_UA,
            "Referer" to "https://www.reddit.com/",
        )

        const val NEEDS_SESSION =
            "Reddit only serves this post to a signed-in session. Paste a cookies.txt in " +
                "Settings → Site logins, or copy a direct v.redd.it link from the post."

        const val NO_VIDEO =
            "That Reddit post has no video file — it looks like a text, image or link post."
    }
}
