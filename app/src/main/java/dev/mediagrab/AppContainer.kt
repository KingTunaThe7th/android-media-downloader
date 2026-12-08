package dev.mediagrab

import android.content.Context
import androidx.work.WorkManager
import dev.mediagrab.data.convert.MediaConverter
import dev.mediagrab.data.download.DownloadEngine
import dev.mediagrab.data.download.DownloadProgress
import dev.mediagrab.data.download.DownloadRepository
import dev.mediagrab.data.download.HlsDownloader
import dev.mediagrab.data.download.HttpDownloader
import dev.mediagrab.data.download.MediaStorePublisher
import dev.mediagrab.data.extract.MediaResolver
import dev.mediagrab.data.extract.OkHttpProbe
import dev.mediagrab.data.local.DownloadEntity
import dev.mediagrab.data.local.MediaGrabDatabase
import dev.mediagrab.data.prefs.SettingsRepository
import dev.mediagrab.overlay.OverlayController
import dev.mediagrab.work.Notifications
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Hand-rolled dependency graph. One instance lives in [MediaGrabApp]; everything is lazy so
 * cold start stays cheap.
 */
class AppContainer(context: Context) {

    private val appContext: Context = context.applicationContext

    val database: MediaGrabDatabase by lazy { MediaGrabDatabase.build(appContext) }

    val downloadDao get() = database.downloadDao()

    val settingsRepository: SettingsRepository by lazy { SettingsRepository(appContext) }

    val notifications: Notifications by lazy { Notifications(appContext) }

    val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val workingClient by lazy { HttpDownloader.buildClient() }

    private val probeClient by lazy { OkHttpProbe.defaultClient() }

    val mediaResolver: MediaResolver by lazy { MediaResolver(probeClient) }

    private val httpDownloader by lazy { HttpDownloader(workingClient) }

    private val hlsDownloader by lazy { HlsDownloader(workingClient) }

    val mediaConverter: MediaConverter by lazy { MediaConverter(appContext) }

    private val mediaStorePublisher by lazy { MediaStorePublisher(appContext) }

    val overlayController: OverlayController by lazy { OverlayController(appContext) }

    /** Fresh engine per job so each worker can stream its own progress. */
    fun newDownloadEngine(
        onProgress: suspend (DownloadEntity, DownloadProgress) -> Unit = { _, _ -> },
    ): DownloadEngine = DownloadEngine(
        context = appContext,
        dao = downloadDao,
        httpDownloader = httpDownloader,
        hlsDownloader = hlsDownloader,
        converter = mediaConverter,
        publisher = mediaStorePublisher,
        scope = applicationScope,
        onProgress = onProgress,
    )

    val downloadRepository: DownloadRepository by lazy {
        DownloadRepository(
            dao = downloadDao,
            workManager = WorkManager.getInstance(appContext),
            settingsRepository = settingsRepository,
            engine = newDownloadEngine(),
        )
    }

    val workManager: WorkManager get() = WorkManager.getInstance(appContext)
}
