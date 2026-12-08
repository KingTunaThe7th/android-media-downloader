package dev.mediagrab.data.convert

/** How a user wants the bytes they found on the internet. */
enum class TargetFormat(
    val id: String,
    val label: String,
    val extension: String,
    val mimeType: String,
    /** Width ceiling used by the GIF/video re-encoders. */
    val maxWidth: Int? = null,
    val requiresFfmpeg: Boolean = false,
) {
    ORIGINAL("original", "Original", "", "", maxWidth = null),
    MP4_1080("mp4_1080", "MP4 · 1080p", "mp4", "video/mp4", maxWidth = 1920),
    MP4_720("mp4_720", "MP4 · 720p", "mp4", "video/mp4", maxWidth = 1280),
    MP4_480("mp4_480", "MP4 · 480p", "mp4", "video/mp4", maxWidth = 854),
    WEBM("webm", "WebM · VP9", "webm", "video/webm", maxWidth = 1280, requiresFfmpeg = true),
    GIF("gif", "Animated GIF", "gif", "image/gif", maxWidth = 480),
    M4A("m4a", "Audio · M4A", "m4a", "audio/mp4"),
    WAV("wav", "Audio · WAV", "wav", "audio/wav"),
    MP3("mp3", "Audio · MP3", "mp3", "audio/mpeg", requiresFfmpeg = true),
    JPG("jpg", "Image · JPG", "jpg", "image/jpeg"),
    PNG("png", "Image · PNG", "png", "image/png"),
    WEBP("webp", "Image · WEBP", "webp", "image/webp"),
    ;

    val isAudioOnly: Boolean get() = this == M4A || this == WAV || this == MP3
    val isImageOutput: Boolean get() = this == JPG || this == PNG || this == WEBP
    val isVideoOutput: Boolean get() = this == MP4_1080 || this == MP4_720 || this == MP4_480 || this == WEBM
    val needsConversion: Boolean get() = this != ORIGINAL

    companion object {
        val videoTargets: List<TargetFormat> = listOf(ORIGINAL, MP4_1080, MP4_720, MP4_480, WEBM, GIF, M4A, WAV, MP3)
        val audioTargets: List<TargetFormat> = listOf(ORIGINAL, M4A, WAV, MP3)
        val imageTargets: List<TargetFormat> = listOf(ORIGINAL, JPG, PNG, WEBP, GIF)
        val documentTargets: List<TargetFormat> = listOf(ORIGINAL)

        fun byId(id: String?): TargetFormat? = entries.firstOrNull { it.id == id }
    }
}
