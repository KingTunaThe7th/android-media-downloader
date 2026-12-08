package dev.mediagrab

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner

class MediaGrabApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        val appContainer = AppContainer(this)
        container = appContainer
        appContainer.notifications.ensureChannels()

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
}
