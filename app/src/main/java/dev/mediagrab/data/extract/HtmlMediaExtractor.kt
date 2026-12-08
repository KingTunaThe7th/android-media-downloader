package dev.mediagrab.data.extract

import dev.mediagrab.data.model.CandidateOrigin
import dev.mediagrab.data.model.MediaCandidate
import dev.mediagrab.data.model.MediaKind
import dev.mediagrab.data.model.kindFromMime
import dev.mediagrab.util.MimeTypes
import dev.mediagrab.util.UrlUtils
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

data class PageExtraction(
    val title: String?,
    val thumbnailUrl: String?,
    val candidates: List<MediaCandidate>,
    /**
     * True when the page declares an embedded *player* (og:video:type=text/html, twitter:player)
     * instead of a media file. Sites like YouTube publish their iframe URL in og:video, so the
     * URL is a web page and must never be offered as a download.
     */
    val embedPlayerDetected: Boolean = false,
)

/**
 * Pulls every plausible media URL out of an HTML page: OpenGraph/Twitter tags, <video>/<source>,
 * JSON-LD blobs, plain anchors and inline scripts. String-in/list-out so it unit-tests without
 * Android or network.
 */
class HtmlMediaExtractor {

    private val absoluteUrlRegex = Regex(
        """(?:https?:)?//[^\s"'<>()\\]+?\.(?:mp4|m4v|mov|webm|mkv|mp3|m4a|aac|ogg|opus|wav|flac|m3u8|mpd)(?:\?[^\s"'<>()\\]*)?""",
        RegexOption.IGNORE_CASE,
    )
    private val relativeUrlRegex = Regex(
        """"(/[^\s"'<>]+?\.(?:mp4|m4v|mov|webm|mkv|mp3|m4a|aac|ogg|opus|wav|flac|m3u8|mpd))(?:\?[^\s"'<>]*)?""",
        RegexOption.IGNORE_CASE,
    )
    private val jsonContentUrlRegex = Regex(
        """"contentUrl"\s*:\s*"([^"]+)"""",
        RegexOption.IGNORE_CASE,
    )

