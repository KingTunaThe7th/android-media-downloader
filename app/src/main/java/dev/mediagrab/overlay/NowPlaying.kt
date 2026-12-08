package dev.mediagrab.overlay

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the floating bubble is currently showing. */
data class NowPlayingMedia(
    val title: String,
    val subtitle: String? = null,
    val mediaUrl: String? = null,
    val thumbnailUrl: String? = null,
    val packageName: String? = null,
    val isPlaying: Boolean = true,
)

/**
 * Tiny process-wide channel between whatever is playing (in-app preview player or the
 * notification listener) and the bubble UI.
 */
object NowPlayingHolder {

    private val _state = MutableStateFlow<NowPlayingMedia?>(null)
    val state: StateFlow<NowPlayingMedia?> = _state.asStateFlow()

    fun set(media: NowPlayingMedia?) {
        _state.value = media
    }

    fun clear() {
        _state.value = null
    }
}
