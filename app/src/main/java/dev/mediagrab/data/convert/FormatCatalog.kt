package dev.mediagrab.data.convert

import dev.mediagrab.BuildConfig
import dev.mediagrab.data.model.MediaKind
import dev.mediagrab.util.Formats

/** Fine-grained knobs exposed by the "More options" section of the format picker. */
data class ConvertSpec(
    val fps: Int = 12,
    val width: Int = 480,
    val loop: Boolean = true,
    val dither: Boolean = true,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long? = null,
    val jpegQuality: Int = 92,
) {
    fun normalized(): ConvertSpec = copy(
        fps = fps.coerceIn(5, 30),
        width = width.coerceIn(96, 1920),
        jpegQuality = jpegQuality.coerceIn(40, 100),
        trimStartMs = trimStartMs.coerceAtLeast(0L),
        trimEndMs = trimEndMs?.takeIf { it > trimStartMs },
    )

    val hasTrim: Boolean get() = trimStartMs > 0L || trimEndMs != null
}

/**
 * Decides which output formats make sense for a discovered media item and how big the
 * result is likely to be. Pure logic — covered by unit tests.
 */
object FormatCatalog {

    const val GIF_BYTES_PER_PIXEL_FRAME = 0.16 // rough empirical palette-GIF compression
    private const val MP4_BYTES_PER_SECOND_720 = 2_500_000L / 8
    private const val AUDIO_BYTES_PER_SECOND = 128_000L / 8

    /** Formats offered for the given kind of source, filtered by build capabilities. */
    fun formatsFor(kind: MediaKind): List<TargetFormat> {
        val base = when (kind) {
            MediaKind.VIDEO, MediaKind.STREAM -> TargetFormat.videoTargets
            MediaKind.AUDIO -> TargetFormat.audioTargets
            MediaKind.IMAGE -> TargetFormat.imageTargets
            MediaKind.DOCUMENT, MediaKind.UNKNOWN -> TargetFormat.documentTargets
        }
        return base.filter { !it.requiresFfmpeg || BuildConfig.FFMPEG_ENABLED }
    }

    /** The chip selected by default for a freshly resolved link. */
    fun defaultFormatFor(kind: MediaKind): TargetFormat = TargetFormat.ORIGINAL

    fun extensionFor(format: TargetFormat, sourceUrl: String, sourceMime: String?): String {
        if (format == TargetFormat.ORIGINAL) {
            val fromUrl = dev.mediagrab.util.UrlUtils.pathExtension(sourceUrl)
            if (fromUrl != null && dev.mediagrab.util.MimeTypes.isMediaExtension(fromUrl)) return fromUrl
            return dev.mediagrab.util.MimeTypes.extensionFor(sourceMime) ?: "bin"
        }
        return format.extension
    }

    /** Very rough output-size estimate so the UI can show something meaningful. */
    fun estimateBytes(
        format: TargetFormat,
        sourceSizeBytes: Long?,
        durationMs: Long? = null,
        spec: ConvertSpec = ConvertSpec(),
    ): Long? {
        val durationSeconds = (durationMs ?: 0L) / 1000.0
        return when {
            format == TargetFormat.ORIGINAL -> sourceSizeBytes
            format == TargetFormat.GIF -> {
                if (durationSeconds <= 0.0) return null
                val height = (spec.width * 9) / 16
                val frames = durationSeconds * spec.fps
                (spec.width * height * frames * GIF_BYTES_PER_PIXEL_FRAME).toLong()
            }
            format.isVideoOutput -> {
                if (durationSeconds <= 0.0) return null
                val factor = when (format) {
                    TargetFormat.MP4_480 -> 0.4
                    TargetFormat.MP4_720 -> 1.0
                    TargetFormat.WEBM -> 0.8
                    else -> 2.0
                }
                (MP4_BYTES_PER_SECOND_720 * factor * durationSeconds).toLong()
            }
            format.isAudioOnly -> {
                if (durationSeconds <= 0.0) return null
                (AUDIO_BYTES_PER_SECOND * durationSeconds).toLong()
            }
            else -> null
        }
    }

    fun describeEstimate(bytes: Long?): String = if (bytes == null || bytes <= 0L) "" else "≈ ${Formats.size(bytes)}"
}