    fun extract(html: String, pageUrl: String): PageExtraction {
        val doc: Document = Jsoup.parse(html, pageUrl)
        val found = LinkedHashMap<String, MediaCandidate>()

        fun add(
            rawUrl: String?,
            origin: CandidateOrigin,
            kindHint: MediaKind? = null,
            mimeHint: String? = null,
            label: String? = null,
            width: Int? = null,
            height: Int? = null,
        ) {
            val absolute = UrlUtils.resolveRelative(pageUrl, rawUrl) ?: return
            if (!UrlUtils.isHttp(absolute)) return
            val extension = UrlUtils.pathExtension(absolute)
            val mime = mimeHint ?: MimeTypes.fromExtension(extension)
            val kind = kindHint ?: kindFromMime(mime, extension)
            if (kind == MediaKind.UNKNOWN || kind == MediaKind.DOCUMENT) return
            val key = UrlUtils.withoutQuery(absolute)
            if (found.containsKey(key)) return
            found[key] = MediaCandidate(
                url = absolute,
                kind = kind,
                mimeType = mime,
                label = label,
                width = width,
                height = height,
                origin = origin,
            )
        }

        fun content(selector: String): String? =
            doc.selectFirst(selector)?.attr("content")?.trim()?.takeIf { it.isNotBlank() }

        val ogWidth = content("meta[property=og:video:width]")?.toIntOrNull()
        val ogHeight = content("meta[property=og:video:height]")?.toIntOrNull()

        // --- OpenGraph / Twitter cards ------------------------------------------------
        // og:video:type tells us whether og:video points at a file or at an embed page
        // (YouTube/Instagram publish their iframe URL there with type=text/html).
        val ogVideoType = MimeTypes.cleanOf(content("meta[property=og:video:type]"))
        val ogAudioType = MimeTypes.cleanOf(content("meta[property=og:audio:type]"))
        val declaresPlayer = ogVideoType?.contains("html") == true ||
            content("meta[name=twitter:player]") != null
        val ogVideoIsFile = ogVideoType == null || !ogVideoType.contains("html")

        if (ogVideoIsFile) {
            add(content("meta[property=og:video:secure_url]"), CandidateOrigin.OG_VIDEO, MediaKind.VIDEO, ogVideoType, null, ogWidth, ogHeight)
            add(content("meta[property=og:video:url]"), CandidateOrigin.OG_VIDEO, MediaKind.VIDEO, ogVideoType, null, ogWidth, ogHeight)
            add(content("meta[property=og:video]"), CandidateOrigin.OG_VIDEO, MediaKind.VIDEO, ogVideoType, null, ogWidth, ogHeight)
        }
        add(content("meta[property=og:audio:secure_url]"), CandidateOrigin.OG_VIDEO, MediaKind.AUDIO, ogAudioType)
        add(content("meta[property=og:audio]"), CandidateOrigin.OG_VIDEO, MediaKind.AUDIO, ogAudioType)
        add(content("meta[name=twitter:player:stream]"), CandidateOrigin.OG_VIDEO, MediaKind.VIDEO)
        add(content("meta[property=og:image:secure_url]"), CandidateOrigin.IMAGE_TAG, MediaKind.IMAGE)
        add(content("meta[property=og:image]"), CandidateOrigin.IMAGE_TAG, MediaKind.IMAGE)
        add(content("meta[name=twitter:image]"), CandidateOrigin.IMAGE_TAG, MediaKind.IMAGE)

        // --- Real media elements -------------------------------------------------------
        for (element in doc.select("video[src], video source[src], audio[src], audio source[src]")) {
            val isAudio = element.tagName() == "audio"
            add(
                rawUrl = element.attr("src"),
                origin = if (isAudio) CandidateOrigin.AUDIO_TAG else CandidateOrigin.VIDEO_TAG,
                kindHint = if (isAudio) MediaKind.AUDIO else MediaKind.VIDEO,
                mimeHint = element.attr("type").takeIf { it.contains('/') },
                width = element.attr("width").toIntOrNull(),
                height = element.attr("height").toIntOrNull(),
            )
        }

        for (element in doc.select("link[rel=preload][href]")) {
            val asAttr = element.attr("as")
            if (asAttr != "video" && asAttr != "audio") continue
            add(element.attr("href"), CandidateOrigin.VIDEO_TAG, if (asAttr == "audio") MediaKind.AUDIO else MediaKind.VIDEO)
        }

        for (element in doc.select("img[src], img[data-src]")) {
            add(
                rawUrl = element.attr("data-src").ifBlank { element.attr("src") },
                origin = CandidateOrigin.IMAGE_TAG,
                kindHint = MediaKind.IMAGE,
                width = element.attr("width").toIntOrNull(),
                height = element.attr("height").toIntOrNull(),
            )
        }

        // --- Anchors that point straight at a file -------------------------------------
        for (anchor in doc.select("a[href]")) {
            val href = anchor.attr("href")
            if (!UrlUtils.looksLikeMedia(href)) continue
            add(href, CandidateOrigin.ANCHOR, label = anchor.text().takeIf { it.isNotBlank() })
        }

        // --- JSON-LD + inline scripts ----------------------------------------------------
        for (script in doc.select("script")) {
            val body = script.data().ifBlank { script.html() }
            if (body.isBlank()) continue
            if (script.attr("type").contains("json")) {
                for (match in jsonContentUrlRegex.findAll(body)) {
                    add(match.groupValues[1], CandidateOrigin.JSON_LD)
                }
            }
            for (match in absoluteUrlRegex.findAll(body)) {
                val raw = match.value
                add(if (raw.startsWith("//")) "https:$raw" else raw, CandidateOrigin.SCRIPT_SCAN)
            }
            for (match in relativeUrlRegex.findAll(body)) {
                add(match.groupValues[1], CandidateOrigin.SCRIPT_SCAN)
            }
        }

        // --- Anything left in inline styles / data attributes -----------------------------
        for (match in absoluteUrlRegex.findAll(doc.html())) {
            val raw = match.value
            add(if (raw.startsWith("//")) "https:$raw" else raw, CandidateOrigin.SCRIPT_SCAN)
        }

        val title = content("meta[property=og:title]")
            ?: content("meta[name=twitter:title]")
            ?: doc.title().takeIf { it.isNotBlank() }
        val thumbnail = content("meta[property=og:image:secure_url]")
            ?: content("meta[property=og:image]")
            ?: content("meta[name=twitter:image]")

        return PageExtraction(
            title = title?.trim()?.takeIf { it.isNotBlank() },
            thumbnailUrl = thumbnail,
            candidates = found.values.toList(),
            embedPlayerDetected = declaresPlayer,
        )
    }
}
