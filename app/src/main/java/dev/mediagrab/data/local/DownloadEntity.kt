package dev.mediagrab.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import dev.mediagrab.data.convert.ConvertSpec
import dev.mediagrab.data.convert.TargetFormat
import dev.mediagrab.data.download.DownloadStatus

/**
 * One row per download. Convert-spec fields are flattened so a queued job can be resumed
 * after a reboot without JSON parsing.
 */
@Entity(
    tableName = "downloads",
    indices = [Index("status"), Index("createdAt")],
)
data class DownloadEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val sourceUrl: String,
    val mediaUrl: String,
    val pageUrl: String?,
    val title: String,
    val fileName: String,
    val mimeType: String?,
    val targetFormatId: String,
    val specFps: Int,
    val specWidth: Int,
    val specLoop: Boolean,
    val specDither: Boolean,
    val trimStartMs: Long,
    val trimEndMs: Long?,
    val status: String,
    val totalBytes: Long,
    val downloadedBytes: Long,
    val outputUri: String?,
    val outputPath: String?,
    val thumbnailUrl: String?,
    /** "Header: value" lines separated by \n, replayed when the media needs a referer. */
    val headers: String?,
    /** Separate audio track to mux in after the download (null when the file has sound). */
    val audioUrl: String? = null,
    val errorMessage: String?,
    val createdAt: Long,
    val updatedAt: Long,
) {
    val format: TargetFormat get() = TargetFormat.byId(targetFormatId) ?: TargetFormat.ORIGINAL

    val downloadStatus: DownloadStatus
        get() = DownloadStatus.entries.firstOrNull { it.name == status } ?: DownloadStatus.QUEUED

    val spec: ConvertSpec
        get() = ConvertSpec(
            fps = specFps,
            width = specWidth,
            loop = specLoop,
            dither = specDither,
            trimStartMs = trimStartMs,
            trimEndMs = trimEndMs,
        )

    /** 0f..1f for progress bars; unknown totals fall back to 0 except when finished. */
    val fraction: Float
        get() = when {
            downloadStatus == DownloadStatus.COMPLETED -> 1f
            totalBytes > 0L -> (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
            else -> 0f
        }

    val headerMap: Map<String, String>
        get() = headers?.lines()
            ?.mapNotNull { line ->
                val separator = line.indexOf(':')
                if (separator <= 0) null
                else line.substring(0, separator).trim() to line.substring(separator + 1).trim()
            }
            ?.filter { it.first.isNotEmpty() }
            ?.toMap()
            ?: emptyMap()

    companion object {
        fun headersToString(headers: Map<String, String>): String? =
            headers.entries.joinToString("\n") { "${it.key}: ${it.value}" }.ifBlank { null }
    }
}
