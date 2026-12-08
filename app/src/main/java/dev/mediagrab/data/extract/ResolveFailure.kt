package dev.mediagrab.data.extract

import dev.mediagrab.util.UrlUtils

/**
 * Turns "nothing to download" into something a human can act on. Kept as a pure object so the
 * wording for each kind of site is unit-tested rather than buried in the resolver.
 */
object ResolveFailure {

    fun message(
        url: String,
        embedPlayer: Boolean = false,
        blocked: Boolean = false,
        statusCode: Int = 0,
    ): String {
        val host = UrlUtils.hostOf(url).orEmpty()
        return when {
            isYouTube(host) ->
                "YouTube hides its stream URLs behind a signature, so MediaGrab can't extract them. " +
                    "Paste a direct .mp4/.webm link, or use Record to capture the video instead."

            host.contains("reddit") ->
                "Reddit didn't hand over a file for that post. It only serves video to a " +
                    "signed-in session — paste a cookies.txt in Settings → Site logins — or copy a " +
                    "direct v.redd.it link from the post."

            isLoginWalled(host) ->
                "That site only serves media to a signed-in browser, so there's no file to fetch. " +
                    "Paste a cookies.txt in Settings → Site logins, or try a direct link."

            embedPlayer ->
                "That page embeds a player instead of linking a media file. " +
                    "Paste a direct link (.mp4, .m3u8, .mp3) or use Record."

            blocked && statusCode > 0 -> "The site refused the request ($statusCode)."

            else -> "No downloadable media found on that page. It probably needs JavaScript or a login."
        }
    }

    fun isYouTube(host: String): Boolean =
        host.contains("youtube") || host == "youtu.be" || host.endsWith(".youtu.be")

    fun isLoginWalled(host: String): Boolean =
        host.contains("instagram") || host.contains("facebook") || host.contains("tiktok") ||
            host.contains("twitter") || host == "x.com"

    fun isReddit(host: String): Boolean = host.contains("reddit")

    /**
     * Sites that wrap their player instead of linking a file. If all we can find there is an
     * image, it is a poster/thumbnail — offering it as "the video" is worse than saying no.
     */
    fun isWrapperSite(host: String): Boolean =
        isYouTube(host) || isLoginWalled(host) || isReddit(host)
}
