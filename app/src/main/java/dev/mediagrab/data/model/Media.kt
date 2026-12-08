package dev.mediagrab.data.model

import dev.mediagrab.util.MimeTypes

/** What kind of payload a [MediaCandidate] points at. */
enum class MediaKind { VIDEO, AUDIO, IMAGE, STREAM, DOCUMENT, UNKNOWN }

/** Where a candidate was discovered — mostly useful for debugging and ranking. */
enum class CandidateOrigin {
    DIRECT_PROBE,
    OG_VIDEO,
    VIDEO_TAG,
    AUDIO_TAG,
    IMAGE_TAG,
    JSON_LD,
    ANCHOR,
    SCRIPT_SCAN,
    HLS_VARIANT,
    HLS_MEDIA,

    /** Found by a site-specific extractor (Facebook reels, Instagram, Reddit). */
    SITE_API,
}

/** One downloadable thing found behind a link. */
data class MediaCandidate(
    val url: String,
    val kind: MediaKind,
    val mimeType: String? = null,
    val label: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val sizeBytes: Long? = null,
    val durationMs: Long? = null,
    val origin: CandidateOrigin = CandidateOrigin.SCRIPT_SCAN,
    val score: Int = 0,
    /** Per-request headers the media host needs (User-Agent/Referer for gated CDNs). */
    val headers: Map<String, String> = emptyMap(),
    /** Separate audio track to mux into the video (Reddit-style DASH). */
    val audioUrl: String? = null,
) {
    val shortLabel: String
        get() = label?.takeIf { it.isNotBlank() }
            ?: when {
                width != null && height != null -> "${width}x$height"
                mimeType != null -> mimeType
                else -> kind.name.lowercase()
            }
}

/** Everything we learned about a link the user pasted. */
data class MediaResolution(
    val sourceUrl: String,
    val finalUrl: String,
    val pageTitle: String?,
    val thumbnailUrl: String?,
    val direct: Boolean,
    val candidates: List<MediaCandidate>,
) {
    val primary: MediaCandidate? get() = candidates.firstOrNull()
    val bestKind: MediaKind get() = primary?.kind ?: MediaKind.UNKNOWN
}

sealed interface ResolveOutcome {
    data class Found(val resolution: MediaResolution) : ResolveOutcome
    data class Failed(val message: String) : ResolveOutcome
}

fun kindFromMime(mimeType: String?, extension: String? = null): MediaKind {
    if (MimeTypes.isStream(mimeType)) return MediaKind.STREAM
    if (MimeTypes.isVideo(mimeType)) return MediaKind.VIDEO
    if (MimeTypes.isAudio(mimeType)) return MediaKind.AUDIO
    if (MimeTypes.isImage(mimeType)) return MediaKind.IMAGE
    if (extension != null) {
        val ext = extension.lowercase()
        return when {
            ext in MimeTypes.PLAYLIST_EXTENSIONS -> MediaKind.STREAM
            ext in MimeTypes.VIDEO_EXTENSIONS -> MediaKind.VIDEO
            ext in MimeTypes.AUDIO_EXTENSIONS -> MediaKind.AUDIO
            ext in MimeTypes.IMAGE_EXTENSIONS -> MediaKind.IMAGE
            ext.isNotBlank() -> MediaKind.DOCUMENT
            else -> MediaKind.UNKNOWN
        }
    }
    return MediaKind.UNKNOWN
}
