package dev.mediagrab.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.mediagrab.data.convert.ConvertSpec
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

data class AppSettings(
    val defaultFormatId: String? = null,
    val rememberFormatPerKind: Boolean = true,
    val wifiOnly: Boolean = false,
    val gifFps: Int = 12,
    val gifWidth: Int = 480,
    val gifDither: Boolean = true,
    val overlayEnabled: Boolean = false,
    val overlayCrossApp: Boolean = false,
    val showPreviewPlayer: Boolean = true,
    /** Empty means "use BuildConfig.DEBUG_LOG_URL". Editable in Settings → Developer. */
    val debugLogUrl: String = "",
    val debugLogging: Boolean = true,
    /** Netscape cookies.txt contents, imported into the shared cookie jar. */
    val cookiesTxt: String = "",
) {
    fun specFor(fps: Int = gifFps, width: Int = gifWidth): ConvertSpec =
        ConvertSpec(fps = fps, width = width, dither = gifDither)
}

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "mediagrab_settings")

/** Thin DataStore wrapper; every write is a read-modify-write of the whole preference set. */
class SettingsRepository(private val dataStore: DataStore<Preferences>) {

    constructor(context: Context) : this(context.applicationContext.settingsDataStore)

    val settings: Flow<AppSettings> = dataStore.data.map { preferences -> preferences.toSettings() }

    suspend fun setRememberFormat(remember: Boolean) = edit { it.copy(rememberFormatPerKind = remember) }

    suspend fun setWifiOnly(wifiOnly: Boolean) = edit { it.copy(wifiOnly = wifiOnly) }

    suspend fun setDefaultFormat(formatId: String?) = edit { it.copy(defaultFormatId = formatId) }

    suspend fun setGifFps(fps: Int) = edit { it.copy(gifFps = fps.coerceIn(5, 30)) }

    suspend fun setGifWidth(width: Int) = edit { it.copy(gifWidth = width.coerceIn(120, 1280)) }

    suspend fun setGifDither(dither: Boolean) = edit { it.copy(gifDither = dither) }

    suspend fun setOverlayEnabled(enabled: Boolean) = edit { it.copy(overlayEnabled = enabled) }

    suspend fun setOverlayCrossApp(crossApp: Boolean) = edit { it.copy(overlayCrossApp = crossApp) }

    suspend fun setShowPreviewPlayer(show: Boolean) = edit { it.copy(showPreviewPlayer = show) }

    suspend fun setDebugLogUrl(url: String) = edit { it.copy(debugLogUrl = url.trim()) }

    suspend fun setDebugLogging(enabled: Boolean) = edit { it.copy(debugLogging = enabled) }

    suspend fun setCookiesTxt(value: String) = edit { it.copy(cookiesTxt = value.trim()) }

    private suspend fun edit(transform: (AppSettings) -> AppSettings) {
        dataStore.edit { preferences ->
            val updated = transform(preferences.toSettings())
            preferences[Keys.DEFAULT_FORMAT] = updated.defaultFormatId ?: ""
            preferences[Keys.REMEMBER_FORMAT] = updated.rememberFormatPerKind
            preferences[Keys.WIFI_ONLY] = updated.wifiOnly
            preferences[Keys.GIF_FPS] = updated.gifFps
            preferences[Keys.GIF_WIDTH] = updated.gifWidth
            preferences[Keys.GIF_DITHER] = updated.gifDither
            preferences[Keys.OVERLAY_ENABLED] = updated.overlayEnabled
            preferences[Keys.OVERLAY_CROSS_APP] = updated.overlayCrossApp
            preferences[Keys.SHOW_PREVIEW] = updated.showPreviewPlayer
            preferences[Keys.DEBUG_LOG_URL] = updated.debugLogUrl
            preferences[Keys.DEBUG_LOGGING] = updated.debugLogging
            preferences[Keys.COOKIES_TXT] = updated.cookiesTxt
        }
    }

    private fun Preferences.toSettings(): AppSettings = AppSettings(
        defaultFormatId = this[Keys.DEFAULT_FORMAT]?.takeIf { it.isNotBlank() },
        rememberFormatPerKind = this[Keys.REMEMBER_FORMAT] ?: true,
        wifiOnly = this[Keys.WIFI_ONLY] ?: false,
        gifFps = this[Keys.GIF_FPS] ?: 12,
        gifWidth = this[Keys.GIF_WIDTH] ?: 480,
        gifDither = this[Keys.GIF_DITHER] ?: true,
        overlayEnabled = this[Keys.OVERLAY_ENABLED] ?: false,
        overlayCrossApp = this[Keys.OVERLAY_CROSS_APP] ?: false,
        showPreviewPlayer = this[Keys.SHOW_PREVIEW] ?: true,
        debugLogUrl = this[Keys.DEBUG_LOG_URL] ?: "",
        debugLogging = this[Keys.DEBUG_LOGGING] ?: true,
        cookiesTxt = this[Keys.COOKIES_TXT] ?: "",
    )

    private object Keys {
        val DEFAULT_FORMAT = stringPreferencesKey("default_format")
        val REMEMBER_FORMAT = booleanPreferencesKey("remember_format")
        val WIFI_ONLY = booleanPreferencesKey("wifi_only")
        val GIF_FPS = intPreferencesKey("gif_fps")
        val GIF_WIDTH = intPreferencesKey("gif_width")
        val GIF_DITHER = booleanPreferencesKey("gif_dither")
        val OVERLAY_ENABLED = booleanPreferencesKey("overlay_enabled")
        val OVERLAY_CROSS_APP = booleanPreferencesKey("overlay_cross_app")
        val SHOW_PREVIEW = booleanPreferencesKey("show_preview")
        val DEBUG_LOG_URL = stringPreferencesKey("debug_log_url")
        val DEBUG_LOGGING = booleanPreferencesKey("debug_logging")
        val COOKIES_TXT = stringPreferencesKey("cookies_txt")
    }
}
