package dev.mediagrab.work

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.mediagrab.MediaGrabApp
import dev.mediagrab.data.download.DownloadProgress
import dev.mediagrab.data.download.DownloadResult
import dev.mediagrab.data.local.DownloadEntity
import dev.mediagrab.util.Formats

/**
 * Runs one download as a foreground `dataSync` job so Android keeps it alive when the user
 * leaves the app.
 */
class DownloadWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val downloadId = inputData.getLong(KEY_DOWNLOAD_ID, -1L)
        if (downloadId <= 0L) return Result.failure()

        val container = (applicationContext as MediaGrabApp).container
        val entity = container.database.downloadDao().findById(downloadId)
            ?: return Result.failure(workDataOf(KEY_ERROR to "Missing download row"))
        val notificationId = Notifications.idFor(downloadId)

        setForeground(foregroundInfo(notificationId, entity.title, "Preparing…", null, indeterminate = true))

        var lastUpdateAt = 0L
        val engine = container.newDownloadEngine { current, progress ->
            val now = System.currentTimeMillis()
            if (now - lastUpdateAt < NOTIFICATION_INTERVAL_MS) return@newDownloadEngine
            lastUpdateAt = now
            val percent = if (progress.phase == dev.mediagrab.data.download.DownloadStatus.CONVERTING) {
                progress.percent
            } else {
                progress.percent.takeIf { it > 0 }
            }
            val text = progressText(progress)
            setProgress(workDataOf(KEY_PROGRESS to (percent ?: 0)))
            runCatching {
                setForeground(
                    foregroundInfo(
                        notificationId = notificationId,
                        title = current.title,
                        text = text,
                        percent = percent,
                        indeterminate = percent == null,
                    ),
                )
            }
        }

        return when (val result = engine.execute(downloadId)) {
            is DownloadResult.Success -> {
                container.telemetry.log(
                    "worker_result",
                    "id" to downloadId,
                    "attempt" to runAttemptCount,
                    "result" to "success",
                )
                container.notifications.notify(
                    notificationId,
                    container.notifications.completionNotification(
                        notificationId,
                        entity.title,
                        "Saved ${result.fileName}",
                    ),
                )
                Result.success(workDataOf(KEY_RESULT_URI to result.uri))
            }

            is DownloadResult.Cancelled -> {
                container.telemetry.log("worker_result", "id" to downloadId, "result" to "cancelled")
                Result.failure(workDataOf(KEY_ERROR to "Cancelled"))
            }

            is DownloadResult.Failure -> {
                val willRetry = result.retryable && runAttemptCount < MAX_ATTEMPTS
                container.telemetry.log(
                    "worker_result",
                    "id" to downloadId,
                    "attempt" to runAttemptCount,
                    "result" to if (willRetry) "retry" else "failure",
                    "willRetry" to willRetry,
                    "message" to dev.mediagrab.debug.Redactor.message(result.message),
                )
                if (willRetry) {
                    Result.retry()
                } else {
                    container.notifications.notify(
                        notificationId,
                        container.notifications.completionNotification(
                            notificationId,
                            entity.title,
                            result.message,
                        ),
                    )
                    Result.failure(workDataOf(KEY_ERROR to result.message))
                }
            }
        }
    }

    private fun progressText(progress: DownloadProgress): String = when (progress.phase) {
        dev.mediagrab.data.download.DownloadStatus.CONVERTING ->
            "Converting… ${progress.percent}%"
        else -> buildString {
            append(Formats.size(progress.bytesDownloaded))
            progress.totalBytes?.let { append(" / ").append(Formats.size(it)) }
            if (progress.bytesPerSecond > 0L) {
                append(" · ").append(Formats.speed(progress.bytesPerSecond))
            }
        }
    }

    private fun foregroundInfo(
        notificationId: Int,
        title: String,
        text: String,
        percent: Int?,
        indeterminate: Boolean,
    ): ForegroundInfo {
        val notifications = (applicationContext as MediaGrabApp).container.notifications
        val notification = notifications.progressNotification(
            notificationId = notificationId,
            title = title.ifBlank { "Downloading" },
            text = text,
            percent = percent,
            indeterminate = indeterminate,
        )
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }

    companion object {
        const val KEY_DOWNLOAD_ID = "download_id"
        const val KEY_PROGRESS = "progress"
        const val KEY_RESULT_URI = "result_uri"
        const val KEY_ERROR = "error"
        private const val MAX_ATTEMPTS = 3
        private const val NOTIFICATION_INTERVAL_MS = 800L

        fun uniqueWorkName(downloadId: Long): String = "download-$downloadId"

        /** Unused helper kept for symmetry with the entity model. */
        fun titleOf(entity: DownloadEntity): String = entity.title
    }
}
