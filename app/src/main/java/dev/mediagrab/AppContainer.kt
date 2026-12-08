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
import dev.mediagrab.debug.HttpEventSink
import dev.mediagrab.debug.LogcatSink
import dev.mediagrab.debug.Telemetry
import dev.mediagrab.overlay.OverlayController
import dev.mediagrab.work.Notifications
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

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

    /** One jar for both, so a page's session cookies are reused for the actual download. */
    private val cookieJar = dev.mediagrab.data.net.MemoryCookieJar()

    private val workingClient by lazy { HttpDownloader.buildClient(cookieJar) }

    private val probeClient by lazy { OkHttpProbe.defaultClient(cookieJar) }

    val mediaResolver: MediaResolver by lazy { MediaResolver(probeClient) }

    private val httpDownloader by lazy { HttpDownloader(workingClient) }

    private val hlsDownloader by lazy { HlsDownloader(workingClient) }

    val mediaConverter: MediaConverter by lazy { MediaConverter(appContext) }

    private val mediaStorePublisher by lazy {
        MediaStorePublisher(appContext, telemetry = telemetry)
    }

    val overlayController: OverlayController by lazy { OverlayController(appContext) }

    // --- debug telemetry -------------------------------------------------------------------

    private val debugEndpoint = MutableStateFlow<String?>(null)
    private val debugLoggingEnabled = MutableStateFlow(true)

    /** Last count imported from Settings, so the telemetry event only fires on a real change. */
    private var importedCookieCount = -1

    /** Tiny client: a slow debug server must never hold up anything in the app. */
    private val eventClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .writeTimeout(3, TimeUnit.SECONDS)
            .callTimeout(4, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    /**
     * Release builds get the no-op instance, so no code path can even open a socket.
     * Debug builds log to logcat always, and to `tools/event-server.py` when an endpoint is set.
     */
    val telemetry: Telemetry by lazy {
        if (!BuildConfig.DEBUG) {
            Telemetry.disabled()
        } else {
            Telemetry(
                sinks = listOf(
                    LogcatSink(),
                    HttpEventSink(
                        client = eventClient,
                        scope = applicationScope,
                        endpoint = { if (debugLoggingEnabled.value) debugEndpoint.value else null },
                    ),
                ),
            )
        }
    }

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
        telemetry = telemetry,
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

    init {
        // Keep the endpoint snapshot current so a Settings change takes effect immediately.
        applicationScope.launch {
            settingsRepository.settings.collect { settings ->
                val configured = settings.debugLogUrl.ifBlank { BuildConfig.DEBUG_LOG_URL }
                debugEndpoint.value = configured.ifBlank { null }
                debugLoggingEnabled.value = settings.debugLogging

                // Pasted cookies feed the shared jar, so both the resolvers and the downloader
                // see the same signed-in session.
                val imported = cookieJar.importCookies(settings.cookiesTxt)
                if (imported != importedCookieCount) {
                    importedCookieCount = imported
                    telemetry.log("cookies_imported", "count" to imported)
                }
            }
        }
    }
}
