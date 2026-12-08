package dev.mediagrab.data.download

import android.content.Context
import dev.mediagrab.data.convert.ConvertResult
import dev.mediagrab.data.convert.MediaConverter
import dev.mediagrab.data.convert.TargetFormat
import dev.mediagrab.data.local.DownloadDao
import dev.mediagrab.data.local.DownloadEntity
import dev.mediagrab.debug.Redactor
import dev.mediagrab.debug.Telemetry
import dev.mediagrab.util.FileNameSanitizer
import dev.mediagrab.util.MediaSniffer
import dev.mediagrab.util.MimeTypes
import dev.mediagrab.util.UrlUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.io.File

/** Fetch → convert → publish to MediaStore → update the database, with no WorkManager types. */
class DownloadEngine(
    private val context: Context,
    private val dao: DownloadDao,
    private val httpDownloader: HttpDownloader,
    private val hlsDownloader: HlsDownloader,
    private val converter: MediaConverter,
    private val publisher: MediaStorePublisher,
    private val scope: CoroutineScope,
    private val onProgress: suspend (DownloadEntity, DownloadProgress) -> Unit = { _, _ -> },
    private val telemetry: Telemetry = Telemetry.disabled(),
) {

    suspend fun execute(id: Long): DownloadResult {
        val startedAt = System.currentTimeMillis()
        val entity = dao.findById(id)
            ?: return DownloadResult.Failure("That download no longer exists.", retryable = false)
        if (entity.downloadStatus == DownloadStatus.CANCELLED) return DownloadResult.Cancelled()

        val workDir = File(context.cacheDir, WORK_DIR).apply { mkdirs() }
        val isHlsStream = HlsDownloader.isHls(entity.mediaUrl, entity.mimeType)
        val sourceExtension = if (isHlsStream) {
            "ts"
        } else {
            UrlUtils.pathExtension(entity.mediaUrl)
                ?: MimeTypes.extensionFor(entity.mimeType)
                ?: "bin"
        }
        val tempFile = File(workDir, "dl-${entity.id}.$sourceExtension")
        val convertedFile = File(workDir, "conv-${entity.id}.${entity.format.extension}")
        val headers = entity.headerMap

        dao.updateStatus(id, DownloadStatus.DOWNLOADING.name, null, System.currentTimeMillis())
        telemetry.log(
            "download_started",
            "id" to id,
            "isHls" to isHlsStream,
            "format" to entity.targetFormatId,
            "mime" to entity.mimeType,
            "sizeBytes" to entity.totalBytes.takeIf { it > 0L },
        )

        val progressChannel = Channel<DownloadProgress>(Channel.CONFLATED)
        val progressJob = scope.launch {
            var lastPercent = -10
            var lastLoggedAt = 0L
            for (progress in progressChannel) {
                // Conversion percent is not a byte count — keep the byte columns intact.
                if (progress.phase != DownloadStatus.CONVERTING) {
                    dao.updateProgress(
                        id = id,
                        status = DownloadStatus.DOWNLOADING.name,
                        downloadedBytes = progress.bytesDownloaded,
                        totalBytes = progress.totalBytes ?: entity.totalBytes,
                        now = System.currentTimeMillis(),
                    )
                }
                // Throttle: roughly every 10% or every 2 seconds, whichever comes first.
                val now = System.currentTimeMillis()
                if (progress.percent >= lastPercent + 10 || now - lastLoggedAt >= 2_000L) {
                    lastPercent = progress.percent
                    lastLoggedAt = now
                    telemetry.log(
                        "download_progress",
                        "id" to id,
                        "phase" to progress.phase.name,
                        "percent" to progress.percent,
                        "bytes" to progress.bytesDownloaded,
                        "bytesPerSecond" to progress.bytesPerSecond,
                    )
                }
                onProgress(entity, progress)
            }
        }

        try {
            val outcome = if (isHlsStream) {
                hlsDownloader.download(entity.mediaUrl, tempFile, headers) { progressChannel.trySend(it) }
            } else {
                httpDownloader.download(entity.mediaUrl, tempFile, headers) { progressChannel.trySend(it) }
            }

            if (outcome is DownloadOutcome.Failure) {
                progressChannel.close()
                progressJob.join()
                dao.updateStatus(id, DownloadStatus.FAILED.name, outcome.message, System.currentTimeMillis())
                telemetry.log(
                    "download_failed",
                    "id" to id,
                    "message" to Redactor.message(outcome.message),
                    "retryable" to outcome.retryable,
                    "durationMs" to (System.currentTimeMillis() - startedAt),
                )
                return DownloadResult.Failure(outcome.message, outcome.retryable)
            }

            if (tempFile.length() <= 0L) {
                progressChannel.close()
                progressJob.join()
                val message = "The server sent an empty file."
                dao.updateStatus(id, DownloadStatus.FAILED.name, message, System.currentTimeMillis())
                return DownloadResult.Failure(message, retryable = true)
            }

            // Belt and braces: never hand a web page to a decoder. This turns the cryptic
            // "setDataSource failed: status = 0x80000000" into an actionable message.
            val sniffed = MediaSniffer.sniff(tempFile)
            if (sniffed == MediaSniffer.Sniff.WEB_PAGE || sniffed == MediaSniffer.Sniff.JSON) {
                progressChannel.close()
                progressJob.join()
                runCatching { tempFile.delete() }
                val message = if (sniffed == MediaSniffer.Sniff.JSON) {
                    "That link returned an API response instead of a media file."
                } else {
                    "That link returned a web page instead of a media file. The site probably " +
                        "needs JavaScript or a login — try a direct link, or use Record."
                }
                dao.updateStatus(id, DownloadStatus.FAILED.name, message, System.currentTimeMillis())
                telemetry.log(
                    "download_failed",
                    "id" to id,
                    "message" to Redactor.message(message),
                    "retryable" to false,
                    "sniffed" to sniffed.name.lowercase(),
                    "durationMs" to (System.currentTimeMillis() - startedAt),
                )
                return DownloadResult.Failure(message, retryable = false)
            }

            // Conversion progress (CONVERTING phase) also travels through the channel, so it
            // stays open until the file is ready to publish.


            val outputFile: File
            val outputMime: String
            if (entity.format == TargetFormat.ORIGINAL) {
                outputFile = tempFile
                outputMime = MimeTypes.fromExtension(sourceExtension)
                    ?: MimeTypes.fromExtension(MimeTypes.extensionFor(entity.mimeType))
                    ?: entity.mimeType
                    ?: "application/octet-stream"
            } else {
                dao.updateStatus(id, DownloadStatus.CONVERTING.name, null, System.currentTimeMillis())
                telemetry.log(
                    "conversion_started",
                    "id" to id,
                    "format" to entity.format.id,
                    "sourceBytes" to tempFile.length(),
                )
                val converted = converter.convert(tempFile, convertedFile, entity.format, entity.spec) { percent ->
                    progressChannel.trySend(DownloadProgress.converting(percent))
                }
                if (converted is ConvertResult.Failure) {
                    dao.updateStatus(id, DownloadStatus.FAILED.name, converted.message, System.currentTimeMillis())
                    telemetry.log(
                        "conversion_failed",
                        "id" to id,
                        "format" to entity.format.id,
                        "message" to Redactor.message(converted.message),
                        "durationMs" to (System.currentTimeMillis() - startedAt),
                    )
                    return DownloadResult.Failure(converted.message, retryable = false)
                }
                converted as ConvertResult.Success
                outputFile = converted.file
                outputMime = converted.mimeType
            }

            // Stop progress writes before the row is marked completed.
            progressChannel.close()
            progressJob.join()

            val displayName = buildDisplayName(entity, outputMime)
            val published = publisher.publish(outputFile, displayName, outputMime)

            dao.markCompleted(
                id = id,
                uri = published.uri.toString(),
                path = published.relativePath,
                fileName = displayName,
                mimeType = outputMime,
                now = System.currentTimeMillis(),
            )

            runCatching { if (tempFile.absolutePath != outputFile.absolutePath) tempFile.delete() }
            runCatching {
                if (convertedFile.exists() && convertedFile.absolutePath != outputFile.absolutePath) {
                    convertedFile.delete()
                }
            }

            telemetry.log(
                "download_completed",
                "id" to id,
                "format" to entity.format.id,
                "mime" to outputMime,
                "bytes" to outputFile.length(),
                "durationMs" to (System.currentTimeMillis() - startedAt),
            )

            return DownloadResult.Success(
                uri = published.uri.toString(),
                displayPath = published.relativePath,
                fileName = displayName,
            )
        } catch (cancelled: CancellationException) {
            progressChannel.close()
            dao.updateStatus(id, DownloadStatus.PAUSED.name, null, System.currentTimeMillis())
            telemetry.log("download_cancelled", "id" to id, "durationMs" to (System.currentTimeMillis() - startedAt))
            throw cancelled
        } catch (error: Exception) {
            progressChannel.close()
            val message = error.message ?: "Download failed."
            dao.updateStatus(id, DownloadStatus.FAILED.name, message, System.currentTimeMillis())
            telemetry.log(
                "download_failed",
                "id" to id,
                "message" to Redactor.message(message),
                "retryable" to true,
                "durationMs" to (System.currentTimeMillis() - startedAt),
            )
            return DownloadResult.Failure(message, retryable = true)
        }
    }

    /** Removes temp files belonging to a download (after delete or cancel). */
    suspend fun clearWorkFiles(id: Long) {
        File(context.cacheDir, WORK_DIR).listFiles()
            ?.filter { it.name.startsWith("dl-$id.") || it.name.startsWith("conv-$id.") }
            ?.forEach { runCatching { it.delete() } }
    }

    private fun buildDisplayName(entity: DownloadEntity, mimeType: String): String {
        val fallback = "MediaGrab ${entity.id}"
        val base = FileNameSanitizer.sanitize(entity.title.ifBlank { fallback }, fallback)
        val extension = if (entity.format == TargetFormat.ORIGINAL) {
            MimeTypes.extensionFor(mimeType) ?: "bin"
        } else {
            entity.format.extension
        }
        return FileNameSanitizer.withExtension(base, extension)
    }

    companion object {
        const val WORK_DIR = "downloads"
    }
}
