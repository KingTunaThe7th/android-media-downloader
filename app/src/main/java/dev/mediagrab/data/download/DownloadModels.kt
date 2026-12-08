package dev.mediagrab.data.download

import dev.mediagrab.data.convert.ConvertSpec
import dev.mediagrab.data.convert.TargetFormat
import dev.mediagrab.data.model.MediaCandidate

enum class DownloadStatus {
    QUEUED,
    DOWNLOADING,
    CONVERTING,
    COMPLETED,
    FAILED,
    CANCELLED,
    PAUSED,
    ;

    val isActive: Boolean get() = this == QUEUED || this == DOWNLOADING || this == CONVERTING
    val isFinished: Boolean get() = this == COMPLETED || this == FAILED || this == CANCELLED
}

/** Everything needed to (re)start a download. Serialised into the Room row for retries. */
data class DownloadRequest(
    val sourceUrl: String,
    val mediaUrl: String,
    val pageUrl: String?,
    val title: String,
    val mimeType: String?,
    val sizeBytes: Long?,
    val thumbnailUrl: String?,
    val format: TargetFormat,
    val spec: ConvertSpec = ConvertSpec(),
    /** Request headers that were needed to fetch the media (referer/cookies of the page). */
    val headers: Map<String, String> = emptyMap(),
    /** Separate audio track to mux into the video after both arrive (Reddit-style DASH). */
    val audioUrl: String? = null,
) {
    companion object {
        fun fromCandidate(
            candidate: MediaCandidate,
            pageUrl: String?,
            title: String,
            format: TargetFormat,
            spec: ConvertSpec = ConvertSpec(),
            thumbnailUrl: String? = null,
        ) = DownloadRequest(
            sourceUrl = pageUrl ?: candidate.url,
            mediaUrl = candidate.url,
            pageUrl = pageUrl,
            title = title,
            mimeType = candidate.mimeType,
            sizeBytes = candidate.sizeBytes,
            thumbnailUrl = thumbnailUrl ?: candidate.url.takeIf { candidate.kind == dev.mediagrab.data.model.MediaKind.IMAGE },
            format = format,
            spec = spec,
        )
    }
}

/** Live progress emitted by the downloader. */
data class DownloadProgress(
    val bytesDownloaded: Long,
    val totalBytes: Long?,
    val bytesPerSecond: Long,
    val phase: DownloadStatus,
) {
    val percent: Int
        get() {
            val total = totalBytes ?: return 0
            if (total <= 0L) return 0
            return ((bytesDownloaded * 100) / total).toInt().coerceIn(0, 100)
        }

    companion object {
        fun converting(percent: Int, phase: DownloadStatus = DownloadStatus.CONVERTING) =
            DownloadProgress(percent.toLong(), 100L, 0L, phase)
    }
}

sealed interface DownloadResult {
    data class Success(val uri: String, val displayPath: String?, val fileName: String) : DownloadResult
    data class Failure(val message: String, val retryable: Boolean = true) : DownloadResult
    data class Cancelled(val message: String = "Cancelled") : DownloadResult
}
