package dev.mediagrab.data.extract

import dev.mediagrab.data.extract.site.FacebookResolver
import dev.mediagrab.data.extract.site.InstagramResolver
import dev.mediagrab.data.extract.site.RedditResolver
import dev.mediagrab.data.extract.site.SiteOutcome
import dev.mediagrab.data.extract.site.SiteResolver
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
import java.util.concurrent.TimeUnit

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
    private val sites: List<SiteResolver> = listOf(
        FacebookResolver(client),
        RedditResolver(client),
        InstagramResolver(client),
    ),
) {

    /** Short-timeout client for the speculative UA-ladder fetches (a dead site must not stall). */
    private val fallbackClient: OkHttpClient by lazy {
        client.newBuilder().callTimeout(FALLBACK_TIMEOUT_SECONDS, TimeUnit.SECONDS).build()
    }

    suspend fun resolve(rawInput: String): ResolveOutcome = withContext(Dispatchers.IO) {
        val normalized = UrlUtils.normalize(rawInput)
            ?: return@withContext ResolveOutcome.Failed("That doesn't look like a web link.")

        // Site-specific extractors run first: a reel page or an API listing knows things that
        // generic tag scraping cannot, and they can name the exact reason a link is unreadable.
        for (site in sites) {
            when (val outcome = runCatching { site.resolve(normalized) }.getOrElse { SiteOutcome.NotHandled }) {
                is SiteOutcome.NotHandled -> Unit

                is SiteOutcome.Unavailable -> return@withContext ResolveOutcome.Failed(outcome.message)

                is SiteOutcome.Found -> return@withContext ResolveOutcome.Found(
                    MediaResolution(
                        sourceUrl = normalized,
                        finalUrl = normalized,
                        pageTitle = outcome.title,
                        thumbnailUrl = outcome.thumbnailUrl,
                        direct = false,
                        candidates = ranker.rank(outcome.candidates),
                    ),
                )
            }
        }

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
        val host = UrlUtils.hostOf(finalUrl).orEmpty()
        val wrapperSite = ResolveFailure.isWrapperSite(host)

        // On a site that wraps its player, "images only" means thumbnails: don't spend four
        // HEAD probes on them before refusing.
        val thumbnailsOnly = page.candidates.all { it.kind == MediaKind.IMAGE }
        var ranked = if (wrapperSite && thumbnailsOnly) emptyList() else enrich(page.candidates, finalUrl)

        if (ranked.isEmpty() && page.candidates.isEmpty()) {
            // UA ladder: some sites only publish media tags to desktop clients, or to link-unfurl
            // crawlers (facebookexternalhit / Twitterbot), which is how chat previews get built.
            // Only worth it when the page showed us *nothing* — if it already gave thumbnails, a
            // second user agent will not suddenly hand over the stream.
            var embedDetected = page.embedPlayerDetected
            for (userAgent in FALLBACK_AGENTS) {
                val alternative = fetchText(finalUrl, userAgent, fallbackClient) ?: continue
                if (alternative == html) continue
                val alternativePage = extractor.extract(alternative, finalUrl)
                embedDetected = embedDetected || alternativePage.embedPlayerDetected
                val alternativeRanked = enrich(alternativePage.candidates, finalUrl)
                if (alternativeRanked.isNotEmpty()) {
                    page = alternativePage.copy(embedPlayerDetected = embedDetected)
                    ranked = alternativeRanked
                    break
                }
            }
            if (ranked.isEmpty()) page = page.copy(embedPlayerDetected = embedDetected)
        }

        // Never hand over a poster/thumbnail as "the media": either the page embeds a player, or
        // it is a site known to wrap one (YouTube, Instagram, Reddit, …).
        if (ranked.isEmpty() ||
            (ranked.none { it.kind != MediaKind.IMAGE } && (page.embedPlayerDetected || wrapperSite))
        ) {
            return@withContext ResolveOutcome.Failed(
                failureMessage(
                    url = finalUrl,
                    embedPlayer = page.embedPlayerDetected || wrapperSite,
                    blocked = ranked.isEmpty() && probed.statusCode >= 400,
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
                if (mime != null && MimeTypes.isImage(mime) && candidate.kind != MediaKind.IMAGE) {
                    // A "video" URL answering with an image is a hotlink placeholder
                    // (premium-only originals on tube sites behave exactly like this).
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
    ): String = ResolveFailure.message(
        url = url,
        embedPlayer = embedPlayer,
        blocked = blocked,
        statusCode = statusCode,
    )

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
    private fun fetchText(
        url: String,
        userAgent: String = MOBILE_UA,
        httpClient: OkHttpClient = client,
    ): String? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .build()
        return try {
            httpClient.newCall(request).execute().use { response ->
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
        private const val FALLBACK_TIMEOUT_SECONDS = 8L

        private val MOBILE_UA = OkHttpProbe.USER_AGENT

        /**
         * Tried in order when the mobile page yields nothing. Desktop first (most sites), then a
         * link-unfurl crawler — Meta and Twitter serve og: media tags to those because that is
         * exactly how chat/link previews are built.
         */
        private val FALLBACK_AGENTS = listOf(
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36",
            "facebookexternalhit/1.1 (+http://www.facebook.com/externalhit_uatext.php)",
        )
    }
}
