package dev.mediagrab.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.mediagrab.data.prefs.AppSettings
import dev.mediagrab.data.prefs.SettingsRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val repository: SettingsRepository,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = repository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    fun setWifiOnly(value: Boolean) = viewModelScope.launch { repository.setWifiOnly(value) }

    fun setRememberFormat(value: Boolean) = viewModelScope.launch { repository.setRememberFormat(value) }

    fun setGifFps(value: Int) = viewModelScope.launch { repository.setGifFps(value) }

    fun setGifWidth(value: Int) = viewModelScope.launch { repository.setGifWidth(value) }

    fun setGifDither(value: Boolean) = viewModelScope.launch { repository.setGifDither(value) }

    fun setOverlayCrossApp(value: Boolean) = viewModelScope.launch {
        repository.setOverlayCrossApp(value)
        repository.setOverlayEnabled(value)
    }

    fun setShowPreviewPlayer(value: Boolean) = viewModelScope.launch {
        repository.setShowPreviewPlayer(value)
    }

    fun setDebugLogUrl(value: String) = viewModelScope.launch { repository.setDebugLogUrl(value) }

    fun setDebugLogging(value: Boolean) = viewModelScope.launch { repository.setDebugLogging(value) }

    fun setCookiesTxt(value: String) = viewModelScope.launch { repository.setCookiesTxt(value) }
}
