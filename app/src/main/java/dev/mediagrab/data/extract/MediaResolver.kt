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

        val html = fetchText(finalUrl)
            ?: return@withContext ResolveOutcome.Failed(
                if (probed.statusCode >= 400) "The site refused the request (${probed.statusCode})." else "Couldn't open that page.",
            )

        val page = extractor.extract(html, finalUrl)
        val ranked = enrich(page.candidates, finalUrl)
        if (ranked.isEmpty()) {
            return@withContext ResolveOutcome.Failed(
                "No downloadable media found on that page. It probably needs JavaScript or a login.",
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
     * HEAD-probes the top few candidates so the UI can show a real size, and expands any
     * master playlist that was scraped out of the page.
     */
    private suspend fun enrich(candidates: List<MediaCandidate>, pageUrl: String): List<MediaCandidate> {
        val ranked = ranker.rank(candidates).filter { ranker.isPresentable(it) }
        val expanded = mutableListOf<MediaCandidate>()
        var probesLeft = 3

        for (candidate in ranked.take(6)) {
            if (candidate.kind == MediaKind.STREAM) {
                val variants = runCatching { resolveVariantPlaylist(candidate.url) }.getOrNull()
                if (!variants.isNullOrEmpty()) {
                    expanded += variants
                    continue
                }
            }
            var enriched = candidate
            if (enriched.sizeBytes == null && probesLeft > 0) {
                probesLeft--
                val probeResult = probe.probe(candidate.url, mapOf("Referer" to pageUrl))
                if (probeResult.ok) {
                    val mime = MimeTypes.cleanOf(probeResult.contentType)
                    enriched = enriched.copy(
                        sizeBytes = probeResult.contentLength,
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

        return ranker.rank(expanded).filter { ranker.isPresentable(it) }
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
    private fun fetchText(url: String): String? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", OkHttpProbe.USER_AGENT)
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
    }
}
