package dev.mediagrab.data.download

import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import dev.mediagrab.data.local.DownloadDao
import dev.mediagrab.data.local.DownloadEntity
import dev.mediagrab.data.prefs.SettingsRepository
import dev.mediagrab.work.DownloadWorker
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/** Owns the queue: Room rows + WorkManager requests, kept in sync. */
class DownloadRepository(
    private val dao: DownloadDao,
    private val workManager: WorkManager,
    private val settingsRepository: SettingsRepository,
    private val engine: DownloadEngine,
) {

    fun observeAll(): Flow<List<DownloadEntity>> = dao.observeAll()

    fun observeActive(): Flow<List<DownloadEntity>> = dao.observeActive()

    fun observeById(id: Long): Flow<DownloadEntity?> = dao.observeById(id)

    suspend fun findById(id: Long): DownloadEntity? = dao.findById(id)

    suspend fun enqueue(request: DownloadRequest): Long {
        val now = System.currentTimeMillis()
        val entity = DownloadEntity(
            sourceUrl = request.sourceUrl,
            mediaUrl = request.mediaUrl,
            pageUrl = request.pageUrl,
            title = request.title,
            fileName = "",
            mimeType = request.mimeType,
            targetFormatId = request.format.id,
            specFps = request.spec.fps,
            specWidth = request.spec.width,
            specLoop = request.spec.loop,
            specDither = request.spec.dither,
            trimStartMs = request.spec.trimStartMs,
            trimEndMs = request.spec.trimEndMs,
            status = DownloadStatus.QUEUED.name,
            totalBytes = request.sizeBytes ?: 0L,
            downloadedBytes = 0L,
            outputUri = null,
            outputPath = null,
            thumbnailUrl = request.thumbnailUrl,
            headers = DownloadEntity.headersToString(request.headers),
            audioUrl = request.audioUrl,
            errorMessage = null,
            createdAt = now,
            updatedAt = now,
        )
        val id = dao.insert(entity)
        scheduleWork(id)
        return id
    }

    suspend fun scheduleWork(downloadId: Long) {
        val wifiOnly = settingsRepository.settings.first().wifiOnly
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()

        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setConstraints(constraints)
            .setInputData(workDataOf(DownloadWorker.KEY_DOWNLOAD_ID to downloadId))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 20, TimeUnit.SECONDS)
            .addTag(TAG_DOWNLOAD)
            .build()

        workManager.enqueueUniqueWork(
            DownloadWorker.uniqueWorkName(downloadId),
            ExistingWorkPolicy.KEEP,
            request,
        )
    }

    suspend fun pause(id: Long) {
        workManager.cancelUniqueWork(DownloadWorker.uniqueWorkName(id))
        dao.updateStatus(id, DownloadStatus.PAUSED.name, null, System.currentTimeMillis())
    }

    suspend fun resume(id: Long) {
        val entity = dao.findById(id) ?: return
        if (entity.downloadStatus == DownloadStatus.COMPLETED) return
        dao.updateStatus(id, DownloadStatus.QUEUED.name, null, System.currentTimeMillis())
        scheduleWork(id)
    }

    suspend fun retry(id: Long) = resume(id)

    suspend fun cancel(id: Long) {
        workManager.cancelUniqueWork(DownloadWorker.uniqueWorkName(id))
        dao.updateStatus(id, DownloadStatus.CANCELLED.name, null, System.currentTimeMillis())
        engine.clearWorkFiles(id)
    }

    suspend fun delete(id: Long) {
        workManager.cancelUniqueWork(DownloadWorker.uniqueWorkName(id))
        dao.deleteById(id)
        engine.clearWorkFiles(id)
    }

    suspend fun clearFinished() {
        dao.clearFinished()
    }

    suspend fun clearAll() {
        dao.findActive().forEach { workManager.cancelUniqueWork(DownloadWorker.uniqueWorkName(it.id)) }
        dao.clearAll()
    }

    companion object {
        const val TAG_DOWNLOAD = "mediagrab.download"
    }
}
