package dev.mediagrab.overlay

import android.content.ComponentName
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.service.notification.NotificationListenerService
import dev.mediagrab.MediaGrabApp
import dev.mediagrab.debug.Redactor
import dev.mediagrab.debug.Telemetry

/**
 * Opt-in (Notification access) reader that surfaces whatever other apps are playing, so the
 * floating bubble can show a title even for apps MediaGrab has no link for.
 *
 * MediaSession metadata never exposes a stream URL, so the bubble can only deep-link back into
 * MediaGrab — real extraction still happens from a pasted link.
 */
class MediaSessionListenerService : NotificationListenerService() {

    private var controller: MediaController? = null
    private var sessionManager: MediaSessionManager? = null
    private var lastTitle: String? = null

    private val telemetry: Telemetry
        get() = (application as? MediaGrabApp)?.container?.telemetry ?: Telemetry.disabled()

    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = publish()

        override fun onPlaybackStateChanged(state: PlaybackState?) = publish()

        override fun onSessionDestroyed() {
            controller?.unregisterCallback(this)
            controller = null
            NowPlayingHolder.clear()
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        sessionManager = getSystemService(MediaSessionManager::class.java)
        telemetry.log("session_listener_connected")
        attachToActiveSession()
    }

    override fun onListenerDisconnected() {
        controller?.unregisterCallback(callback)
        controller = null
        lastTitle = null
        NowPlayingHolder.clear()
        telemetry.log("session_listener_disconnected")
        super.onListenerDisconnected()
    }

    private fun attachToActiveSession() {
        val manager = sessionManager ?: return
        val component = ComponentName(this, MediaSessionListenerService::class.java)
        val sessions = runCatching { manager.getActiveSessions(component) }.getOrNull().orEmpty()
        val next = sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: sessions.firstOrNull()
        if (next?.sessionToken != controller?.sessionToken) {
            controller?.unregisterCallback(callback)
            controller = next
            next?.registerCallback(callback)
        }
        publish()
    }

    private fun publish() {
        val active = controller
        if (active == null) {
            NowPlayingHolder.clear()
            return
        }
        val metadata = active.metadata
        val title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
        if (title.isNullOrBlank()) {
            NowPlayingHolder.clear()
            return
        }
        val artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: metadata.getString(MediaMetadata.METADATA_KEY_ALBUM)
        val playing = active.playbackState?.state == PlaybackState.STATE_PLAYING
        val packageLabel = runCatching {
            val info = packageManager.getApplicationInfo(active.packageName, 0)
            packageManager.getApplicationLabel(info).toString()
        }.getOrDefault(active.packageName)

        if (title != lastTitle) {
            lastTitle = title
            telemetry.log(
                "now_playing",
                "app" to active.packageName,
                "title" to Redactor.message(title),
                "playing" to playing,
            )
        }

        NowPlayingHolder.set(
            NowPlayingMedia(
                title = title,
                subtitle = listOfNotNull(packageLabel, artist).joinToString(" · "),
                packageName = active.packageName,
                isPlaying = playing,
            ),
        )
    }
}
