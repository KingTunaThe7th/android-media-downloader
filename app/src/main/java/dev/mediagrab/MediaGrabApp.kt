package dev.mediagrab

import android.app.Application
import android.os.Build
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import dev.mediagrab.debug.Redactor

class MediaGrabApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        val appContainer = AppContainer(this)
        container = appContainer
        appContainer.notifications.ensureChannels()

        installCrashLogger(appContainer)
        appContainer.telemetry.log(
            "app_start",
            "version" to BuildConfig.VERSION_NAME,
            "ffmpeg" to BuildConfig.FFMPEG_ENABLED,
            "debug" to BuildConfig.DEBUG,
            "sdk" to Build.VERSION.SDK_INT,
            "device" to "${Build.MANUFACTURER} ${Build.MODEL}",
        )

        ProcessLifecycleOwner.get().lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    appContainer.overlayController.onAppForegrounded()
                }

                override fun onStop(owner: LifecycleOwner) {
                    // The in-app mini player covers foreground use; the system bubble only
                    // appears when the user opted into the cross-app overlay.
                    appContainer.overlayController.onAppBackgrounded()
                }
            },
        )
    }

    /**
     * Debug-only crash reporting. The HTTP sink is asynchronous, so a hard crash will usually
     * only reach logcat — the event is still emitted first in case the process survives.
     */
    private fun installCrashLogger(appContainer: AppContainer) {
        if (!BuildConfig.DEBUG) return
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                appContainer.telemetry.log(
                    "app_crash",
                    "type" to error.javaClass.simpleName,
                    "message" to Redactor.message(error.message),
                    "thread" to thread.name,
                )
                appContainer.telemetry.flush()
            }
            previous?.uncaughtException(thread, error)
        }
    }
}
