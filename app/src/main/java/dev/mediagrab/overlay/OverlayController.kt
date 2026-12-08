package dev.mediagrab.overlay

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * Decides when the floating bubble may be shown.
 *
 * In-app play is always allowed (the Compose mini-player needs no permission). Showing the
 * bubble over *other* apps needs the "display over other apps" grant, which the user makes in
 * system settings — we never ask for it spontaneously.
 */
class OverlayController(private val context: Context) {

    private var appInForeground = true
    private var crossAppEnabled = false

    fun onAppForegrounded() {
        appInForeground = true
        if (!crossAppEnabled) stopService()
    }

    fun onAppBackgrounded() {
        appInForeground = false
        if (crossAppEnabled && canDrawOverlays()) startService()
    }

    fun canDrawOverlays(): Boolean = Settings.canDrawOverlays(context)

    fun hasNotificationAccess(): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners",
        ) ?: return false
        return enabled.split(':').any { it.contains(context.packageName, ignoreCase = true) }
    }

    fun requestOverlayPermissionIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))

    fun requestNotificationAccessIntent(): Intent =
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)

    /** Called from Settings when the user flips the "bubble over other apps" switch. */
    fun setCrossAppOverlayEnabled(enabled: Boolean) {
        crossAppEnabled = enabled
        if (enabled && (!appInForeground || appInForeground)) {
            if (canDrawOverlays()) startService()
        } else {
            stopService()
        }
    }

    fun stop() {
        crossAppEnabled = false
        stopService()
    }

    fun publish(media: NowPlayingMedia?) = NowPlayingHolder.set(media)

    private fun startService() {
        val intent = Intent(context, OverlayService::class.java)
        runCatching { ContextCompat.startForegroundService(context, intent) }
    }

    private fun stopService() {
        runCatching { context.stopService(Intent(context, OverlayService::class.java)) }
    }
}
