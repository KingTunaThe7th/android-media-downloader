package dev.mediagrab.overlay

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.ServiceCompat
import dev.mediagrab.MediaGrabApp
import dev.mediagrab.data.download.MediaStorePublisher
import dev.mediagrab.debug.Telemetry
import dev.mediagrab.work.Notifications
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File

/**
 * Screen recording fallback for media the app cannot extract (DRM players export a black
 * surface). Uses MediaRecorder — no manual MediaCodec muxing.
 */
class ScreenRecordService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var recorder: MediaRecorder? = null
    private var outputFile: File? = null

    private val telemetry: Telemetry
        get() = (application as? MediaGrabApp)?.container?.telemetry ?: Telemetry.disabled()

    override fun onCreate() {
        super.onCreate()
        ServiceCompat.startForeground(
            this,
            Notifications.OVERLAY_NOTIFICATION_ID,
            Notifications(this).overlayNotification("Recording the screen…"),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            } else {
                0
            },
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopRecording()
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultCode == 0 || resultData == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        return if (runCatching { startRecording(resultCode, resultData) }.isSuccess) {
            START_STICKY
        } else {
            stopSelf()
            START_NOT_STICKY
        }
    }

    override fun onDestroy() {
        stopRecording()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startRecording(resultCode: Int, resultData: Intent) {
        val metrics = currentDisplayMetrics()
        val width = (metrics.widthPixels / 2 * 2).coerceAtLeast(2)
        val height = (metrics.heightPixels / 2 * 2).coerceAtLeast(2)

        val file = File(cacheDir, "screen-record-${System.currentTimeMillis()}.mp4")
        outputFile = file

        val mediaRecorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(this)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        mediaRecorder.apply {
            setVideoSource(MediaRecorder.VideoSource.SURFACE)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            setVideoSize(width, height)
            setVideoFrameRate(30)
            setVideoEncodingBitRate(8_000_000)
            setOutputFile(file.absolutePath)
            prepare()
        }
        recorder = mediaRecorder

        val manager = getSystemService(MediaProjectionManager::class.java)
        val mediaProjection = manager.getMediaProjection(resultCode, resultData)
        if (mediaProjection == null) {
            stopSelf()
            return
        }
        val handler = Handler(Looper.getMainLooper())
        // Android 14+ refuses createVirtualDisplay until a callback is registered.
        mediaProjection.registerCallback(object : MediaProjection.Callback() {}, handler)
        projection = mediaProjection

        virtualDisplay = mediaProjection.createVirtualDisplay(
            "MediaGrabCapture",
            width,
            height,
            metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            mediaRecorder.surface,
            null,
            handler,
        )

        mediaRecorder.start()
        telemetry.log("record_started", "width" to width, "height" to height)
    }

    private fun stopRecording() {
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        recorder = null
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { projection?.stop() }
        projection = null

        val file = outputFile
        outputFile = null
        telemetry.log("record_stopped", "bytes" to (file?.length() ?: 0L))
        if (file != null && file.exists() && file.length() > 0L) {
            val app = applicationContext as? MediaGrabApp
            if (app != null) {
                scope.launch {
                    runCatching {
                        MediaStorePublisher(app, telemetry = telemetry).publish(
                            source = file,
                            displayName = "MediaGrab screen ${System.currentTimeMillis()}.mp4",
                            mimeType = "video/mp4",
                        )
                        file.delete()
                    }
                }
            }
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun currentDisplayMetrics(): DisplayMetrics {
        val windowManager = getSystemService(WindowManager::class.java)
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)
        return metrics
    }

    companion object {
        private const val ACTION_STOP = "dev.mediagrab.action.STOP_RECORDING"
        private const val EXTRA_RESULT_CODE = "result_code"
        private const val EXTRA_RESULT_DATA = "result_data"

        fun start(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, ScreenRecordService::class.java).apply {
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, ScreenRecordService::class.java).setAction(ACTION_STOP))
        }
    }
}

