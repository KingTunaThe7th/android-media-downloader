package dev.mediagrab.data.extract

import dev.mediagrab.data.model.CandidateOrigin
import dev.mediagrab.data.model.MediaCandidate
import dev.mediagrab.data.model.MediaKind
import dev.mediagrab.data.model.MediaResolution
import dev.mediagrab.data.model.ResolveOutcome
import dev.mediagrab.data.model.kindFromMime
import dev.mediagrab.util.MimeTypes
import dev.mediagrab.util.UrlUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Turns a pasted link into a list of download candidates.
 *
 * Order of operations: HEAD probe → direct file? → HLS playlist? → otherwise scrape the page
 * and rank whatever media tags/scripts revealed.
 */
class MediaResolver(
    private val client: OkHttpClient = OkHttpProbe.defaultClient(),
    private val probe: HttpProbe = OkHttpProbe(client),
    private val extractor: HtmlMediaExtractor = HtmlMediaExtractor(),
    private val ranker: CandidateRanker = CandidateRanker(),
) {

    suspend fun resolve(rawInput: String): ResolveOutcome = withContext(Dispatchers.IO) {
        val normalized = UrlUtils.normalize(rawInput)
            ?: return@withContext ResolveOutcome.Failed("That doesn't look like a web link.")

        val probed = probe.probe(normalized)
        val finalUrl = probed.finalUrl.ifBlank { normalized }
        val contentType = MimeTypes.cleanOf(probed.contentType)
        val extension = UrlUtils.pathExtension(finalUrl)

        if (probed.statusCode == 404 || probed.statusCode == 410) {
            return@withContext ResolveOutcome.Failed("The server says this link is gone (${probed.statusCode}).")
        }

        if (isStreamLink(contentType, extension)) {
            return@withContext resolvePlaylist(normalized, finalUrl, contentType)
        }

        if (isDirectMedia(contentType, extension)) {
            val kind = kindFromMime(contentType, extension)
            val candidate = MediaCandidate(
                url = finalUrl,
                kind = kind,
                mimeType = contentType,
                label = UrlUtils.fileName(finalUrl),
                sizeBytes = probed.contentLength,
                origin = CandidateOrigin.DIRECT_PROBE,
            )
            return@withContext ResolveOutcome.Found(
                MediaResolution(
                    sourceUrl = normalized,
                    finalUrl = finalUrl,
                    pageTitle = UrlUtils.fileName(finalUrl),
                    thumbnailUrl = finalUrl.takeIf { kind == MediaKind.IMAGE },
                    direct = true,
                    candidates = listOf(candidate),
                ),
            )
        }

        // A non-2xx probe is no longer fatal: some sites only answer GET, and the page fetch
        // below may still succeed (the probe fallback in OkHttpProbe helps here too).
        val html = fetchText(finalUrl, MOBILE_UA)
        if (html == null) {
            return@withContext ResolveOutcome.Failed(
                failureMessage(
                    url = finalUrl,
                    embedPlayer = false,
                    blocked = probed.statusCode >= 400,
                    statusCode = probed.statusCode,
                ),
            )
        }

        var page = extractor.extract(html, finalUrl)
        var ranked = enrich(page.candidates, finalUrl)

        if (ranked.isEmpty()) {
            // Second chance: Instagram, Facebook and friends only expose OpenGraph tags to
            // desktop agents and answer a mobile UA with an empty shell.
            val desktopHtml = fetchText(finalUrl, DESKTOP_UA)
            if (desktopHtml != null && desktopHtml != html) {
                val desktopPage = extractor.extract(desktopHtml, finalUrl)
                val desktopRanked = enrich(desktopPage.candidates, finalUrl)
                if (desktopRanked.isNotEmpty()) {
                    page = desktopPage
                    ranked = desktopRanked
                } else {
                    page = page.copy(
                        embedPlayerDetected = page.embedPlayerDetected || desktopPage.embedPlayerDetected,
                    )
                }
            }
        }

        if (ranked.isEmpty()) {
            return@withContext ResolveOutcome.Failed(
                failureMessage(
                    url = finalUrl,
                    embedPlayer = page.embedPlayerDetected,
                    blocked = false,
                    statusCode = probed.statusCode,
                ),
            )
        }

        // A page that declares a player, where only images survived, means the real stream is
        // unreachable: don't dress the poster up as "the media" (this is the YouTube shape).
        if (page.embedPlayerDetected && ranked.none { it.kind != MediaKind.IMAGE }) {
            return@withContext ResolveOutcome.Failed(
                failureMessage(
                    url = finalUrl,
                    embedPlayer = true,
                    blocked = false,
                    statusCode = probed.statusCode,
                ),
            )
        }

        ResolveOutcome.Found(
            MediaResolution(
                sourceUrl = normalized,
                finalUrl = finalUrl,
                pageTitle = page.title?.trim()?.takeIf { it.isNotBlank() } ?: UrlUtils.fileName(finalUrl),
                thumbnailUrl = page.thumbnailUrl,
                direct = false,
                candidates = ranked,
            ),
        )
    }

    private suspend fun resolvePlaylist(sourceUrl: String, playlistUrl: String, contentType: String?): ResolveOutcome {
        val text = fetchText(playlistUrl)
            ?: return ResolveOutcome.Failed("Couldn't read that playlist.")
        val encrypted = M3u8Parser.isEncrypted(text)

        val candidates = if (M3u8Parser.isMasterPlaylist(text)) {
            M3u8Parser.parseMaster(text, playlistUrl).map { variant ->
                MediaCandidate(
                    url = variant.url,
                    kind = MediaKind.STREAM,
                    mimeType = "application/vnd.apple.mpegurl",
                    label = variant.label,
                    width = variant.width,
                    height = variant.height,
                    origin = CandidateOrigin.HLS_VARIANT,
                )
            }
        } else {
            listOf(
                MediaCandidate(
                    url = playlistUrl,
                    kind = MediaKind.STREAM,
                    mimeType = contentType ?: "application/vnd.apple.mpegurl",
                    label = if (encrypted) "HLS stream (encrypted)" else "HLS stream",
                    origin = CandidateOrigin.HLS_MEDIA,
                ),
            )
        }

        if (candidates.isEmpty()) return ResolveOutcome.Failed("That playlist has no playable entries.")

        return ResolveOutcome.Found(
            MediaResolution(
                sourceUrl = sourceUrl,
                finalUrl = playlistUrl,
                pageTitle = UrlUtils.fileName(playlistUrl) ?: "stream",
                thumbnailUrl = null,
                direct = true,
                candidates = ranker.rank(candidates),
            ),
        )
    }

    /** Expands a master playlist into variants, or describes a media playlist as one item. */
    suspend fun resolveVariantPlaylist(url: String): List<MediaCandidate> = withContext(Dispatchers.IO) {
        val text = fetchText(url) ?: return@withContext emptyList()
        if (!M3u8Parser.isMasterPlaylist(text)) {
            return@withContext listOf(
                MediaCandidate(
                    url = url,
                    kind = MediaKind.STREAM,
                    mimeType = "application/vnd.apple.mpegurl",
                    label = "HLS stream",
                    origin = CandidateOrigin.HLS_MEDIA,
                ),
            )
        }
        M3u8Parser.parseMaster(text, url).map { variant ->
            MediaCandidate(
                url = variant.url,
                kind = MediaKind.STREAM,
                mimeType = "application/vnd.apple.mpegurl",
                label = variant.label,
                width = variant.width,
                height = variant.height,
                origin = CandidateOrigin.HLS_VARIANT,
            )
        }
    }


    /**
     * HEAD-probes the top candidates so the UI can show a real size — and, more importantly,
     * throws away anything whose server says it is a web page rather than media (og:video
     * pointing at an embed URL is the classic case).
     */
    private suspend fun enrich(candidates: List<MediaCandidate>, pageUrl: String): List<MediaCandidate> {
        val ranked = ranker.rank(candidates)
            .filter { ranker.isPresentable(it) }
            .filterNot { MimeTypes.isNonMedia(it.mimeType) }
        val expanded = mutableListOf<MediaCandidate>()
        var probesLeft = 4

        for (candidate in ranked.take(6)) {
            if (candidate.kind == MediaKind.STREAM) {
                val variants = runCatching { resolveVariantPlaylist(candidate.url) }.getOrNull()
                if (!variants.isNullOrEmpty()) {
                    expanded += variants
                    continue
                }
            }

            var enriched = candidate
            val looksLikeFile = MimeTypes.isMediaExtension(UrlUtils.pathExtension(enriched.url))
            if (probesLeft > 0 && (enriched.sizeBytes == null || !looksLikeFile)) {
                probesLeft--
                val probeResult = probe.probe(candidate.url, mapOf("Referer" to pageUrl))
                val mime = MimeTypes.cleanOf(probeResult.contentType)
                if (mime != null && MimeTypes.isNonMedia(mime)) {
                    // The server answered with HTML/JSON: not a download, whatever the page said.
                    continue
                }
                if (probeResult.ok) {
                    enriched = enriched.copy(
                        sizeBytes = probeResult.contentLength ?: enriched.sizeBytes,
                        mimeType = enriched.mimeType ?: mime,
                        kind = if (enriched.kind == MediaKind.UNKNOWN) {
                            kindFromMime(mime, UrlUtils.pathExtension(enriched.url))
                        } else {
                            enriched.kind
                        },
                    )
                }
            }
            expanded += enriched
        }

        return ranker.rank(expanded)
            .filter { ranker.isPresentable(it) }
            .filterNot { MimeTypes.isNonMedia(it.mimeType) }
    }

    /** Host- and page-aware failure text: a broken download is worse than an honest sentence. */
    private fun failureMessage(
        url: String,
        embedPlayer: Boolean,
        blocked: Boolean,
        statusCode: Int,
    ): String {
        val host = UrlUtils.hostOf(url).orEmpty()
        return when {
            host.contains("youtube") || host == "youtu.be" || host.endsWith(".youtu.be") ->
                "YouTube hides its stream URLs behind a signature, so MediaGrab can't extract them. " +
                    "Use the bubble's Record button to capture the video instead."

            host.contains("instagram") || host.contains("facebook") || host.contains("tiktok") ||
                host.contains("twitter") || host == "x.com" ->
                "That site only serves media to a logged-in browser, so there's no file to fetch. " +
                    "Try a direct link, or use Record to capture what you see."

            embedPlayer ->
                "That page embeds a player instead of linking a media file. " +
                    "Paste a direct link (.mp4, .m3u8, .mp3) or use Record."

            blocked && statusCode > 0 -> "The site refused the request ($statusCode)."

            else -> "No downloadable media found on that page. It probably needs JavaScript or a login."
        }
    }

    private fun isDirectMedia(contentType: String?, extension: String?): Boolean {
        if (MimeTypes.isVideo(contentType) || MimeTypes.isAudio(contentType) || MimeTypes.isImage(contentType)) {
            return true
        }
        if (contentType != null && (contentType.contains("html") || contentType.contains("json"))) return false
        return MimeTypes.isMediaExtension(extension) && extension !in MimeTypes.PLAYLIST_EXTENSIONS
    }

    private fun isStreamLink(contentType: String?, extension: String?): Boolean =
        MimeTypes.isStream(contentType) || extension in MimeTypes.PLAYLIST_EXTENSIONS

    /** Reads at most [MAX_PAGE_BYTES] of the response body as UTF-8 text. */
    private fun fetchText(url: String, userAgent: String = MOBILE_UA): String? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body ?: return null
                val source = body.source()
                source.request(MAX_PAGE_BYTES)
                val buffer = source.buffer
                buffer.clone().readUtf8(minOf(buffer.size, MAX_PAGE_BYTES))
            }
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private const val MAX_PAGE_BYTES = 3L * 1024 * 1024

        private val MOBILE_UA = OkHttpProbe.USER_AGENT

        /** Several sites only publish OpenGraph media tags to desktop agents. */
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36"
    }
}
