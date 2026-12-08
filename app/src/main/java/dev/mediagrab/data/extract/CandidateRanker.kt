package dev.mediagrab.data.extract

import dev.mediagrab.data.model.CandidateOrigin
import dev.mediagrab.data.model.MediaCandidate
import dev.mediagrab.data.model.MediaKind
import dev.mediagrab.util.MimeTypes
import dev.mediagrab.util.UrlUtils

/**
 * Scores and orders candidates so the app can present "the one you probably want" first:
 * a real video with a resolution beats an OpenGraph thumbnail, which beats a random
 * URL scraped out of JavaScript.
 */
class CandidateRanker {

    private val junkTokens = listOf(
        "sprite", "/icon", "favicon", "logo", "avatar", "emoji", "pixel.gif", "spacer",
        "blank.gif", "1x1", "tracking", "badge", "button_",
        // Preview/teaser clips are short watermarked excerpts, never the real download.
        "preview", "/screenshots/", "screenshot", "/thumbs/", "trailer",
    )

    fun rank(candidates: List<MediaCandidate>): List<MediaCandidate> =
        candidates
            .asSequence()
            .filter { UsabilityFilter.isUsable(it) }
            .map { it.copy(score = score(it)) }
            .sortedWith(compareByDescending<MediaCandidate> { it.score }.thenBy { it.url.length })
            .toList()

    fun best(candidates: List<MediaCandidate>): MediaCandidate? = rank(candidates).firstOrNull()

    fun score(candidate: MediaCandidate): Int {
        var score = when (candidate.kind) {
            MediaKind.VIDEO -> 100
            MediaKind.STREAM -> 90
            MediaKind.AUDIO -> 70
            MediaKind.IMAGE -> 35
            MediaKind.DOCUMENT -> 5
            MediaKind.UNKNOWN -> 1
        }

        score += when (candidate.origin) {
            CandidateOrigin.DIRECT_PROBE -> 40
            // A site extractor parsed the provider's own metadata; trust it most.
            CandidateOrigin.SITE_API -> 36
            CandidateOrigin.OG_VIDEO -> 30
            CandidateOrigin.VIDEO_TAG -> 30
            CandidateOrigin.JSON_LD -> 18
            CandidateOrigin.HLS_VARIANT -> 20
            CandidateOrigin.HLS_MEDIA -> 15
            CandidateOrigin.AUDIO_TAG -> 14
            CandidateOrigin.ANCHOR -> 10
            CandidateOrigin.IMAGE_TAG -> 6
            CandidateOrigin.SCRIPT_SCAN -> 4
        }

        val w = candidate.width ?: 0
        val h = candidate.height ?: 0
        if (w > 0 && h > 0) {
            score += ((w.toLong() * h) / 40_000L).toInt().coerceIn(0, 45)
            if (w < 200 || h < 120) score -= 40
        }

        candidate.sizeBytes?.let { size ->
            score += when {
                size > 20L * 1024 * 1024 -> 12
                size > 2L * 1024 * 1024 -> 8
                size > 200L * 1024 -> 4
                size < 20L * 1024 -> -25
                else -> 0
            }
        }

        val lowerUrl = candidate.url.lowercase()
        if (junkTokens.any { lowerUrl.contains(it) }) score -= 55
        if (candidate.kind == MediaKind.IMAGE && (w in 1..150 || h in 1..150)) score -= 30
        if (candidate.url.endsWith(".ts")) score -= 60

        return score
    }

    /** Candidates below this score are hidden from the picker entirely. */
    fun isPresentable(candidate: MediaCandidate): Boolean =
        UsabilityFilter.isUsable(candidate) && score(candidate) > 0
}

/** Shared "is this even worth showing?" rules. */
object UsabilityFilter {

    private val blockedHostFragments = listOf(
        "doubleclick.net", "googletagmanager.com", "google-analytics.com",
        "scorecardresearch.com", "adservice", "adnxs.com", "facebook.com/tr",
    )

    fun isUsable(candidate: MediaCandidate): Boolean {
        if (!UrlUtils.isHttp(candidate.url)) return false
        // A server-declared page/JSON payload is never a download, however it was discovered.
        if (MimeTypes.isNonMedia(candidate.mimeType)) return false
        if (!MimeTypes.isMediaExtension(UrlUtils.pathExtension(candidate.url)) &&
            !MimeTypes.isMediaExtension(candidate.mimeType) &&
            candidate.kind == MediaKind.UNKNOWN
        ) {
            return false
        }
        val lower = candidate.url.lowercase()
        if (blockedHostFragments.any { lower.contains(it) }) return false
        if (lower.endsWith(".ts")) return false
        return true
    }
}
