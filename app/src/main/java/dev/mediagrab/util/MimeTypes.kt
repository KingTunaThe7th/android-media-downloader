package dev.mediagrab.util

/**
 * Small, dependency-free table of the media types MediaGrab can recognise.
 * Kept pure so it is unit-testable on the JVM.
 */
object MimeTypes {

    private val EXT_TO_MIME: Map<String, String> = mapOf(
        "mp4" to "video/mp4",
        "m4v" to "video/mp4",
        "mov" to "video/quicktime",
        "webm" to "video/webm",
        "mkv" to "video/x-matroska",
        "avi" to "video/x-msvideo",
        "3gp" to "video/3gpp",
        "ts" to "video/mp2t",
        "flv" to "video/x-flv",
        "mp3" to "audio/mpeg",
        "m4a" to "audio/mp4",
        "aac" to "audio/aac",
        "ogg" to "audio/ogg",
        "oga" to "audio/ogg",
        "opus" to "audio/opus",
        "wav" to "audio/wav",
        "flac" to "audio/flac",
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "png" to "image/png",
        "webp" to "image/webp",
        "gif" to "image/gif",
        "bmp" to "image/bmp",
        "m3u8" to "application/vnd.apple.mpegurl",
        "mpd" to "application/dash+xml",
        "pdf" to "application/pdf",
        "zip" to "application/zip",
        "srt" to "application/x-subrip",
        "vtt" to "text/vtt",
    )

    private val MIME_TO_EXT: Map<String, String> = mapOf(
        "video/mp4" to "mp4",
        "video/quicktime" to "mov",
        "video/webm" to "webm",
        "video/x-matroska" to "mkv",
        "video/x-msvideo" to "avi",
        "video/3gpp" to "3gp",
        "video/mp2t" to "ts",
        "video/x-flv" to "flv",
        "audio/mpeg" to "mp3",
        "audio/mp4" to "m4a",
        "audio/mp4a-latm" to "m4a",
        "audio/x-m4a" to "m4a",
        "audio/aac" to "aac",
        "audio/ogg" to "ogg",
        "audio/opus" to "opus",
        "audio/wav" to "wav",
        "audio/x-wav" to "wav",
        "audio/wave" to "wav",
        "audio/vnd.wave" to "wav",
        "audio/flac" to "flac",
        "audio/x-flac" to "flac",
        "image/jpeg" to "jpg",
        "image/png" to "png",
        "image/webp" to "webp",
        "image/gif" to "gif",
        "image/bmp" to "bmp",
        "application/pdf" to "pdf",
        "application/zip" to "zip",
        "application/vnd.apple.mpegurl" to "m3u8",
        "application/x-mpegurl" to "m3u8",
        "application/dash+xml" to "mpd",
    )

    val VIDEO_EXTENSIONS: Set<String> = setOf("mp4", "m4v", "mov", "webm", "mkv", "avi", "3gp", "ts", "flv")
    val AUDIO_EXTENSIONS: Set<String> = setOf("mp3", "m4a", "aac", "ogg", "oga", "opus", "wav", "flac")
    val IMAGE_EXTENSIONS: Set<String> = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")
    val PLAYLIST_EXTENSIONS: Set<String> = setOf("m3u8", "mpd")

    fun fromExtension(extension: String?): String? =
        extension?.trim()?.trimStart('.')?.lowercase()?.let(EXT_TO_MIME::get)

    fun extensionFor(mimeType: String?): String? {
        val clean = mimeType?.substringBefore(';')?.trim()?.lowercase() ?: return null
        MIME_TO_EXT[clean]?.let { return it }
        // Handle "video/*" style answers to a HEAD probe.
        return when {
            clean.startsWith("video/") -> "mp4"
            clean.startsWith("audio/") -> "m4a"
            clean.startsWith("image/") -> "jpg"
            else -> null
        }
    }

    fun isVideo(mimeType: String?): Boolean = cleanOf(mimeType)?.startsWith("video/") == true
    fun isAudio(mimeType: String?): Boolean = cleanOf(mimeType)?.startsWith("audio/") == true
    fun isImage(mimeType: String?): Boolean = cleanOf(mimeType)?.startsWith("image/") == true

    /**
     * True for responses that are pages/API payloads rather than media. Sites love to answer a
     * media-looking URL with an HTML error or a player shell; treating those as media is how you
     * end up feeding HTML to a decoder.
     */
    fun isTextual(mimeType: String?): Boolean {
        val clean = cleanOf(mimeType) ?: return false
        return clean.startsWith("text/") ||
            clean.contains("html") ||
            clean.contains("json") ||
            clean.contains("xml")
    }

    /** Anything that is definitely not a media payload. */
    fun isNonMedia(mimeType: String?): Boolean {
        val clean = cleanOf(mimeType) ?: return false
        return isTextual(clean) || clean.contains("javascript") || clean.startsWith("font/")
    }
    fun isStream(mimeType: String?): Boolean {
        val clean = cleanOf(mimeType) ?: return false
        return clean.contains("mpegurl") || clean.contains("dash+xml")
    }

    fun isMediaExtension(extension: String?): Boolean {
        val ext = extension?.lowercase() ?: return false
        return ext in VIDEO_EXTENSIONS || ext in AUDIO_EXTENSIONS ||
            ext in IMAGE_EXTENSIONS || ext in PLAYLIST_EXTENSIONS
    }

    fun cleanOf(mimeType: String?): String? = mimeType?.substringBefore(';')?.trim()?.lowercase()?.ifBlank { null }
}
