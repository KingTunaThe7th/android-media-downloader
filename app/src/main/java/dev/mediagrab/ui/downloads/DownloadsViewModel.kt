package dev.mediagrab.ui.downloads

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.mediagrab.data.download.DownloadRepository
import dev.mediagrab.data.local.DownloadEntity
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class DownloadsViewModel(
    private val repository: DownloadRepository,
) : ViewModel() {

    val downloads: StateFlow<List<DownloadEntity>> = repository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun pause(id: Long) = viewModelScope.launch { repository.pause(id) }

    fun resume(id: Long) = viewModelScope.launch { repository.resume(id) }

    fun retry(id: Long) = viewModelScope.launch { repository.retry(id) }

    fun cancel(id: Long) = viewModelScope.launch { repository.cancel(id) }

    fun delete(id: Long) = viewModelScope.launch { repository.delete(id) }

    fun clearFinished() = viewModelScope.launch { repository.clearFinished() }
}
