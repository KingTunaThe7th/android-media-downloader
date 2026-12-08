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
    private val merger: MediaMerger = MediaMerger(),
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

            // Belt and braces: never hand a web page (or a 37-byte hotlink placeholder) to a
            // decoder. This turns cryptic failures into an actionable sentence.
            val sniffed = MediaSniffer.sniff(tempFile)
            val expectAudioVideo = entity.format.isVideoOutput || entity.format.isAudioOnly ||
                (entity.format == TargetFormat.ORIGINAL && !MimeTypes.isImage(entity.mimeType))
            val rejection = DownloadGuard.rejectionReason(tempFile.length(), sniffed, expectAudioVideo)
            if (rejection != null) {
                progressChannel.close()
                progressJob.join()
                runCatching { tempFile.delete() }
                dao.updateStatus(id, DownloadStatus.FAILED.name, rejection, System.currentTimeMillis())
                telemetry.log(
                    "download_failed",
                    "id" to id,
                    "message" to Redactor.message(rejection),
                    "retryable" to false,
                    "sniffed" to sniffed.name.lowercase(),
                    "bytes" to tempFile.length(),
                    "durationMs" to (System.currentTimeMillis() - startedAt),
                )
                return DownloadResult.Failure(rejection, retryable = false)
            }

            // Conversion progress (CONVERTING phase) also travels through the channel, so it
            // stays open until the file is ready to publish.

            // DASH sources (Reddit) deliver video and audio separately: fetch the audio and mux
            // it in, so the saved file has sound instead of silently being a mute video.
            val sourceFile = mergeAudioIfNeeded(id, entity, tempFile, workDir, headers, progressChannel)

            val outputFile: File
            val outputMime: String
            if (entity.format == TargetFormat.ORIGINAL) {
                outputFile = sourceFile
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
                val converted = converter.convert(sourceFile, convertedFile, entity.format, entity.spec) { percent ->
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

            runCatching { if (sourceFile.absolutePath != outputFile.absolutePath) sourceFile.delete() }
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

    /**
     * Fetches the separate audio track and muxes it into [videoFile] when the source is a DASH
     * pair. Any failure falls back to the silent video rather than failing the download.
     */
    private suspend fun mergeAudioIfNeeded(
        id: Long,
        entity: DownloadEntity,
        videoFile: File,
        workDir: File,
        headers: Map<String, String>,
        progress: Channel<DownloadProgress>,
    ): File {
        val audioUrl = entity.audioUrl?.takeIf { it.isNotBlank() } ?: return videoFile
        val audioFile = File(workDir, "aud-$id.m4a")
        val mergedFile = File(workDir, "merged-$id.mp4")
        return try {
            dao.updateStatus(id, DownloadStatus.CONVERTING.name, null, System.currentTimeMillis())
            val audioOutcome = httpDownloader.download(audioUrl, audioFile, headers) {}
            if (audioOutcome !is DownloadOutcome.Success || audioFile.length() <= 0L) {
                telemetry.log("merge_skipped", "id" to id, "reason" to "audio download failed")
                return videoFile
            }
            when (val merged = merger.merge(videoFile, audioFile, mergedFile) { percent ->
                progress.trySend(DownloadProgress.converting(percent))
            }) {
                is MediaMerger.Result.Success -> {
                    telemetry.log("merge_completed", "id" to id, "bytes" to mergedFile.length())
                    runCatching { videoFile.delete() }
                    mergedFile
                }

                is MediaMerger.Result.Failure -> {
                    telemetry.log("merge_failed", "id" to id, "message" to Redactor.message(merged.message))
                    videoFile
                }
            }
        } catch (error: Exception) {
            telemetry.log(
                "merge_failed",
                "id" to id,
                "message" to Redactor.message(error.message ?: "unknown"),
            )
            videoFile
        } finally {
            runCatching { audioFile.delete() }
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
